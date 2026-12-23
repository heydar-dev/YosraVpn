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
    )

    enum class Decision {
        /** Fast enough (or last attempt): keep this gateway. */
        ACCEPT,

        /** Attempts exhausted without a passing gateway: fail clearly. */
        REJECT,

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
        if (result.valid && !result.stalled && result.kbps >= minKbps) {
            return Decision.ACCEPT
        }
        // Invalid, slow or stalled: never accepted. Rescan while
        // attempts remain; on the last attempt go back to an earlier
        // gateway that measured at/above the minimum (it is re-measured
        // after the pin and must pass then), else reject outright.
        if (attemptsUsed < maxAttempts) return Decision.RESCAN
        return if (bestKbps != null && bestKbps >= minKbps && bestGatewayKnown) {
            Decision.PIN_BEST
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
    private val ENDPOINT = Endpoint("speed.cloudflare.com", "/__down?bytes=8000000")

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
    suspend fun verifyTls(port: Int): String = withContext(Dispatchers.IO) {
        runCatching {
            val result = measureOnce(port, Endpoint(ENDPOINT.host, "/__down?bytes=1"), download = false)
            if (result.valid) "" else result.reason
        }.getOrElse { error ->
            "${ENDPOINT.host}: ${error.javaClass.simpleName}" +
                (error.message?.let { " $it" } ?: "")
        }
    }

    suspend fun measure(port: Int): Result = withContext(Dispatchers.IO) {
        runCatching { measureOnce(port, ENDPOINT) }.getOrElse { error ->
            Result(
                kbps = 0, bytes = 0L, stalled = false, valid = false,
                reason = "${ENDPOINT.host}: ${error.javaClass.simpleName}" +
                    (error.message?.let { " $it" } ?: ""),
            )
        }
    }

    private fun measureOnce(port: Int, endpoint: Endpoint, download: Boolean = true): Result {
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress("127.0.0.1", port), CONNECT_TIMEOUT_MS)
            plain.soTimeout = HEADER_TIMEOUT_MS
            socksConnect(plain, endpoint.host, 443)
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(plain, endpoint.host, 443, true) as SSLSocket
            tls.soTimeout = HEADER_TIMEOUT_MS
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
            val status = readStatusLine(input)
            if (status != 200) {
                return Result(
                    kbps = 0, bytes = 0L, stalled = false, valid = false,
                    reason = "${endpoint.host}: HTTP $status",
                )
            }
            skipHeaders(input)
            if (!download) {
                // TLS verification only: handshake + real HTTP 200
                // headers over the tunnel are the proof.
                return Result(kbps = 0, bytes = 0L, stalled = false, valid = true, reason = endpoint.host)
            }
            // From here a stall is the gateway's fault, not the endpoint's.
            tls.soTimeout = STALL_TIMEOUT_MS
            return readWindow(input).copy(reason = endpoint.host)
        } finally {
            runCatching { plain.close() }
        }
    }

    /** SOCKS5 CONNECT with the hostname, so DNS happens past the core. */
    private fun socksConnect(socket: Socket, host: String, port: Int) {
        val out = socket.outputStream
        val input = socket.inputStream
        out.write(byteArrayOf(0x05, 0x01, 0x00))
        out.flush()
        val greeting = readExactly(input, 2)
        check(greeting[0].toInt() == 0x05 && greeting[1].toInt() == 0x00) {
            "SOCKS greeting refused"
        }
        val hostBytes = host.toByteArray(Charsets.US_ASCII)
        out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, hostBytes.size.toByte()))
        out.write(hostBytes)
        out.write(byteArrayOf((port shr 8).toByte(), port.toByte()))
        out.flush()
        val head = readExactly(input, 4)
        check(head[0].toInt() == 0x05 && head[1].toInt() == 0x00) {
            "SOCKS connect refused (${head[1].toInt()})"
        }
        val addressLength = when (head[3].toInt()) {
            0x01 -> 4
            0x04 -> 16
            0x03 -> readExactly(input, 1)[0].toInt() and 0xFF
            else -> error("SOCKS reply address type ${head[3].toInt()}")
        }
        readExactly(input, addressLength + 2)
    }

    private fun readExactly(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            check(read > 0) { "connection closed early" }
            offset += read
        }
        return buffer
    }

    private fun readLine(input: InputStream): String {
        val line = StringBuilder()
        while (true) {
            val next = input.read()
            if (next < 0) break
            if (next == '\n'.code) break
            if (next != '\r'.code) line.append(next.toChar())
            check(line.length <= 8192) { "header line too long" }
        }
        return line.toString()
    }

    private fun readStatusLine(input: InputStream): Int {
        val line = readLine(input)
        return line.split(' ').getOrNull(1)?.toIntOrNull()
            ?: error("bad HTTP status line")
    }

    private fun skipHeaders(input: InputStream) {
        while (true) {
            if (readLine(input).isEmpty()) return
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

    private const val WINDOW_MS = 4_000L
    private const val STALL_TIMEOUT_MS = 1_500
    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val HEADER_TIMEOUT_MS = 6_000
    private const val BUFFER_BYTES = 32 * 1024
}
