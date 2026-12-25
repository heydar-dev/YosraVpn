package com.yosra.vpn.engine.pow

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import org.json.JSONObject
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
    /** Distinct Psiphon servers probed per connect (first included).
     * Heydar 25 Dec: why only 4? Try distinct servers until the
     * pool is exhausted or this bound, then the Xray hunt. Repeats
     * of an already-blocked server never count toward it. */
    const val MAX_ATTEMPTS = 12

    /** Hard bound on rotation restarts incl. repeat servers, so a
     * pool that keeps replaying one server cannot loop forever. */
    const val MAX_ROTATION_RESTARTS = 24

    /** Muse launch countries Psiphon advertises, cycled during
     * rotation when no strict country is chosen (DE first attempt
     * is the nearby bias; rotation then moves country to country). */
    val ROTATION_COUNTRIES = listOf(
        "GB", "NL", "FR", "US", "CA", "CH", "SE", "FI",
        "JP", "SG", "AU", "DE", "IE", "ES", "IT", "NO",
    )

    /** Xray chained-exit configs probed after Psiphon, bounded. */
    const val MAX_XRAY_ATTEMPTS = 30

    private const val PROBE_TIMEOUT_MS = 8_000
    private const val MAX_BODY_BYTES = 96 * 1024

    enum class Verdict { ACCEPTED, BLOCKED, NETWORK_ERROR }

    data class ProbeResult(
        val verdict: Verdict,
        val httpStatus: Int,
        /** Measured exit country, "" if unknown. */
        val exitCountry: String,
        val reason: String,
        /** Exit IP the outside world sees, "" if unmeasured. */
        val exitIp: String = "",
        /** Reputation flags; null = reputation source did not answer. */
        val proxyFlag: Boolean? = null,
        val hostingFlag: Boolean? = null,
        val mobileFlag: Boolean? = null,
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

    /**
     * Pure classification, unit-tested. Run-121 evidence (Heydar,
     * 25 Dec): muse.ai homepage answered HTTP 200 through a Psiphon
     * US exit while Muse still showed its lock screen inside, so a
     * 200 alone is NEVER acceptance any more. Acceptance requires a
     * Muse launch country AND a clean exit-IP reputation
     * (not flagged proxy/VPN, not hosting/datacenter). A flagged
     * reputation rotates; unknown reputation is unverified, not a
     * pass and not proof of a block.
     */
    fun classify(
        httpStatus: Int,
        body: String,
        exitCountry: String,
        proxyFlag: Boolean? = null,
        hostingFlag: Boolean? = null,
    ): Verdict {
        val text = body.lowercase(Locale.US)
        if (BLOCK_MARKERS.any { it in text }) return Verdict.BLOCKED
        val country = exitCountry.trim().uppercase(Locale.US)
        if (country.length == 2 && !isSupportedCountry(country)) return Verdict.BLOCKED
        if (proxyFlag == true || hostingFlag == true) return Verdict.BLOCKED
        if (country.length == 2 && proxyFlag == false && hostingFlag == false) {
            return Verdict.ACCEPTED
        }
        // Homepage 200 with unknown reputation/country proves
        // nothing about the logged-in lock screen.
        return Verdict.NETWORK_ERROR
    }

    /** Reputation-only verdict for an exit, unit-tested. */
    fun classifyReputation(
        exitCountry: String,
        proxyFlag: Boolean?,
        hostingFlag: Boolean?,
    ): Verdict = classify(0, "", exitCountry, proxyFlag, hostingFlag)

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
     * Region asked of the next rotation start. A strict user choice
     * is kept on every attempt; Automatic cycles Muse launch
     * countries so 12 distinct servers are not all drawn from one
     * flagged national pool. [distinctBlocked] is how many distinct
     * servers have been blocked so far (1-based next attempt - 1).
     */
    fun rotationRegion(strictCountry: String?, distinctBlocked: Int): String? {
        if (strictCountry != null) return strictCountry
        if (distinctBlocked <= 0) return null
        return ROTATION_COUNTRIES[(distinctBlocked - 1) % ROTATION_COUNTRIES.size]
    }

    /** A server is distinct only if neither its diagnostic ID nor
     * its measured exit IP was already blocked this connect. */
    fun isDistinctServer(
        serverId: String,
        exitIp: String,
        blockedServerIds: Set<String>,
        blockedExitIps: Set<String>,
    ): Boolean =
        (serverId.isBlank() || serverId !in blockedServerIds) &&
            (exitIp.isBlank() || exitIp !in blockedExitIps)

    /**
     * Probe through the Psiphon exit SOCKS only: muse.ai (no
     * credentials, no cookies) plus a trace request that measures the
     * exit country the outside world sees. Both requests go through
     * the exit; nothing is resolved or sent on the phone network.
     */
    suspend fun probe(socksPort: Int): ProbeResult = withContext(Dispatchers.IO) {
        // Reputation first: it is the signal that decides rotation.
        // ip-api.com free endpoint (no key; HTTP only on the free
        // tier) is queried THROUGH the exit SOCKS, so it sees and
        // judges the exit IP itself; nothing is sent on the phone
        // network. The settings subtitle discloses this check.
        val reputation = runCatching { fetchReputation(socksPort) }.getOrNull()
        val exitCountry = reputation?.countryCode?.takeIf { it.length == 2 }
            ?: runCatching { fetchTraceCountry(socksPort) }.getOrDefault("")
        val muse = runCatching { fetchMuse(socksPort) }
        val (status, body) = muse.getOrElse { 0 to "" }
        val verdict = classify(
            status, body, exitCountry,
            reputation?.proxy, reputation?.hosting,
        )
        val flags = buildString {
            append("proxy=").append(reputation?.proxy?.toString() ?: "unknown")
            append(" hosting=").append(reputation?.hosting?.toString() ?: "unknown")
            append(" mobile=").append(reputation?.mobile?.toString() ?: "unknown")
        }
        val reason = when (verdict) {
            Verdict.ACCEPTED ->
                "exit country $exitCountry, clean IP reputation ($flags); " +
                    "muse.ai HTTP $status alone is not the acceptance"
            Verdict.BLOCKED -> when {
                exitCountry.isNotBlank() && !isSupportedCountry(exitCountry) ->
                    "exit country $exitCountry is not a Muse launch country ($flags)"
                reputation?.proxy == true || reputation?.hosting == true ->
                    "exit IP flagged as proxy/hosting ($flags), country " +
                        exitCountry.ifBlank { "unknown" } +
                        "; Muse lock screen expected despite muse.ai HTTP $status"
                else -> "muse.ai returned its country/waitlist block (HTTP $status)"
            }
            Verdict.NETWORK_ERROR ->
                "exit reputation unverified ($flags, country " +
                    exitCountry.ifBlank { "unknown" } +
                    "); muse.ai HTTP $status does not prove access"
        }
        ProbeResult(
            verdict, status, exitCountry, reason,
            exitIp = reputation?.query.orEmpty(),
            proxyFlag = reputation?.proxy,
            hostingFlag = reputation?.hosting,
            mobileFlag = reputation?.mobile,
        )
    }

    private data class Reputation(
        val query: String,
        val countryCode: String,
        val proxy: Boolean?,
        val hosting: Boolean?,
        val mobile: Boolean?,
    )

    /**
     * Plain HTTP/1.1 to ip-api.com through the exit SOCKS socket.
     * The free tier has no HTTPS; a raw socket keeps the app's
     * cleartext policy untouched and the request carries no
     * credentials, only the exit IP the server already sees.
     */
    /**
     * Reputation of a known candidate exit IP, queried through the
     * current exit so the phone network never sees it. Lets the
     * Xray hunt pre-filter flagged exits before connecting.
     */
    suspend fun reputationOfIp(socksPort: Int, ip: String): ProbeResult =
        withContext(Dispatchers.IO) {
            val rep = runCatching { fetchReputation(socksPort, ip) }.getOrNull()
            val verdict = classifyReputation(
                rep?.countryCode.orEmpty(), rep?.proxy, rep?.hosting,
            )
            ProbeResult(
                verdict, 0, rep?.countryCode.orEmpty(),
                "candidate exit reputation proxy=${rep?.proxy} hosting=${rep?.hosting}",
                exitIp = ip, proxyFlag = rep?.proxy,
                hostingFlag = rep?.hosting, mobileFlag = rep?.mobile,
            )
        }

    private fun fetchReputation(socksPort: Int, ip: String = ""): Reputation? {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
        Socket(proxy).use { socket ->
            socket.soTimeout = PROBE_TIMEOUT_MS
            socket.connect(InetSocketAddress.createUnresolved("ip-api.com", 80), PROBE_TIMEOUT_MS)
            val request = "GET /json/$ip?fields=status,countryCode,proxy,hosting,mobile,query " +
                "HTTP/1.1\r\nHost: ip-api.com\r\nAccept: application/json\r\n" +
                "Connection: close\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            socket.getOutputStream().flush()
            val buffer = ByteArray(MAX_BODY_BYTES)
            var total = 0
            val input = socket.getInputStream()
            while (total < buffer.size) {
                val read = input.read(buffer, total, buffer.size - total)
                if (read <= 0) break
                total += read
            }
            val raw = String(buffer, 0, total, Charsets.UTF_8)
            val jsonText = raw.substringAfter("\r\n\r\n", "")
            if (jsonText.isBlank()) return null
            val json = JSONObject(jsonText)
            if (json.optString("status") != "success") return null
            fun flag(name: String): Boolean? =
                if (json.has(name) && !json.isNull(name)) json.optBoolean(name) else null
            return Reputation(
                query = json.optString("query"),
                countryCode = json.optString("countryCode")
                    .trim().uppercase(Locale.US),
                proxy = flag("proxy"),
                hosting = flag("hosting"),
                mobile = flag("mobile"),
            )
        }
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
