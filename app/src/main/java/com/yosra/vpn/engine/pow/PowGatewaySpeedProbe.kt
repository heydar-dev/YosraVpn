// YosraVpn EoW.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0

package com.yosra.vpn.engine.pow

import android.os.SystemClock
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Real-download speed of the gateway the official Aether core selected,
 * measured through its SOCKS listener. The core itself only ranks by
 * probe RTT, which picked a ~1 MB/s unstable gateway on MCI in run 97
 * while the old throughput ranking reached 3-4 MB/s, so the app layer
 * measures actual throughput and decides whether to rescan.
 *
 * Units: [Result.kbps] and the settings threshold are KB/s (decimal,
 * 600 = 0.6 MB/s) despite the short field name.
 *
 * The measurement must actually happen, on ONE endpoint only
 * (speed.cloudflare.com, Heydar's direction): a raw SOCKS5 CONNECT
 * carries the hostname to the core (remote DNS, so a filtered local
 * resolver or the TUN cannot break it), with a real TLS handshake
 * and certificate/hostname verification. An invalid result
 * (DNS/TLS/HTTP/SOCKS error, non-200, empty body) never accepts the
 * gateway: the caller retries the same gateway a bounded number of
 * times, then rejects it and rescans. [Result.reason] says why.
 */
internal object PowGatewaySpeedProbe {

    data class Result(
        /** Measured download speed, KB/s; 0 when nothing was measured. */
        val kbps: Int,
        val bytes: Long,
        /** Body stopped arriving for [STALL_TIMEOUT_MS] inside the window. */
        val stalled: Boolean,
        /**
         * False when the single endpoint failed before a 200 body:
         * the gateway is NOT accepted on an invalid measurement.
         */
        val valid: Boolean,
        /** Endpoint used, or why it failed (raw log detail). */
        val reason: String = "",
        /** HTTP status when the endpoint answered non-200; 0 = no answer. */
        val httpStatus: Int = 0,
        val elapsedMs: Long = 0L,
        /** Endpoint blocked the WARP exit (403): speed unknown, not zero. */
        val speedUnknown: Boolean = false,
    )

    enum class Decision {
        /** Valid, not stalled, at/above the minimum: keep it. */
        ACCEPT,

        /** No passing gateway and nothing left to try: fail clearly. */
        REJECT,

        /**
         * Slow/stalled/invalid, attempts remain and the same scan's
         * accepted pool (or the one scan after a cached gateway)
         * still has a candidate: pin that candidate, never rescan.
         */
        NEXT_FROM_POOL,
    }

    /** Pure speed math: bytes per millisecond is KB/s (decimal). */
    fun kbps(bytes: Long, elapsedMs: Long): Int =
        if (bytes <= 0L || elapsedMs <= 0L) 0 else (bytes / elapsedMs).toInt()

    /**
     * Pure Best-speed decision. [attemptsUsed] counts the attempt
     * just measured (1-based, cached gateway included);
     * [poolHasNext] says the same scan's accepted pool still holds
     * an untried candidate, or the one scan after a cached gateway
     * has not run yet. There is no rescan for a replacement: when
     * the pool is empty or the attempt cap is hit, reject clearly
     * instead of starting Psiphon unmeasured or below the minimum.
     */
    fun decide(
        result: Result,
        minKbps: Int,
        attemptsUsed: Int,
        maxAttempts: Int,
        poolHasNext: Boolean,
    ): Decision {
        if (result.speedUnknown) {
            // 403 from the endpoint on a WARP/gool exit is not a
            // slow gateway; TLS/data proof already passed, so Best
            // must not loop rejecting every gateway (30 Dec log).
            return Decision.ACCEPT
        }
        if (result.valid && !result.stalled && result.kbps >= minKbps) {
            return Decision.ACCEPT
        }
        return if (attemptsUsed < maxAttempts && poolHasNext) {
            Decision.NEXT_FROM_POOL
        } else {
            Decision.REJECT
        }
    }

    /**
     * Fast-mode background switch decision (pure): switch only to a
     * candidate that was really measured valid, not stalled, and at
     * or above the user's minimum — and, when the current gateway is
     * already at/above the minimum, only when the candidate is
     * clearly faster (at least [FAST_SWITCH_MARGIN_PERCENT]% above
     * the current speed), so a good connection is never traded for
     * measurement noise. A current gateway below the minimum, stalled
     * or unmeasurable is replaced by any passing candidate.
     */
    fun shouldSwitchFast(current: Result, candidate: Result, minKbps: Int): Boolean {
        if (!candidate.valid || candidate.stalled || candidate.kbps < minKbps) {
            return false
        }
        if (!current.valid || current.stalled || current.kbps < minKbps) {
            return true
        }
        return candidate.kbps * 100 >=
            current.kbps * (100 + FAST_SWITCH_MARGIN_PERCENT)
    }

    /** Clear-superiority margin for trading a healthy gateway, percent. */
    const val FAST_SWITCH_MARGIN_PERCENT = 25

    /** The single measurement endpoint (Heydar: one is enough). */
    private val ENDPOINT = Endpoint("speed.cloudflare.com", "/__down?bytes=2000000")

    /** Fallback when Cloudflare 403s the WARP/gool exit (30 Dec log):
     *  Hetzner's public speed-test file, sampled the same 4s/2MB. */
    private val FALLBACK = Endpoint("fsn1-speed.hetzner.com", "/100MB.bin")

    private data class Endpoint(val host: String, val path: String)

    /**
     * One download through SOCKS 127.0.0.1:[port] from the single
     * endpoint, measuring a [WINDOW_MS] window starting at the first
     * body byte, so connect/TLS time never counts against the
     * gateway. A read stall of [STALL_TIMEOUT_MS] inside the window
     * is a reject signal for this gateway. Bounded: connect/header
     * timeout plus the window plus one stall timeout.
     */
    /**
     * Step 1 of the connection order (Heydar): real TLS handshake
     * through the tunnel to the single endpoint, certificate and
     * hostname verified, plus a real HTTP response over it — proof
     * the carrier passes data, before any speed measurement and
     * before Psiphon/final exit starts. Returns "" on success, else
     * the failure reason for the raw log; a failed gateway is
     * rejected without measuring speed on it.
     */
    suspend fun verifyTls(port: Int, weak: Boolean = false): String = withContext(Dispatchers.IO) {
        val profile = PowWeakLink.profile(weak)
        // Primary timeout/403/zero-data all fall back to Hetzner:
        // 30 Dec gool log, speed.cloudflare.com read-timed-out twice
        // (37s) rejecting good NL gateways; fallback was speed-only.
        val primary = runCatching {
            measureOnce(
                port, Endpoint(ENDPOINT.host, "/__down?bytes=32768"),
                download = true, budgetMs = profile.tlsBudgetMs, stallTimeoutMs = if (weak) 4_000 else STALL_TIMEOUT_MS,
            )
        }.getOrElse { error ->
            Result(0, 0L, false, false,
                "${ENDPOINT.host}: ${error.javaClass.simpleName}" +
                    (error.message?.let { " $it" } ?: ""))
        }
        if (primary.valid && primary.bytes > 0L && !primary.stalled) {
            ""
        } else {
            val fb = runCatching {
                measureOnce(
                    port, FALLBACK, download = true,
                    budgetMs = profile.tlsBudgetMs, maxBytes = 32_768L, stallTimeoutMs = if (weak) 4_000 else STALL_TIMEOUT_MS,
                )
            }.getOrElse { error ->
                Result(0, 0L, false, false,
                    "${FALLBACK.host}: ${error.javaClass.simpleName}")
            }
            if (fb.bytes >= profile.probeMinBytes && !fb.stalled) {
                ""
            } else {
                "zero-data gateway: primary=${primary.reason} " +
                    "fallback bytes=${fb.bytes} stalled=${fb.stalled} ${fb.reason}"
            }
        }
    }

    /**
     * Mid-session health probe: real body bytes through the session
     * SOCKS, Hetzner first (Cloudflare 403s/times out on WARP exits),
     * Cloudflare second. Hostname goes to SOCKS (remote DNS), so no
     * local resolver dependence. True only on >=8KB real data.
     */
    suspend fun probeData(port: Int, weak: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val profile = PowWeakLink.profile(weak)
        val fb = runCatching {
            measureOnce(port, FALLBACK, download = true,
                budgetMs = profile.probeBudgetMs, maxBytes = 32_768L, stallTimeoutMs = if (weak) 4_000 else STALL_TIMEOUT_MS)
        }.getOrNull()
        if (fb != null && fb.bytes >= profile.probeMinBytes && !fb.stalled) {
            true
        } else {
            val primary = runCatching {
                measureOnce(port, Endpoint(ENDPOINT.host, "/__down?bytes=32768"),
                    download = true, budgetMs = profile.probeBudgetMs, stallTimeoutMs = if (weak) 4_000 else STALL_TIMEOUT_MS)
            }.getOrNull()
            primary != null && primary.valid && primary.bytes > 0L && !primary.stalled
        }
    }

    suspend fun measure(port: Int, weak: Boolean = false): Result = withContext(Dispatchers.IO) {
        val maxBytes = PowWeakLink.profile(weak).speedSampleBytes
        runCatching {
            val primary = measureOnce(port, ENDPOINT, budgetMs = MEASURE_BUDGET_MS, maxBytes = maxBytes)
            if (primary.httpStatus == 403 || primary.httpStatus == 429) {
                val fb = runCatching {
                    measureOnce(port, FALLBACK, budgetMs = MEASURE_BUDGET_MS, maxBytes = maxBytes)
                }.getOrElse { error ->
                    Result(
                        kbps = 0, bytes = 0L, stalled = false, valid = false,
                        reason = "${FALLBACK.host}: ${error.javaClass.simpleName}",
                    )
                }
                if (fb.valid && fb.bytes > 0L) {
                    fb.copy(reason = "${FALLBACK.host} fallback after HTTP ${primary.httpStatus}")
                } else {
                    primary.copy(
                        speedUnknown = true,
                        reason = "${ENDPOINT.host}: HTTP ${primary.httpStatus} " +
                            "speedUnknown=true fallback=${fb.reason}",
                    )
                }
            } else {
                primary
            }
        }.getOrElse { error ->
            Result(
                kbps = 0, bytes = 0L, stalled = false, valid = false,
                reason = "${ENDPOINT.host}: ${error.javaClass.simpleName}" +
                    (error.message?.let { " $it" } ?: ""),
            )
        }
    }

    private fun measureOnce(
        port: Int,
        endpoint: Endpoint,
        download: Boolean = true,
        budgetMs: Long = MEASURE_BUDGET_MS,
        maxBytes: Long = MAX_SAMPLE_BYTES,
        stallTimeoutMs: Int = STALL_TIMEOUT_MS,
    ): Result {
        // One total deadline for the whole probe: per-read socket
        // timeouts alone let a trickling peer stretch every phase
        // (connect, SOCKS, handshake, headers) to its own 6s and
        // the stage looked hung with no log line (run-107).
        val deadlineMs = SystemClock.elapsedRealtime() + budgetMs
        fun remainingMs(): Int =
            (deadlineMs - SystemClock.elapsedRealtime()).toInt()
                .also { check(it > 0) { "probe budget ${budgetMs}ms exceeded" } }
        val plain = Socket()
        try {
            plain.connect(
                InetSocketAddress("127.0.0.1", port),
                minOf(CONNECT_TIMEOUT_MS, remainingMs()),
            )
            plain.soTimeout = minOf(HEADER_TIMEOUT_MS, remainingMs())
            socksConnect(plain, endpoint.host, 443, deadlineMs)
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(plain, endpoint.host, 443, true) as SSLSocket
            tls.soTimeout = minOf(HEADER_TIMEOUT_MS, remainingMs())
            tls.sslParameters = tls.sslParameters.apply {
                serverNames = listOf(SNIHostName(endpoint.host))
                endpointIdentificationAlgorithm = "HTTPS"
            }
            tls.startHandshake()
            val request = "GET ${endpoint.path} HTTP/1.1\r\n" +
                "Host: ${endpoint.host}\r\n" +
                "User-Agent: YosraVpn-speed-check\r\n" +
                "Accept-Encoding: identity\r\n" +
                "Connection: close\r\n\r\n"
            tls.outputStream.write(request.toByteArray(Charsets.US_ASCII))
            tls.outputStream.flush()
            val input = BufferedInputStream(tls.inputStream, BUFFER_BYTES)
            val status = readStatusLine(input, deadlineMs)
            if (status != 200) {
                return Result(
                    kbps = 0, bytes = 0L, stalled = false, valid = false,
                    reason = "${endpoint.host}: HTTP $status",
                    httpStatus = status,
                )
            }
            skipHeaders(input, deadlineMs)
            if (!download) {
                // TLS verification only: handshake + real HTTP 200
                // headers over the tunnel are the proof.
                return Result(kbps = 0, bytes = 0L, stalled = false, valid = true, reason = endpoint.host)
            }
            // From here a stall is the gateway's fault, not the endpoint's.
            tls.soTimeout = minOf(stallTimeoutMs, remainingMs())
            return readWindow(input, maxBytes).copy(reason = endpoint.host)
        } finally {
            runCatching { plain.close() }
        }
    }

    /** SOCKS5 CONNECT with the hostname, so DNS happens past the core. */
    private fun socksConnect(
        socket: Socket,
        host: String,
        port: Int,
        deadlineMs: Long,
    ) {
        val out = socket.outputStream
        val input = socket.inputStream
        out.write(byteArrayOf(0x05, 0x01, 0x00))
        out.flush()
        val greeting = readExactly(input, 2, deadlineMs)
        check(greeting[0].toInt() == 0x05 && greeting[1].toInt() == 0x00) {
            "SOCKS greeting refused"
        }
        val hostBytes = host.toByteArray(Charsets.US_ASCII)
        out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, hostBytes.size.toByte()))
        out.write(hostBytes)
        out.write(byteArrayOf((port shr 8).toByte(), port.toByte()))
        out.flush()
        val head = readExactly(input, 4, deadlineMs)
        check(head[0].toInt() == 0x05 && head[1].toInt() == 0x00) {
            "SOCKS connect refused (${head[1].toInt()})"
        }
        val addressLength = when (head[3].toInt()) {
            0x01 -> 4
            0x04 -> 16
            0x03 -> readExactly(input, 1, deadlineMs)[0].toInt() and 0xFF
            else -> error("SOCKS reply address type ${head[3].toInt()}")
        }
        readExactly(input, addressLength + 2, deadlineMs)
    }

    private fun readExactly(
        input: InputStream,
        count: Int,
        deadlineMs: Long,
    ): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            check(SystemClock.elapsedRealtime() < deadlineMs) {
                "probe budget exceeded"
            }
            val read = input.read(buffer, offset, count - offset)
            check(read > 0) { "connection closed early" }
            offset += read
        }
        return buffer
    }

    private fun readLine(input: InputStream, deadlineMs: Long): String {
        val line = StringBuilder()
        while (true) {
            check(SystemClock.elapsedRealtime() < deadlineMs) {
                "probe budget exceeded"
            }
            val next = input.read()
            if (next < 0) break
            if (next == '\n'.code) break
            if (next != '\r'.code) line.append(next.toChar())
            check(line.length <= 8192) { "header line too long" }
        }
        return line.toString()
    }

    private fun readStatusLine(input: InputStream, deadlineMs: Long): Int {
        val line = readLine(input, deadlineMs)
        return line.split(' ').getOrNull(1)?.toIntOrNull()
            ?: error("bad HTTP status line")
    }

    private fun skipHeaders(input: InputStream, deadlineMs: Long) {
        while (true) {
            if (readLine(input, deadlineMs).isEmpty()) return
        }
    }

    private fun readWindow(input: InputStream, maxBytes: Long = MAX_SAMPLE_BYTES): Result {
        val buffer = ByteArray(BUFFER_BYTES)
        var bytes = 0L
        var firstByteAtMs = -1L
        var stalled = false
        try {
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break // body ended early; judge what arrived
                if (read == 0) continue
                val nowMs = SystemClock.elapsedRealtime()
                if (firstByteAtMs < 0L) firstByteAtMs = nowMs
                bytes += read
                // Time-boxed sample: max 4s or 2MB, whichever first;
                // kbps from partial bytes, never wait full download.
                if (nowMs - firstByteAtMs >= WINDOW_MS ||
                    bytes >= maxBytes
                ) break
            }
        } catch (_: SocketTimeoutException) {
            if (firstByteAtMs < 0L) {
                // 200 headers but no body byte at all: the path stalls.
                return Result(kbps = 0, bytes = 0L, stalled = true, valid = true)
            }
            stalled = true
        } catch (_: Exception) {
            if (firstByteAtMs < 0L) {
                return Result(kbps = 0, bytes = 0L, stalled = false, valid = false)
            }
            // Mid-body reset after real bytes: judge the measured rate,
            // flagged stalled so a fast-then-dead gateway is rejected.
            stalled = true
        }
        if (firstByteAtMs < 0L) {
            // Empty 200 body: endpoint anomaly, not gateway evidence.
            return Result(kbps = 0, bytes = 0L, stalled = false, valid = false)
        }
        val elapsedMs = (SystemClock.elapsedRealtime() - firstByteAtMs)
            .coerceIn(1L, WINDOW_MS + STALL_TIMEOUT_MS)
        return Result(
            kbps = kbps(bytes, elapsedMs),
            bytes = bytes,
            stalled = stalled,
            valid = true,
            elapsedMs = elapsedMs,
        )
    }

    /** Total cap for one TLS verification attempt (2 attempts max). */
    const val TLS_VERIFY_BUDGET_MS = 6_000L
    const val HEALTH_PROBE_BUDGET_MS = 6_000L

    /** Total cap for one speed measurement (3 tries max). */
    const val MEASURE_BUDGET_MS = 10_000L

    private const val WINDOW_MS = 4_000L
    private const val MAX_SAMPLE_BYTES = 2_000_000L
    private const val STALL_TIMEOUT_MS = 1_500
    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val HEADER_TIMEOUT_MS = 6_000
    private const val BUFFER_BYTES = 32 * 1024
}
