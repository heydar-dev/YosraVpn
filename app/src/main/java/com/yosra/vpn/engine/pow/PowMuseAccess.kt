package com.yosra.vpn.engine.pow

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * «دسترسی به میوس» (Muse access, Heydar 25 Dec 2026): after the Psiphon
 * exit connects, probe Muse through that exit only. Muse rejects some
 * Psiphon server IPs (shared/datacenter ranges) with its
 * country/waitlist screen even when the exit country is supported, and
 * an automatic exit can also land in a country Muse has not launched
 * in. When the probe clearly sees either, the coordinator restarts the
 * Psiphon exit only (the WARP carrier stays) to land on a different
 * server, bounded by [MAX_ATTEMPTS]. A strict user-chosen exit country
 * is never changed: rotation stays inside that country.
 *
 * Classification is conservative. The unauthenticated muse.ai page
 * can load from anywhere and the block usually appears after sign-in,
 * so only clear block markers (or a measured exit country Muse has
 * not launched in) trigger rotation; a network error never loops.
 * Nothing here can guarantee Muse accepts a given Psiphon IP, and an
 * account whose own region is unsupported stays blocked regardless of
 * the exit — the steps say so honestly instead of looping forever.
 */
internal object PowMuseAccess {
    /** Total Psiphon servers probed per connect, first one included. */
    const val MAX_ATTEMPTS = 8

    private const val PROBE_TIMEOUT_MS = 8_000
    private const val MAX_BODY_BYTES = 96 * 1024

    enum class Verdict { ACCEPTED, BLOCKED, NETWORK_ERROR }

    data class ProbeResult(
        val verdict: Verdict,
        val httpStatus: Int,
        /** Measured exit country from the trace probe, "" if unknown. */
        val exitCountry: String,
        val reason: String,
    )

    /**
     * Countries Muse has launched in (public reporting, Dec 2026):
     * US/CA/MX/BR, EU + GB/CH/NO/IS/LI, JP/KR/SG/HK/TW/AU/NZ,
     * AE/SA/QA/KW/OM/BH, IN, IL. An exit outside this set is a clear
     * block; inside it, only clear page markers count as blocked.
     */
    val SUPPORTED_COUNTRIES: Set<String> = setOf(
        "US", "CA", "MX", "BR",
        "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR", "DE",
        "GR", "HU", "IE", "IT", "LV", "LT", "LU", "MT", "NL", "PL", "PT",
        "RO", "SK", "SI", "ES", "SE", "GB", "CH", "NO", "IS", "LI",
        "JP", "KR", "SG", "HK", "TW", "AU", "NZ",
        "AE", "SA", "QA", "KW", "OM", "BH", "IN", "IL",
    )

    private val BLOCK_MARKERS = listOf(
        "isn't available in your country",
        "isn’t available in your country",
        "not available in your country",
        "isn't available in your region",
        "isn’t available in your region",
        "not available in your region",
        "unavailable in your country",
        "unavailable in your region",
        "you're on the waitlist",
        "you’re on the waitlist",
        "هنوز دسترسی ندارید",
        "در کشور شما در دسترس نیست",
        "در منطقهٔ شما در دسترس نیست",
    )

    fun isSupportedCountry(code: String): Boolean =
        code.trim().uppercase(Locale.US) in SUPPORTED_COUNTRIES

    /** Pure classification, unit-tested. [exitCountry] "" = unmeasured. */
    fun classify(httpStatus: Int, body: String, exitCountry: String): Verdict {
        val text = body.lowercase(Locale.US)
        if (BLOCK_MARKERS.any { it in text }) return Verdict.BLOCKED
        val country = exitCountry.trim().uppercase(Locale.US)
        if (country.length == 2 && !isSupportedCountry(country)) return Verdict.BLOCKED
        if (httpStatus in 200..399) return Verdict.ACCEPTED
        // 403/429/5xx without a clear marker is not proof of a geo
        // block; rotating on it would loop on ordinary failures.
        return Verdict.NETWORK_ERROR
    }

    /** Rotation is bounded and only a clear block rotates. */
    fun shouldRotate(verdict: Verdict, attempt: Int, maxAttempts: Int = MAX_ATTEMPTS): Boolean =
        verdict == Verdict.BLOCKED && attempt in 1 until maxAttempts

    /**
     * Country asked of the next Psiphon start during rotation. A strict
     * user choice is returned unchanged on every attempt (never a
     * silent country change); automatic stays automatic and only the
     * server changes.
     */
    fun rotationCountry(selectedCountry: String, attempt: Int): String {
        require(attempt >= 1) { "attempt is 1-based" }
        return PowRegions.normalize(selectedCountry)
    }

    /**
     * Probe through the Psiphon exit SOCKS only: muse.ai (no
     * credentials, no cookies) plus a trace request that measures the
     * exit country the outside world sees. Both requests go through
     * the exit; nothing is resolved or sent on the phone network.
     */
    suspend fun probe(socksPort: Int): ProbeResult = withContext(Dispatchers.IO) {
        val exitCountry = runCatching { fetchTraceCountry(socksPort) }.getOrDefault("")
        val muse = runCatching { fetchMuse(socksPort) }
        val (status, body) = muse.getOrElse {
            // The exit answered the trace but Muse did not answer at
            // all: a network error, not proof of a block.
            return@withContext ProbeResult(
                Verdict.NETWORK_ERROR, 0, exitCountry,
                "muse.ai did not answer through the exit",
            )
        }
        val verdict = classify(status, body, exitCountry)
        val reason = when (verdict) {
            Verdict.ACCEPTED -> "muse.ai answered HTTP $status" +
                if (exitCountry.isNotBlank()) ", exit country $exitCountry" else ""
            Verdict.BLOCKED -> when {
                exitCountry.isNotBlank() && !isSupportedCountry(exitCountry) ->
                    "exit country $exitCountry is not a Muse launch country"
                else -> "muse.ai returned its country/waitlist block (HTTP $status)"
            }
            Verdict.NETWORK_ERROR -> "muse.ai HTTP $status without a clear block marker"
        }
        ProbeResult(verdict, status, exitCountry, reason)
    }

    private fun openThroughExit(socksPort: Int, url: String): HttpsURLConnection {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
        return (URL(url).openConnection(proxy) as HttpsURLConnection).apply {
            connectTimeout = PROBE_TIMEOUT_MS
            readTimeout = PROBE_TIMEOUT_MS
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36",
            )
            // No Cookie/Authorization headers are ever set here.
        }
    }

    private fun readBody(connection: HttpsURLConnection, status: Int): String {
        val stream = if (status >= 400) connection.errorStream else connection.inputStream
        stream ?: return ""
        return stream.use { input ->
            val buffer = ByteArray(MAX_BODY_BYTES)
            var total = 0
            while (total < buffer.size) {
                val read = input.read(buffer, total, buffer.size - total)
                if (read <= 0) break
                total += read
            }
            String(buffer, 0, total, Charsets.UTF_8)
        }
    }

    private fun fetchMuse(socksPort: Int): Pair<Int, String> {
        val connection = openThroughExit(socksPort, "https://muse.ai/")
        try {
            val status = connection.responseCode
            return status to readBody(connection, status)
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchTraceCountry(socksPort: Int): String {
        val connection = openThroughExit(socksPort, "https://www.cloudflare.com/cdn-cgi/trace")
        try {
            val status = connection.responseCode
            if (status !in 200..299) return ""
            val body = readBody(connection, status)
            return body.lineSequence()
                .firstOrNull { it.startsWith("loc=") }
                ?.removePrefix("loc=")
                ?.trim()
                ?.uppercase(Locale.US)
                ?.takeIf { it.length == 2 }
                .orEmpty()
        } finally {
            connection.disconnect()
        }
    }
}
