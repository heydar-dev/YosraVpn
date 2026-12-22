package com.yosra.vpn.engine.pow

import android.net.VpnService
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The temporary handshake-helper Psiphon behind the foreign WARP exit
 * (official core `--handshake-via`).
 *
 * Deliberately separate from the exit Psiphon in every way, so the two
 * never get mixed up:
 * - own process (:yosrapow3 via [PowPsiphonHandshakeService]), own client,
 *   own SOCKS port ([PowCoreConfig.HANDSHAKE_SOCKS_PORT]) and own data
 *   directory — no shared config, country, port or lifetime;
 * - dials direct on the user's own network: its config has no
 *   UpstreamProxyURL, so it never rides WARP (1820) and never enters the
 *   app TUN (the app package is disallowed from its own TUN and the
 *   service protects its sockets), so no loop is possible;
 * - strict to the chosen handshake country, and it lives only for the
 *   MASQUE HTTP/3 handshake: [withHelper] always stops and closes it,
 *   on success, failure and cancellation alike, leaving no orphan.
 *
 * The exit Psiphon is untouched by all of this: same instance, same
 * ports, same UpstreamProxyURL and same user exit country.
 */
internal class PowHandshakeHelper(private val vpn: VpnService) {

    class Failure(message: String) : Exception(message)

    private val generation = AtomicInteger(0)
    @Volatile private var connected: CompletableDeferred<Boolean>? = null
    @Volatile private var serverRegion: String = ""

    /**
     * Brings the helper up in [country], runs [block] with its SOCKS URL
     * (to hand to the core as `--handshake-via socks5://...`, never a
     * country code, so the core never looks for its own pt binary), then
     * always tears the helper down. Throws [Failure] with a clear reason
     * when the helper cannot connect — the caller must not silently fall
     * back to plain WARP or another country.
     */
    suspend fun <T> withHelper(
        country: String,
        onWaiting: () -> Unit = {},
        block: suspend (socksUrl: String) -> T,
    ): T {
        val gen = generation.incrementAndGet()
        val client = PowPsiphonClient(vpn, Callbacks(gen), PowPsiphonIpc.HANDSHAKE_SERVICE_CLASS)
        try {
            onWaiting()
            AppLogRepository.info(
                LogSource.POW,
                "Handshake helper starting in :yosrapow3 (direct, country=$country, " +
                    "SOCKS ${PowCoreConfig.HANDSHAKE_SOCKS_PORT}, no upstream proxy)",
            )
            if (!connect(client, gen, country)) {
                throw Failure(
                    "Handshake helper Psiphon did not connect in $country; " +
                        "foreign WARP exit not started",
                )
            }
            val region = serverRegion
            if (region.isNotEmpty() && !region.equals(country, ignoreCase = true)) {
                throw Failure(
                    "Handshake helper came out in $region, not $country; " +
                        "foreign WARP exit not started",
                )
            }
            AppLogRepository.success(
                LogSource.POW,
                "Handshake helper connected in $country; MASQUE handshake goes through it",
            )
            return block("socks5://127.0.0.1:${PowCoreConfig.HANDSHAKE_SOCKS_PORT}")
        } finally {
            generation.incrementAndGet()
            withContext(NonCancellable) {
                runCatching { client.stop() }
                runCatching { client.close() }
            }
            AppLogRepository.info(LogSource.POW, "Handshake helper stopped and reaped")
        }
    }

    /** Direct ladder (fronted meek, then light direct), strict country. */
    private suspend fun connect(
        client: PowPsiphonClient,
        gen: Int,
        country: String,
    ): Boolean {
        for (strategy in PowPsiphonProtocols.ladder(direct = true)) {
            if (generation.get() != gen) return false
            val waiter = CompletableDeferred<Boolean>()
            connected = waiter
            serverRegion = ""
            val config = PowPsiphonProtocols.handshakeHelperConfig(
                dataDirectory = dataDirectory(),
                country = country,
                strategy = strategy,
            )
            AppLogRepository.info(
                LogSource.POW,
                "Handshake helper strategy ${strategy.name} (${strategy.label}), " +
                    "waiting up to ${strategy.timeoutSeconds + CONNECT_GRACE_SECONDS}s",
            )
            val started = runCatching { client.start(config) }.getOrDefault(false)
            if (!started) continue
            val ok = withTimeoutOrNull(
                (strategy.timeoutSeconds + CONNECT_GRACE_SECONDS) * 1_000L,
            ) { waiter.await() } ?: false
            if (ok) return true
            AppLogRepository.warning(
                LogSource.POW,
                "Handshake helper strategy ${strategy.name} did not connect in $country",
            )
        }
        return false
    }

    private fun dataDirectory(): String {
        val dir = File(vpn.filesDir, DATA_DIR_NAME)
        if (!dir.isDirectory) dir.mkdirs()
        return dir.absolutePath
    }

    private inner class Callbacks(private val gen: Int) : PowPsiphonClient.Callbacks {
        private fun current(): Boolean = generation.get() == gen

        override fun onConnecting() = Unit

        override fun onConnected() {
            if (current()) connected?.complete(true)
        }

        override fun onExiting() {
            if (current()) connected?.complete(false)
        }

        override fun onListeningSocksProxyPort(port: Int) = Unit

        override fun onDiagnosticMessage(message: String) {
            if (current() && message.startsWith("ActiveTunnel:")) {
                AppLogRepository.info(LogSource.POW, "[handshake helper] ${message.take(200)}")
            }
        }

        override fun onBytesTransferred(sent: Long, received: Long) = Unit

        override fun onClientRegion(region: String) = Unit

        override fun onConnectedServerRegion(region: String) {
            if (current()) serverRegion = region
        }

        override fun onAvailableEgressRegions(regions: List<String>) = Unit

        override fun onClientAddress(address: String) = Unit

        override fun onStartFailed(message: String) {
            if (!current()) return
            AppLogRepository.warning(LogSource.POW, "Handshake helper failed to start: $message")
            connected?.complete(false)
        }
    }

    companion object {
        private const val DATA_DIR_NAME = "psiphon-handshake"
        private const val CONNECT_GRACE_SECONDS = 15
    }
}
