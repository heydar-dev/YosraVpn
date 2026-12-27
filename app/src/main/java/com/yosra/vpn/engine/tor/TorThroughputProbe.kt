package com.yosra.vpn.engine.tor

import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket

/** Time-boxed HTTP download sample through Tor SOCKS: max 4s or
 *  2MB, whichever first; KB/s from partial bytes, never wait for
 *  the full download on a slow circuit. */
internal object TorThroughputProbe {
    const val BYTES = 2_000_000
    private const val HOST = "speed.cloudflare.com"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val SAMPLE_MS = 4_000L

    fun measureKbps(socksPort: Int): Int =
        measureCappedKbps(socksPort, BYTES, SAMPLE_MS)

    fun measureCappedKbps(
        socksPort: Int, bytes: Int = BYTES, maxMs: Long = SAMPLE_MS,
    ): Int {
        Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))).use { socket ->
            socket.soTimeout = CONNECT_TIMEOUT_MS
            socket.connect(
                InetSocketAddress.createUnresolved(HOST, 80),
                CONNECT_TIMEOUT_MS,
            )
            socket.getOutputStream().apply {
                write("GET /__down?bytes=$bytes HTTP/1.0\r\nHost: $HOST\r\nUser-Agent: Mozilla/5.0\r\n\r\n".toByteArray())
                flush()
            }
            val input = socket.getInputStream()
            val buffer = ByteArray(32 * 1024)
            if (input.read(buffer) <= 0) return 0
            val started = System.nanoTime()
            val deadline = started + maxMs * 1_000_000L
            var total = 0L
            while (total < bytes && System.nanoTime() < deadline) {
                socket.soTimeout = ((deadline - System.nanoTime()) /
                    1_000_000L).coerceIn(200L, maxMs).toInt()
                val n = try {
                    input.read(buffer)
                } catch (e: Exception) {
                    if (total > 0L) break else throw e
                }
                if (n < 0) break
                total += n
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            val result = kbps(total, System.nanoTime() - started)
            AppLogRepository.info(
                LogSource.TOR,
                "Tor speed sample bytes=$total elapsedMs=$elapsedMs " +
                    "kbps=$result cap=${maxMs}ms/${bytes}B",
            )
            return result
        }
    }

    fun kbps(bytes: Long, elapsedNanos: Long): Int {
        if (bytes < 16_384 || elapsedNanos <= 0) return 0
        return ((bytes / 1024.0) / (elapsedNanos / 1e9)).toInt()
    }
}
