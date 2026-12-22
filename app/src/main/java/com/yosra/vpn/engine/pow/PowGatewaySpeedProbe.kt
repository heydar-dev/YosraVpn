// YosraVpn EoW.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0

package com.yosra.vpn.engine.pow

import android.os.SystemClock
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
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
 * 1200 = 1.2 MB/s) despite the short field name.
 */
internal object PowGatewaySpeedProbe {

    data class Result(
        /** Measured download speed, KB/s; 0 when nothing was measured. */
        val kbps: Int,
        val bytes: Long,
        /** Body stopped arriving for [STALL_TIMEOUT_MS] inside the window. */
        val stalled: Boolean,
        /**
         * False when the measurement itself failed (endpoint/HTTP error
         * before a 200 body): that must never reject a gateway, the
         * caller accepts without ranking.
         */
        val valid: Boolean,
    )

    enum class Decision {
        /** Fast enough (or last attempt): keep this gateway. */
        ACCEPT,

        /** Measurement invalid: keep this gateway, do not rank. */
        ACCEPT_INVALID,

        /** Slow/stalled and attempts remain: rescan for another gateway. */
        RESCAN,

        /** Last attempt slow, but an earlier gateway was fast: pin it. */
        PIN_BEST,
    }

    /** Pure speed math: bytes per millisecond is KB/s (decimal). */
    fun kbps(bytes: Long, elapsedMs: Long): Int =
        if (bytes <= 0L || elapsedMs <= 0L) 0 else (bytes / elapsedMs).toInt()

    /**
     * Pure ranking decision. [attemptsUsed] counts the attempt just
     * measured (1-based); [bestKbps]/[bestGatewayKnown] describe the
     * best earlier attempt of this ranking round, if any.
     */
    fun decide(
        result: Result,
        minKbps: Int,
        attemptsUsed: Int,
        maxAttempts: Int,
        bestKbps: Int?,
        bestGatewayKnown: Boolean,
    ): Decision {
        if (!result.valid) return Decision.ACCEPT_INVALID
        if (!result.stalled && result.kbps >= minKbps) return Decision.ACCEPT
        if (attemptsUsed < maxAttempts) return Decision.RESCAN
        // Last attempt is slow: go back to an earlier fast gateway when
        // we know its address; otherwise a slow connection beats none.
        return if (bestKbps != null && bestKbps >= minKbps && bestGatewayKnown &&
            bestKbps > result.kbps
        ) {
            Decision.PIN_BEST
        } else {
            Decision.ACCEPT
        }
    }

    /**
     * Downloads from Cloudflare's speed endpoint through SOCKS
     * 127.0.0.1:[port] (same pattern as PowPathProbe.verifyManualHttps)
     * and measures a [WINDOW_MS] window starting at the first body byte,
     * so connect/TLS time never counts against the gateway. A read
     * stall of [STALL_TIMEOUT_MS] inside the window is a reject signal,
     * not an endpoint error. Bounded: connect/header timeout plus the
     * window plus one stall timeout.
     */
    suspend fun measure(port: Int): Result = withContext(Dispatchers.IO) {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
        var connection: HttpsURLConnection? = null
        try {
            connection = URL(DOWNLOAD_URL).openConnection(proxy) as HttpsURLConnection
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = HEADER_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            val status = connection.responseCode
            if (status != 200) {
                // Endpoint error: invalid measurement, never a rejection.
                return@withContext Result(kbps = 0, bytes = 0L, stalled = false, valid = false)
            }
            // From here a stall is the gateway's fault, not the endpoint's.
            runCatching { connection.readTimeout = STALL_TIMEOUT_MS }
            readWindow(connection.inputStream)
        } catch (error: Exception) {
            // Failure before/without a 200 body (DNS, TLS, HTTP, SOCKS):
            // invalid, the caller accepts the gateway without ranking.
            Result(kbps = 0, bytes = 0L, stalled = false, valid = false)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun readWindow(input: InputStream): Result {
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
                if (nowMs - firstByteAtMs >= WINDOW_MS) break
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
        )
    }

    private const val DOWNLOAD_URL = "https://speed.cloudflare.com/__down?bytes=8000000"
    private const val WINDOW_MS = 4_000L
    private const val STALL_TIMEOUT_MS = 1_500
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val HEADER_TIMEOUT_MS = 4_000
    private const val BUFFER_BYTES = 32 * 1024
}
