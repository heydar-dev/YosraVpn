package com.yosra.vpn.engine.personal

import android.content.ContentResolver
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import com.tim.basevpn.state.ConnectionState as OvpnState
import com.tim.openvpn.OpenVPNThreadv3
import com.tim.openvpn.model.CIDRIP
import com.tim.openvpn.service.IOpenVPNService
import com.yosra.vpn.auto.XrayFlowStageId
import com.yosra.vpn.auto.XrayLiveFlow
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import com.yosra.vpn.profiles.OpenVpnConfParser
import com.yosra.vpn.profiles.ProxyProfile
import com.yosra.vpn.profiles.ProxyProtocol
import com.yosra.vpn.profiles.ProtonOpenVpnCatalog
import android.net.NetworkCapabilities
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import com.yosra.vpn.settings.AdvancedSettingsData
import com.yosra.vpn.vpn.AppRoutingPreferences
import com.yosra.vpn.vpn.TunStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Personal-config engines: AmneziaWG (amneziawg-go device on the TUN fd)
 * and OpenVPN (OpenVPN3 via the tim06 library, TUN built by our own
 * VpnService so notification/routing stay Yosra's). Secrets (private key,
 * .ovpn text, credentials) never reach the log or the steps.
 */
class PersonalConnectionCoordinator(private val service: VpnService) : IOpenVPNService {
    private val appContext = service.applicationContext
    private val store = PersonalEngineStore(appContext)

    @Volatile private var activeProfile: ProxyProfile? = null
    @Volatile private var tunDescriptor: ParcelFileDescriptor? = null
    @Volatile private var ovpnThread: OpenVPNThreadv3? = null
    @Volatile private var ovpnJavaThread: Thread? = null
    @Volatile private var lastLoggedState: OvpnState? = null
    @Volatile private var ovpnState: OvpnState = OvpnState.IDLE
    @Volatile private var ovpnStopped = false

    // OpenVPN TUN builder accumulation (server-pushed values).
    private var ovpnMtu = 1500
    private val ovpnDns = mutableListOf<String>()
    private val ovpnRoutes = mutableListOf<Pair<String, Int>>()
    private val ovpnRoutesV6 = mutableListOf<Pair<String, Int>>()
    private var ovpnLocalIp: CIDRIP? = null
    private var ovpnLocalIpV6: String = ""

    fun isPersonal(profile: ProxyProfile): Boolean =
        profile.protocol == ProxyProtocol.AMNEZIAWG ||
            profile.protocol == ProxyProtocol.OPENVPN ||
            (profile.protocol == ProxyProtocol.WIREGUARD && store.snapshot().amneziaJunkEnabled)

    fun isRunning(): Boolean = activeProfile != null &&
        (tunDescriptor != null || ovpnThread != null)

    /** OpenVPN state for health checks; null for non-OpenVPN profiles. */
    fun ovpnStateName(): String? =
        if (activeProfile?.protocol == ProxyProtocol.OPENVPN) ovpnState.name else null

    fun stats(): TunStats {
        val profile = activeProfile ?: return TunStats.ZERO
        return runCatching {
            when (profile.protocol) {
                ProxyProtocol.OPENVPN -> {
                    val stats = ovpnThread?.transport_stats()
                    TunStats(
                        txPackets = stats?.packetsOut ?: 0L,
                        txBytes = stats?.bytesOut ?: 0L,
                        rxPackets = stats?.packetsIn ?: 0L,
                        rxBytes = stats?.bytesIn ?: 0L,
                    )
                }
                else -> {
                    val values = AmneziaWgNative.nativeStats()
                    TunStats(txPackets = 0L, txBytes = values.getOrElse(1) { 0L }, rxPackets = 0L, rxBytes = values.getOrElse(0) { 0L })
                }
            }
        }.getOrDefault(TunStats.ZERO)
    }

    /** Returns the profile actually connected (Proton speed ranking may switch). */
    suspend fun connect(settings: AdvancedSettingsData, profile: ProxyProfile): ProxyProfile {
        stop()
        activeProfile = profile
        try {
            return when (profile.protocol) {
                ProxyProtocol.OPENVPN ->
                    if (profile.id.startsWith("proton:")) connectProton(profile)
                    else { connectOpenVpn(profile); profile }
                else -> { connectAmnezia(profile); profile }
            }
        } catch (error: CancellationException) {
            stop()
            throw error
        } catch (error: Throwable) {
            if (profile.id.startsWith("proton:")) {
                ProtonStepStore.note("Proton failed · ${error.message.orEmpty().take(80)}", failed = true)
                ProtonStepStore.finish(ok = false)
            }
            stop()
            throw error
        }
    }

    /**
     * Proton connect: the user picks a country (or Auto); testing happens
     * here, during connection, with real OpenVPN handshake attempts —
     * sequentially, live steps + raw log per server, first working wins.
     * There is no pre-test: the old ICMP/TCP-443 probe rejected every
     * server on filtered networks (ICMP dropped, hostname DNS poisoned)
     * even though the real config connects. Speed ranking (own settings,
     * speed.cloudflare.com) applies only after a server is connected.
     */
    private suspend fun connectProton(first: ProxyProfile): ProxyProfile {
        val settings = store.snapshot()
        check(settings.protonUsername.isNotBlank() &&
            settings.protonPassword.isNotBlank()) {
            "Proton account is not saved yet"
        }
        val bad = protonNoDataSet()
        val rememberedBad = (settings.protonServerHostname to
            settings.protonServerProtocol.lowercase()) in bad
        if (rememberedBad) {
            AppLogRepository.warning(
                LogSource.PERSONAL,
                "Proton remembered server skipped first (no-data): " +
                    "${settings.protonServerHostname}/${settings.protonServerProtocol}",
            )
        }
        val allCandidates = ProtonOpenVpnCatalog.candidates(
            appContext,
            country = settings.protonCountry,
            freeOnly = settings.protonFreeOnly,
            protocol = settings.protonProtocol,
            preferredHostname = if (rememberedBad) "" else settings.protonServerHostname,
            preferredProtocol = if (rememberedBad) "" else settings.protonServerProtocol,
        )
        check(allCandidates.isNotEmpty()) { "No Proton servers for the chosen country" }
        ProtonStepStore.reset()
        // Ping-like parallel probe first (v2rayNG style) over known-IP
        // servers; hostname-only entries never attempted (no A record).
        val candidates = shortlistProtonCandidates(allCandidates, settings.protonProtocol)
        ProtonStepStore.note(
            "Proton connecting · " +
                "${settings.protonCountry.ifBlank { "auto" }} · " +
                "${settings.protonProtocol.uppercase()} · " +
                "${candidates.size} servers to try",
        )
        AppLogRepository.info(
            LogSource.PERSONAL,
            "Proton connect country=${settings.protonCountry.ifBlank { "auto" }} " +
                "protocol=${settings.protonProtocol} candidates=${candidates.size} " +
                "freeOnly=${settings.protonFreeOnly} ranking=${settings.protonSpeedRanking}",
        )
        fun remember(serverName: String, hostname: String, proto: String) {
            val current = store.snapshot()
            store.save(
                current.copy(
                    protonServerHostname = hostname,
                    protonServerProtocol = proto,
                    protonServerLatencyMs = 0,
                    protonCandidates = current.protonCandidates,
                    protonNoDataServers = pruneNoData(current.protonNoDataServers)
                        .filterNot { it.first == hostname && it.second == proto }
                        .joinToString(";") { "${it.first}|${it.second}|${it.third}" },
                ),
            )
            AppLogRepository.info(
                LogSource.PERSONAL,
                "Proton selected server=$serverName host=$hostname proto=$proto",
            )
        }
        val maxMeasured = when (settings.protonSpeedRanking) {
            "best" -> 3
            "fast" -> 2
            else -> 1
        }
        var measured = 0
        var bestProfile: ProxyProfile? = null
        var bestServer: Pair<String, String>? = null
        var bestKbps = -1L
        var lastError: Throwable? = null
        for ((index, entry) in candidates.withIndex()) {
            currentCoroutineContext().ensureActive()
            val (server, proto) = entry
            val candidate = ProtonOpenVpnCatalog.profile(
                server, proto, settings.protonUsername, settings.protonPassword,
            )
            stop()
            activeProfile = candidate
            val port = if (proto == "tcp") 443 else 1194
            ProtonStepStore.note(
                "Proton trying ${index + 1}/${candidates.size} · " +
                    "${server.name} · ${server.ip}:$port/${proto.uppercase()}",
            )
            AppLogRepository.info(
                LogSource.PERSONAL,
                "Proton attempt ${index + 1}/${candidates.size} server=${server.name} " +
                    "country=${server.country} host=${server.ip} port=$port proto=$proto",
            )
            val started = System.currentTimeMillis()
            try {
                connectOpenVpn(candidate, timeoutMs = PROTON_ATTEMPT_TIMEOUT_MS)
            } catch (error: CancellationException) {
                stop()
                throw error
            } catch (error: Throwable) {
                lastError = error
                val reason = error.message.orEmpty().take(90)
                ProtonStepStore.scan(
                    server.name, accepted = false,
                    detail = "${server.ip}:$port/${proto.uppercase()} $reason",
                )
                AppLogRepository.warning(
                    LogSource.PERSONAL,
                    "Proton attempt failed server=${server.name} " +
                        "host=${server.ip}:$port/$proto " +
                        "afterMs=${System.currentTimeMillis() - started} reason=$reason",
                )
                continue
            }
            ProtonStepStore.scan(
                server.name, accepted = true,
                detail = "${server.ip}:$port/${proto.uppercase()} " +
                    "handshake ${System.currentTimeMillis() - started}ms",
            )
            AppLogRepository.success(
                LogSource.PERSONAL,
                "Proton handshake ok server=${server.name} host=${server.ip}:$port/$proto " +
                    "afterMs=${System.currentTimeMillis() - started}",
            )
            // Handshake is not enough: SG-FREE#14 handshook, then rx
            // froze while tx grew. Prove real data through the TUN
            // (generate_204 bound to the VPN network + rx growth)
            // before accepting, in every ranking mode.
            ProtonStepStore.note("Proton verifying data · ${server.name}")
            val proof = verifyProtonData()
            if (proof == null) {
                markProtonNoData(server.hostname, proto)
                lastError = IllegalStateException(
                    "Proton ${server.name} handshook but carried no data",
                )
                ProtonStepStore.scan(
                    server.name, accepted = false,
                    detail = "${server.ip}:$port/${proto.uppercase()} no data",
                )
                ProtonStepStore.note(
                    "Proton no data · ${server.name} · trying next server",
                )
                AppLogRepository.warning(
                    LogSource.PERSONAL,
                    "Proton no-data rejected server=${server.name} " +
                        "host=${server.ip}:$port/$proto " +
                        "rx=${stats().rxBytes} tx=${stats().txBytes}; trying next",
                )
                continue
            }
            ProtonStepStore.note(
                "Proton data verified · ${server.name} · ${proof}ms",
            )
            AppLogRepository.success(
                LogSource.PERSONAL,
                "Proton data verified server=${server.name} " +
                    "host=${server.ip}:$port/$proto proofMs=$proof " +
                    "rx=${stats().rxBytes} tx=${stats().txBytes}",
            )
            if (settings.protonSpeedRanking == "off") {
                remember(server.name, server.hostname, proto)
                ProtonStepStore.note("Proton connected · ${candidate.name}")
                ProtonStepStore.finish(ok = true)
                return candidate
            }
            measured++
            val kbps = measureProtonSpeedKbps()
            if (kbps == null) {
                // Data was already proven sustained above; a failed
                // speed probe is inconclusive, not proof of no data.
                // Never blacklist/reject every server for it.
                AppLogRepository.warning(
                    LogSource.PERSONAL,
                    "Proton speed probe inconclusive server=${server.name} " +
                        "rx=${stats().rxBytes}; data already verified",
                )
                if (settings.protonSpeedRanking == "fast") {
                    remember(server.name, server.hostname, proto)
                    ProtonStepStore.note("Proton connected · ${candidate.name}")
                    ProtonStepStore.finish(ok = true)
                    return candidate
                }
                if (bestProfile == null) {
                    bestProfile = candidate
                    bestServer = server.hostname to proto
                    bestKbps = 0L
                }
                if (measured >= maxMeasured) break
                continue
            }
            if (kbps > bestKbps) {
                bestKbps = kbps
                bestProfile = candidate
                bestServer = server.hostname to proto
            }
            val mbps = String.format(java.util.Locale.US, "%.1f", kbps / 1000.0)
            if (kbps >= settings.protonSpeedMinKbps) {
                ProtonStepStore.note("Proton speed accepted $mbps MB/s")
                ProtonStepStore.note("Proton data verified · $mbps MB/s")
                remember(server.name, server.hostname, proto)
                ProtonStepStore.note("Proton connected · ${candidate.name}")
                ProtonStepStore.finish(ok = true)
                return candidate
            }
            ProtonStepStore.note("Proton speed below minimum $mbps MB/s")
            AppLogRepository.info(
                LogSource.PERSONAL,
                "Proton speed candidate=${candidate.name} kbps=$kbps " +
                    "minKbps=${settings.protonSpeedMinKbps} ranking=${settings.protonSpeedRanking}",
            )
            if (measured >= maxMeasured) break
        }
        // Every measured candidate was below the minimum: keep the best
        // measured one connected rather than leaving the user offline.
        val fallback = bestProfile
        if (fallback != null && bestServer != null) {
            if (activeProfile?.id != fallback.id) {
                stop()
                activeProfile = fallback
                connectOpenVpn(fallback, timeoutMs = PROTON_ATTEMPT_TIMEOUT_MS)
                check(verifyProtonData() != null) {
                    "Proton ${fallback.name} carried no data on reconnect"
                }
            }
            remember(fallback.name, bestServer.first, bestServer.second)
            ProtonStepStore.note("Proton connected · ${fallback.name}")
            ProtonStepStore.finish(ok = true)
            return fallback
        }
        throw lastError ?: IllegalStateException(
            "Proton: no server answered in " +
                settings.protonCountry.ifBlank { "any country" },
        )
    }

    /**
     * Ping-like parallel probe (v2rayNG style) over known-IP servers
     * only. The invented hostname pattern (us-free-1.protonvpn.com etc.)
     * has NO public A record (DoH-checked 26 Dec), so hostname-only
     * catalog entries can never connect and are never attempted; the
     * catalog now holds only the 10 servers whose entry IPs came from
     * uploaded official configs. TCP 443 connect probe in parallel
     * (all at once, 1.8s), RTT-sorted; only answering servers get a
     * real handshake, fastest first. UDP cannot be pinged (tls-crypt
     * drops unauthenticated resets) and 5 parallel OpenVPN tunnels are
     * unsafe on one TUN/engine state, so UDP handshakes run only on
     * TCP-answering servers, capped; if TCP is blocked wholesale, a
     * bounded UDP try still runs. Remembered last-healthy pair first.
     * Disconnect closes probe sockets immediately.
     */
    private suspend fun shortlistProtonCandidates(
        all: List<Pair<com.yosra.vpn.profiles.ProtonServer, String>>,
        protocol: String,
    ): List<Pair<com.yosra.vpn.profiles.ProtonServer, String>> {
        val started = System.currentTimeMillis()
        val literal = Regex("[0-9]+(\\.[0-9]+){3}")
        val known = all.filter { it.first.ip.matches(literal) }
        val skipped = all.size - known.size
        val servers = known.map { it.first }.distinctBy { it.hostname }
        val openSockets = java.util.Collections.synchronizedSet(mutableSetOf<Socket>())
        val cancelHook = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
            synchronized(openSockets) { openSockets.forEach { runCatching { it.close() } } }
            }
        }
        try {
            val results = mutableListOf<Triple<com.yosra.vpn.profiles.ProtonServer, Boolean, Long>>()
            for (batch in servers.chunked(32)) {
                currentCoroutineContext().ensureActive()
                results += coroutineScope {
                    batch.map { server ->
                    async(Dispatchers.IO) {
                        val t0 = System.currentTimeMillis()
                        val ok = runCatching {
                            val socket = Socket()
                            openSockets += socket
                            try {
                                runCatching { service.protect(socket) }
                                socket.connect(InetSocketAddress(server.ip, 443), 1_800)
                                true
                            } finally {
                                openSockets -= socket
                                runCatching { socket.close() }
                            }
                        }.getOrDefault(false)
                        Triple(server, ok, System.currentTimeMillis() - t0)
                        }
                    }.awaitAll()
                }
                ProtonStepStore.note(
                    "Proton probe ${results.size}/${servers.size} · " +
                        "${results.count { it.second }} answering",
                )
            }
            currentCoroutineContext().ensureActive()
            val rtt = results.filter { it.second }
                .associate { it.first.hostname to it.third }
            for ((server, ok, ms) in results) {
                ProtonStepStore.scan(
                    server.name, accepted = ok,
                    detail = "${server.ip}:443 " +
                        if (ok) "ping ${ms}ms" else "no answer",
                )
            }
            ProtonStepStore.note(
                "Proton probe ${servers.size} servers · ${rtt.size} answering",
            )
            AppLogRepository.info(
                LogSource.PERSONAL,
                "Proton probe total=${servers.size} reachable=${rtt.size} " +
                    "hostnameOnlySkipped=$skipped " +
                    "elapsedMs=${System.currentTimeMillis() - started}",
            )
            // Persist probe RTTs so settings/home show real ping per
            // country/server instead of an empty chip.
            runCatching {
                val cur = store.snapshot()
                store.save(cur.copy(protonCandidates =
                    results.filter { it.second }
                        .joinToString(";") { "${it.first.hostname}=${it.third}" }))
            }
            val bad = protonNoDataSet()
            val remembered = known.firstOrNull()
                ?.takeIf { (it.first.hostname to it.second) !in bad }
            val answering = known.filter { rtt.containsKey(it.first.hostname) }
                .sortedWith(
                    compareBy<Pair<com.yosra.vpn.profiles.ProtonServer, String>> {
                        if ((it.first.hostname to it.second) in bad) 1 else 0
                    }.thenBy {
                        if (it.second == "tcp") 0 else 1
                    }.thenBy { rtt[it.first.hostname] ?: Long.MAX_VALUE },
                )
            val shortlisted = answering.filter { it.second == "tcp" }.take(36) +
                answering.filter { it.second == "udp" }.take(16)
            val fallback = if (shortlisted.isEmpty() &&
                protocol.lowercase() != "tcp"
            ) {
                known.filter { it.second == "udp" }.take(16)
            } else {
                emptyList()
            }
            if (fallback.isNotEmpty()) {
                AppLogRepository.info(
                    LogSource.PERSONAL,
                    "Proton probe fallback attempts=${fallback.size} " +
                        "reason=tcp-blocked-udp-try",
                )
            }
            val ordered = (listOfNotNull(remembered) + shortlisted + fallback)
                .distinctBy { it.first.ip to it.second }
            // No-data servers only as last resort, never first while a
            // clean answering server exists.
            val clean = ordered.filter { (it.first.hostname to it.second) !in bad }
            return if (clean.isNotEmpty()) clean + ordered.filter { it !in clean }
            else ordered
        } finally {
            cancelHook?.dispose()
        }
    }

    private fun pruneNoData(raw: String): List<Triple<String, String, Long>> {
        val cutoff = System.currentTimeMillis() - PROTON_NO_DATA_TTL_MS
        return raw.split(';').mapNotNull { entry ->
            val parts = entry.split('|')
            val at = parts.getOrNull(2)?.toLongOrNull() ?: return@mapNotNull null
            if (parts.size < 3 || at < cutoff) null
            else Triple(parts[0], parts[1].lowercase(), at)
        }
    }

    private fun protonNoDataSet(): Set<Pair<String, String>> =
        pruneNoData(store.snapshot().protonNoDataServers)
            .map { it.first to it.second }.toSet()

    fun markProtonNoData(hostname: String, proto: String) {
        if (hostname.isBlank()) return
        val current = store.snapshot()
        val kept = pruneNoData(current.protonNoDataServers)
            .filterNot { it.first == hostname && it.second == proto.lowercase() }
        store.save(
            current.copy(
                protonNoDataServers = (kept + Triple(
                    hostname, proto.lowercase(), System.currentTimeMillis(),
                )).takeLast(24)
                    .joinToString(";") { "${it.first}|${it.second}|${it.third}" },
                // A no-data server must not stay the remembered first try.
                protonServerHostname = if (current.protonServerHostname == hostname) ""
                    else current.protonServerHostname,
                protonServerProtocol = if (current.protonServerHostname == hostname) ""
                    else current.protonServerProtocol,
            ),
        )
    }

    /** Stall recovery: mark the active Proton server no-data so the
     *  reconnect goes to the next server, not the same one first. */
    fun markActiveProtonNoData(): String? {
        val id = activeProfile?.id ?: return null
        if (!id.startsWith("proton:")) return null
        val parts = id.removePrefix("proton:").split(':')
        val hostname = parts.getOrNull(0).orEmpty()
        val proto = parts.getOrNull(1).orEmpty().ifBlank { "tcp" }
        if (hostname.isBlank()) return null
        markProtonNoData(hostname, proto)
        AppLogRepository.warning(
            LogSource.PERSONAL,
            "Proton stalled server marked no-data host=$hostname/$proto; " +
                "recovery will try next server first",
        )
        return hostname
    }

    /**
     * Real-data proof after handshake: HTTPS generate_204 bound to the
     * VPN network (the app itself is excluded from TUN routing, so an
     * unbound request could leak around a dead tunnel) plus rx growth
     * on the OpenVPN counters. Returns proof ms, null = no data.
     */
    private suspend fun verifyProtonData(): Long? {
        // TUN/network registration and pushed DNS lag the CONNECTED
        // callback. Run166 rejected every server ~0.5s after
        // handshake: all generate_204 probes failed instantly before
        // the VPN network/route was usable. Wait for the VPN network,
        // settle, then retry rounds with real per-attempt timeouts and
        // logged reasons; only sustained failure is no-data.
        val overallStarted = System.currentTimeMillis()
        val deadline = overallStarted + PROTON_DATA_TIMEOUT_MS
        var vpn: android.net.Network? = null
        while (System.currentTimeMillis() < deadline) {
            currentCoroutineContext().ensureActive()
            val cm = appContext.getSystemService(ConnectivityManager::class.java)
            vpn = cm.allNetworks.firstOrNull { network ->
                cm.getNetworkCapabilities(network)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
            if (vpn != null && tunDescriptor != null) break
            delay(250)
        }
        if (vpn == null) {
            AppLogRepository.warning(
                LogSource.PERSONAL,
                "Proton data proof inconclusive: VPN network not registered " +
                    "within ${PROTON_DATA_TIMEOUT_MS}ms rx=${stats().rxBytes}",
            )
            return null
        }
        delay(1_200)
        val targets = listOf(
            "https://www.gstatic.com/generate_204",
            "https://cp.cloudflare.com/generate_204",
            "https://www.google.com/generate_204",
        )
        var round = 0
        while (System.currentTimeMillis() < deadline) {
            round++
            for (url in targets) {
                currentCoroutineContext().ensureActive()
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 1_000) break
                val rxBefore = stats().rxBytes
                var failure = ""
                val ok = withContext(Dispatchers.IO) {
                    try {
                        val cm = appContext.getSystemService(ConnectivityManager::class.java)
                        val network = cm.allNetworks.firstOrNull { n ->
                            cm.getNetworkCapabilities(n)
                                ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                        } ?: throw IllegalStateException("VPN network disappeared")
                        val connection = network.openConnection(URL(url))
                            as HttpsURLConnection
                        try {
                            val t = remaining.coerceAtMost(4_000L).toInt()
                            connection.connectTimeout = t
                            connection.readTimeout = t
                            connection.instanceFollowRedirects = false
                            connection.responseCode in 200..399
                        } finally {
                            connection.disconnect()
                        }
                    } catch (e: Throwable) {
                        failure = "${e.javaClass.simpleName}: ${e.message.orEmpty().take(80)}"
                        false
                    }
                }
                AppLogRepository.info(
                    LogSource.PERSONAL,
                    "Proton data proof round=$round target=$url ok=$ok " +
                        "rxDelta=${stats().rxBytes - rxBefore}" +
                        if (failure.isNotBlank()) " failure=$failure" else "",
                )
                if (!ok) continue
                // Sustained proof: real download through VPN network.
                // 64KB is enough to separate live from rx-frozen and
                // realistic on slow TCP; require matching rx growth.
                var sustainedFailure = ""
                val sustained = withContext(Dispatchers.IO) {
                    try {
                        val cm = appContext.getSystemService(ConnectivityManager::class.java)
                        val network = cm.allNetworks.firstOrNull { n ->
                            cm.getNetworkCapabilities(n)
                                ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                        } ?: throw IllegalStateException("VPN network disappeared")
                        var bytes = 0L
                        val conn = network.openConnection(
                            URL("https://speed.cloudflare.com/__down?bytes=65536"),
                        ) as HttpsURLConnection
                        conn.connectTimeout = 5_000
                        conn.readTimeout = 8_000
                        conn.inputStream.use { input ->
                            val buffer = ByteArray(16 * 1024)
                            while (bytes < 65_536L) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                bytes += read
                            }
                        }
                        bytes
                    } catch (e: Throwable) {
                        sustainedFailure =
                            "${e.javaClass.simpleName}: ${e.message.orEmpty().take(80)}"
                        0L
                    }
                }
                repeat(10) {
                    if (sustained >= 32_768L &&
                        stats().rxBytes - rxBefore >= 32_768L
                    ) {
                        return System.currentTimeMillis() - overallStarted
                    }
                    delay(200)
                }
                AppLogRepository.warning(
                    LogSource.PERSONAL,
                    "Proton sustained proof round=$round bytes=$sustained " +
                        "rxDelta=${stats().rxBytes - rxBefore}" +
                        if (sustainedFailure.isNotBlank())
                            " failure=$sustainedFailure" else "",
                )
                // generate_204 answered through tunnel: if rx also
                // grew materially, accept even if speed host failed.
                if (stats().rxBytes - rxBefore >= 16_384L) {
                    return System.currentTimeMillis() - overallStarted
                }
            }
            // DNS-independent proof: TLS handshake to an IP literal
            // through the VPN network. Separates pushed-DNS failure
            // (probe inconclusive) from a tunnel carrying no data.
            run {
                val rxBefore = stats().rxBytes
                var failure = ""
                val ok = withContext(Dispatchers.IO) {
                    try {
                        val cm = appContext.getSystemService(ConnectivityManager::class.java)
                        val network = cm.allNetworks.firstOrNull { n ->
                            cm.getNetworkCapabilities(n)
                                ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                        } ?: throw IllegalStateException("VPN network disappeared")
                        val raw = network.socketFactory.createSocket()
                        raw.connect(InetSocketAddress("1.1.1.1", 443), 4_000)
                        val tls = (javax.net.ssl.SSLSocketFactory.getDefault()
                            as javax.net.ssl.SSLSocketFactory)
                            .createSocket(raw, "one.one.one.one", 443, true)
                            as javax.net.ssl.SSLSocket
                        tls.soTimeout = 5_000
                        tls.startHandshake()
                        tls.close()
                        true
                    } catch (e: Throwable) {
                        failure = "${e.javaClass.simpleName}: ${e.message.orEmpty().take(80)}"
                        false
                    }
                }
                AppLogRepository.info(
                    LogSource.PERSONAL,
                    "Proton data proof round=$round target=tls://1.1.1.1:443 ok=$ok " +
                        "rxDelta=${stats().rxBytes - rxBefore}" +
                        if (failure.isNotBlank()) " failure=$failure" else "",
                )
                if (ok && stats().rxBytes - rxBefore >= 512L) {
                    return System.currentTimeMillis() - overallStarted
                }
            }
            if (System.currentTimeMillis() < deadline) delay(700)
        }
        AppLogRepository.warning(
            LogSource.PERSONAL,
            "Proton data proof exhausted rounds=$round " +
                "elapsedMs=${System.currentTimeMillis() - overallStarted} " +
                "rx=${stats().rxBytes} tx=${stats().txBytes}",
        )
        return null
    }

    /** Download speed through the VPN network only; null = invalid. */
    private suspend fun measureProtonSpeedKbps(): Long? = withContext(Dispatchers.IO) {
        repeat(2) {
            val result = runCatching {
                val cm = appContext.getSystemService(ConnectivityManager::class.java)
                val vpn = cm.allNetworks.firstOrNull { network ->
                    cm.getNetworkCapabilities(network)
                        ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                } ?: return@runCatching null
                val rxBefore = stats().rxBytes
                val started = System.currentTimeMillis()
                var bytes = 0L
                val connection = vpn.openConnection(
                    URL("https://speed.cloudflare.com/__down?bytes=8000000"),
                ) as HttpsURLConnection
                connection.connectTimeout = 5_000
                connection.readTimeout = 8_000
                connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (bytes < 2_000_000L &&
                        System.currentTimeMillis() - started < 8_000L
                    ) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        bytes += read
                    }
                }
                val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                val rxDelta = stats().rxBytes - rxBefore
                // Data proof: the tunnel itself must have carried it.
                if (bytes <= 0L || rxDelta <= 0L) null
                else bytes * 8L / elapsed
            }.getOrNull()
            if (result != null) return@withContext result
        }
        null
    }

    fun stop() {
        runCatching { ovpnThread?.stopVPN() }
        // Wait for the old OpenVPN thread to die: its late callbacks
        // (openvpnStopped/state) otherwise poison the next attempt,
        // e.g. TCP after a UDP try failing instantly.
        val dying = ovpnJavaThread
        if (dying != null && dying !== Thread.currentThread()) {
            runCatching { dying.join(3_000) }
        }
        ovpnJavaThread = null
        ovpnThread = null
        ovpnState = OvpnState.IDLE
        runCatching { AmneziaWgNative.nativeStop() }
        runCatching { tunDescriptor?.close() }
        tunDescriptor = null
        activeProfile = null
    }

    // ---- AmneziaWG ----

    private suspend fun connectAmnezia(profile: ProxyProfile) {
        val settings = store.snapshot()
        val ownParams = parseParams(profile.wgAmneziaParams)
        val params = if (ownParams.isNotEmpty()) ownParams else settings.junkParams()
        val engineLabel = if (profile.protocol == ProxyProtocol.AMNEZIAWG) "AmneziaWG" else "WireGuard + Amnezia"
        XrayLiveFlow.start(
            XrayFlowStageId.CONNECT,
            "$engineLabel · ${profile.serverHost}:${profile.serverPort}",
            listOf(
                "engine" to engineLabel,
                "amnezia" to when {
                    ownParams.isNotEmpty() -> "on (config params: " + params.entries.sortedBy { it.key }.joinToString(" ") { "${it.key}=${it.value}" } + ")"
                    params.isNotEmpty() -> "on (Jc=${params["jc"]} Jmin=${params["jmin"]} Jmax=${params["jmax"]})"
                    else -> "off"
                },
            ),
        )
        AppLogRepository.info(
            LogSource.PERSONAL,
            "$engineLabel starting endpoint=${profile.serverHost}:${profile.serverPort} " +
                "amnezia=${if (params.isEmpty()) "off" else "on"} " +
                "source=${if (ownParams.isNotEmpty()) "config" else if (params.isEmpty()) "none" else "settings"} " +
                "params=${params.entries.sortedBy { it.key }.joinToString(" ") { "${it.key}=${it.value}" }.ifBlank { "none" }}",
        )
        val addresses = profile.wgAddresses.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        check(addresses.isNotEmpty()) { "WireGuard config has no interface address" }
        val dns = (profile.wgDns.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("1.1.1.1") } + "1.1.1.1").distinct()
        // Clamp MTU: cellular paths here report ~1358; a 1420/1500 TUN
        // blackholes large packets (rx stalls while tx retries grow).
        val effectiveMtu = profile.wgMtu.coerceIn(576, 1280)
        val effectiveKeepalive = if (profile.wgKeepalive in 1..60) profile.wgKeepalive else 25
        val builder = service.Builder()
            .setSession("YosraVpn")
            .setBlocking(true)
            .setMtu(effectiveMtu)
        addresses.forEach { cidr ->
            val ip = cidr.substringBefore('/')
            val prefix = cidr.substringAfter('/', "32").toIntOrNull() ?: 32
            builder.addAddress(ip, prefix)
        }
        val allowed = profile.wgAllowedIps.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("0.0.0.0/0", "::/0") }
        allowed.forEach { cidr ->
            val ip = cidr.substringBefore('/')
            val prefix = cidr.substringAfter('/', if (ip.contains(':')) "128" else "32").toIntOrNull()
            if (prefix != null) runCatching { builder.addRoute(ip, prefix) }
        }
        if (allowed.none { it.contains(':') }) {
            // Fail-closed IPv6 like the other engines: route it in, drop it.
            builder.allowFamily(OsConstants.AF_INET)
            builder.allowFamily(OsConstants.AF_INET6)
            runCatching {
                builder.addAddress("fd00:796f:7372:61::1", 128)
                builder.addRoute("::", 0)
            }
        }
        dns.forEach { runCatching { builder.addDnsServer(it) } }
        AppRoutingPreferences.applyTo(builder, appContext)
        AppLogRepository.info(
            LogSource.PERSONAL,
            "$engineLabel TUN mtu=$effectiveMtu dns=${dns.joinToString(",")} " +
                "routes=${allowed.joinToString(",")} keepalive=${effectiveKeepalive}s",
        )
        XrayLiveFlow.fact(
            XrayFlowStageId.CONNECT, "MTU/DNS",
            "mtu=$effectiveMtu dns=${dns.joinToString(",")}",
        )
        val tun = checkNotNull(builder.establish()) { "Android could not establish the VPN interface" }
        tunDescriptor = tun
        val configJson = JSONObject()
            .put("privateKey", profile.credential)
            .put("mtu", effectiveMtu)
            .put("peerPublicKey", profile.wgPeerPublicKey)
            .put("presharedKey", profile.wgPresharedKey)
            .put("endpoint", endpointText(profile))
            .put("allowedIps", JSONArray(allowed))
            .put("keepalive", effectiveKeepalive)
            .put("amnezia", JSONObject(params))
            .toString()
        // The Go device owns and closes the fd it is given; hand it a dup
        // so closing the Kotlin descriptor on stop cannot double-close a
        // recycled fd number.
        val dupFd = ParcelFileDescriptor.dup(tun.fileDescriptor).detachFd()
        val result = withContext(Dispatchers.IO) {
            AmneziaWgNative.nativeStart(dupFd, configJson)
        }
        if (result != 0) {
            val detail = runCatching { AmneziaWgNative.nativeLastError() }
                .getOrDefault("").take(160)
            AppLogRepository.error(
                LogSource.PERSONAL,
                "$engineLabel native start failed stage=$result" +
                    if (detail.isNotBlank()) " detail=$detail" else "",
            )
        }
        check(result == 0) { "$engineLabel engine failed to start (stage $result)" }
        // Handshake proof before declaring connected.
        val deadline = System.currentTimeMillis() + HANDSHAKE_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (AmneziaWgNative.nativeHandshakeSec() > 0L) {
                XrayLiveFlow.done(
                    XrayFlowStageId.CONNECT,
                    "$engineLabel connected · ${profile.serverHost}:${profile.serverPort}",
                )
                AppLogRepository.success(
                    LogSource.PERSONAL,
                    "$engineLabel handshake verified endpoint=${profile.serverHost}:${profile.serverPort}",
                )
                return
            }
            delay(250)
        }
        throw IllegalStateException(
            "$engineLabel handshake timeout: ${profile.serverHost}:${profile.serverPort} did not answer",
        )
    }

    private fun endpointText(profile: ProxyProfile): String =
        if (profile.serverHost.contains(':')) {
            "[${profile.serverHost}]:${profile.serverPort}"
        } else {
            "${profile.serverHost}:${profile.serverPort}"
        }

    private fun parseParams(raw: String): Map<String, String> =
        raw.split(';').mapNotNull { pair ->
            val key = pair.substringBefore('=', "").trim().lowercase()
            val value = pair.substringAfter('=', "").trim()
            if (key.isEmpty() || value.isEmpty()) null else key to value
        }.toMap()

    // ---- OpenVPN ----

    private suspend fun connectOpenVpn(
        profile: ProxyProfile,
        timeoutMs: Long = OPENVPN_TIMEOUT_MS,
    ) {
        val proton = profile.id.startsWith("proton:")
        if (proton) {
            ProtonStepStore.note(
                "Proton connecting · ${profile.name} · ${profile.network.uppercase()}",
            )
        }
        XrayLiveFlow.start(
            XrayFlowStageId.CONNECT,
            "OpenVPN · ${profile.serverHost}:${profile.serverPort}/${profile.network}",
            listOf("engine" to "OpenVPN", "proto" to profile.network),
        )
        AppLogRepository.info(
            LogSource.PERSONAL,
            "OpenVPN starting remote=${profile.serverHost}:${profile.serverPort}/${profile.network}",
        )
        ovpnMtu = 1280
        ovpnDns.clear()
        ovpnRoutes.clear()
        ovpnRoutesV6.clear()
        ovpnLocalIp = null
        ovpnLocalIpV6 = ""
        ovpnStopped = false
        ovpnState = OvpnState.CONNECTING
        val thread = OpenVPNThreadv3(this, OpenVpnConfParser.engineConfig(profile))
        ovpnThread = thread
        lastLoggedState = null
        ovpnJavaThread = Thread(thread, "yosra-openvpn").apply { isDaemon = true }
        ovpnJavaThread?.start()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (ovpnState == OvpnState.CONNECTED) {
                if (proton) {
                    ProtonStepStore.note(
                        "Proton handshake verified · ${profile.network.uppercase()}",
                    )
                }
                XrayLiveFlow.done(
                    XrayFlowStageId.CONNECT,
                    "OpenVPN connected · ${profile.serverHost}:${profile.serverPort}",
                )
                AppLogRepository.success(
                    LogSource.PERSONAL,
                    "OpenVPN connected remote=${profile.serverHost}:${profile.serverPort}",
                )
                return
            }
            if (ovpnStopped || ovpnState == OvpnState.DISCONNECTED) {
                throw IllegalStateException(
                    "OpenVPN disconnected before connecting (${profile.serverHost}:${profile.serverPort})",
                )
            }
            delay(250)
        }
        throw IllegalStateException(
            "OpenVPN connect timeout at stage $ovpnState: " +
                "${profile.serverHost}:${profile.serverPort}/${profile.network} did not answer",
        )
    }

    // ---- IOpenVPNService (called by the OpenVPN3 thread) ----

    override fun setMtu(mtu: Int) {
        // Clamp like WireGuard: server-pushed 1500 blackholes on cellular.
        if (mtu in 576..9000) ovpnMtu = mtu.coerceAtMost(1280)
    }

    override fun addDNS(dns: String?) {
        dns?.takeIf { it.isNotBlank() }?.let { ovpnDns += it }
    }

    override fun addRoute(route: CIDRIP?, include: Boolean) {
        if (route != null && include) ovpnRoutes += route.ip to route.len
    }

    override fun addRoute(dest: String?, mask: String?, gateway: String?, device: String?) {
        if (!dest.isNullOrBlank() && !mask.isNullOrBlank()) {
            ovpnRoutes += dest to maskToPrefix(mask)
        }
    }

    override fun addRoutev6(dest: String?, mask: String?) {
        if (!dest.isNullOrBlank()) {
            ovpnRoutesV6 += dest to (mask?.toIntOrNull() ?: 128)
        }
    }

    override fun setDomain(domain: String?) = Unit

    override fun addHttpProxy(host: String?, port: Int): Boolean = false

    override fun protectFd(fd: Int): Boolean = service.protect(fd)

    override fun openTun(): ParcelFileDescriptor {
        val builder = service.Builder()
            .setSession("YosraVpn")
            .setBlocking(true)
            .setMtu(ovpnMtu)
        ovpnLocalIp?.let { builder.addAddress(it.ip, it.len) }
        if (ovpnLocalIpV6.isNotBlank()) {
            runCatching { builder.addAddress(ovpnLocalIpV6.substringBefore('/'), 128) }
        }
        val routes = ovpnRoutes.ifEmpty { listOf("0.0.0.0" to 0) }
        routes.forEach { (ip, prefix) -> runCatching { builder.addRoute(ip, prefix) } }
        ovpnRoutesV6.forEach { (ip, prefix) -> runCatching { builder.addRoute(ip, prefix) } }
        if (ovpnRoutesV6.isEmpty()) {
            builder.allowFamily(OsConstants.AF_INET)
            builder.allowFamily(OsConstants.AF_INET6)
            runCatching {
                builder.addAddress("fd00:796f:7372:61::1", 128)
                builder.addRoute("::", 0)
            }
        }
        val dnsServers = (ovpnDns.ifEmpty { listOf("1.1.1.1") } + "1.1.1.1").distinct()
        dnsServers.forEach { runCatching { builder.addDnsServer(it) } }
        AppRoutingPreferences.applyTo(builder, appContext)
        AppLogRepository.info(
            LogSource.PERSONAL,
            "OpenVPN TUN mtu=$ovpnMtu dns=${dnsServers.joinToString(",")} " +
                "routes=${routes.joinToString(",") { it.first + "/" + it.second }} " +
                "routesV6=${ovpnRoutesV6.size}",
        )
        XrayLiveFlow.fact(
            XrayFlowStageId.CONNECT, "MTU/DNS",
            "mtu=$ovpnMtu dns=${dnsServers.joinToString(",")}",
        )
        if (activeProfile?.id?.startsWith("proton:") == true) {
            ProtonStepStore.note(
                "Proton TUN mtu=$ovpnMtu dns=${dnsServers.joinToString(",")}",
            )
        }
        val tun = checkNotNull(builder.establish()) { "Android could not establish the VPN interface" }
        tunDescriptor = tun
        return tun
    }

    override fun setLocalIP(localIp: CIDRIP?) {
        ovpnLocalIp = localIp
    }

    override fun setLocalIPv6(localIpV6: String?) {
        ovpnLocalIpV6 = localIpV6.orEmpty()
    }

    override fun trigger_sso(url: String?) {
        AppLogRepository.warning(LogSource.PERSONAL, "OpenVPN SSO sign-in is not supported")
    }

    override val ctResolver: ContentResolver get() = appContext.contentResolver

    override val connectivityManager: ConnectivityManager
        get() = appContext.getSystemService(ConnectivityManager::class.java)

    override fun openvpnStopped() {
        ovpnStopped = true
        AppLogRepository.info(LogSource.PERSONAL, "OpenVPN engine stopped")
    }

    override fun updateStateThread(state: OvpnState) {
        run {
            ovpnState = state
            if (state != lastLoggedState) {
                lastLoggedState = state
                AppLogRepository.info(LogSource.PERSONAL, "OpenVPN state=$state")
            }
            if (activeProfile?.id?.startsWith("proton:") == true) {
                ProtonStepStore.note("Proton connecting · stage $state")
            }
        }
    }

    private fun maskToPrefix(mask: String): Int =
        mask.split('.').sumOf { part ->
            Integer.bitCount(part.toIntOrNull() ?: 0)
        }.coerceIn(0, 32)

    private companion object {
        const val HANDSHAKE_TIMEOUT_MS = 30_000L
        const val OPENVPN_TIMEOUT_MS = 30_000L
        const val PROTON_ATTEMPT_TIMEOUT_MS = 6_000L
        const val PROTON_DATA_TIMEOUT_MS = 18_000L
        const val PROTON_NO_DATA_TTL_MS = 30 * 60_000L
    }
}
