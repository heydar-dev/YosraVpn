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
 * The measurement must actually happen: a single endpoint failing
 * (DNS/TLS/HTTP/SOCKS error, non-200, empty body) used to end the
 * check as "skipped" with no speed at all. Now several independent
 * endpoints are tried in turn over a raw SOCKS5 CONNECT that carries
 * the hostname to the core (remote DNS, so a filtered local resolver
 * or the TUN cannot break it), each with a real TLS handshake and
 * certificate/hostname verification. Only if every endpoint fails is
 * the result invalid, and [Result.reason] says why each one failed.
 */
internal object PowGatewaySpeedProbe {

    data class Result(
        /** Measured download speed, KB/s; 0 when nothing was measured. */
        val kbps: Int,
        val bytes: Long,
        /** Body stopped arriving for [STALL_TIMEOUT_MS] inside the window. */
        val stalled: Boolean,
        /**
         * False only when every endpoint failed before a 200 body:
         * that must never reject a gateway, the caller accepts
         * without ranking.
         */
        val valid: Boolean,
        /** Endpoint used, or why each endpoint failed (raw log detail). */
        val reason: String = "",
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

    private data class Endpoint(val host: String, val path: String)

    /** Independent download endpoints, tried in order until one measures. */
    private val ENDPOINTS = listOf(
        Endpoint("speed.cloudflare.com", "/__down?bytes=8000000"),
        Endpoint("proof.ovh.net", "/files/10Mb.dat"),
        Endpoint("speedtest.tele2.net", "/10MB.zip"),
        Endpoint("cachefly.cachefly.net", "/100mb.test"),
    )

    /**
     * Downloads through SOCKS 127.0.0.1:[port] and measures a
     * [WINDOW_MS] window starting at the first body byte, so
     * connect/TLS time never counts against the gateway. A read stall
     * of [STALL_TIMEOUT_MS] inside the window is a reject signal, but
     * only after another endpoint confirms it is the gateway and not
     * that endpoint. Bounded per endpoint: connect/header timeout
     * plus the window plus one stall timeout.
     */
    suspend fun measure(port: Int): Result = withContext(Dispatchers.IO) {
        val failures = mutableListOf<String>()
        var stalledResult: Result? = null
        for (endpoint in ENDPOINTS) {
            val result = runCatching { measureOnce(port, endpoint) }
                .getOrElse { error ->
                    Result(
                        kbps = 0, bytes = 0L, stalled = false, valid = false,
                        reason = "${endpoint.host}: ${error.javaClass.simpleName}" +
                            (error.message?.let { " $it" } ?: ""),
                    )
                }
            when {
                result.valid && !result.stalled -> return@withContext result
                result.valid -> {
                    // Stalled on this endpoint: keep as evidence, but
                    // confirm on the next endpoint before rejecting.
                    if (stalledResult == null) stalledResult = result
                    failures += "${endpoint.host}: stalled"
                }
                else -> failures += result.reason.ifBlank { "${endpoint.host}: failed" }
            }
        }
        stalledResult?.copy(reason = failures.joinToString("; "))
            ?: Result(
                kbps = 0, bytes = 0L, stalled = false, valid = false,
                reason = failures.joinToString("; "),
            )
    }

    private fun measureOnce(port: Int, endpoint: Endpoint): Result {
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
