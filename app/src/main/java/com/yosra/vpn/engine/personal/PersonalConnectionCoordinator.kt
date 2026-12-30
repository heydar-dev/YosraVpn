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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.engine.pow.PowTransientFailure
import com.yosra.vpn.engine.pow.PowWeakLink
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
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.selects.select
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
    // Answering candidates from the current connection (probe+race
    // order). Mid-session stall switch reuses these: no 126 rescan.
    @Volatile private var lastProtonCandidates:
        List<Pair<com.yosra.vpn.profiles.ProtonServer, String>> = emptyList()
    @Volatile private var activeProtonEntry:
        Pair<com.yosra.vpn.profiles.ProtonServer, String>? = null
    private val protonStallCounts = mutableMapOf<String, Int>()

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
        // Remembered DATA-VERIFIED servers first (28 Dec: reconnect
        // rescanned from scratch and working SG33 was not first).
        // Only if they fail does the full probe/race run.
        val remembered = rememberedDataVerified(allCandidates)
        ProtonStepStore.note(
            "Proton connecting · " +
                "${settings.protonCountry.ifBlank { "auto" }} · " +
                "${settings.protonProtocol.uppercase()}",
        )
        AppLogRepository.info(
            LogSource.PERSONAL,
            "Proton connect country=${settings.protonCountry.ifBlank { "auto" }} " +
                "protocol=${settings.protonProtocol} " +
                "rememberedDataVerified=${remembered.size} " +
                "freeOnly=${settings.protonFreeOnly} ranking=${settings.protonSpeedRanking}",
        )
        if (remembered.isNotEmpty()) {
            AppLogRepository.info(
                LogSource.PERSONAL,
                "Proton remembered-first (data-verified, no rescan): " +
                    remembered.joinToString(",") {
                        "${it.first.name}/${it.second}"
                    },
            )
            ProtonStepStore.note(
                "Proton remembered server first · " +
                    remembered.joinToString(", ") { it.first.name },
            )
        }
        fun remember(serverName: String, hostname: String, proto: String, ip: String = "", country: String = "") {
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
            recordProtonDataVerified(hostname, proto, ip, country, stats().rxBytes)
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
        var lastError: Throwable? = null
        suspend fun attemptAll(
            candidates: List<Pair<com.yosra.vpn.profiles.ProtonServer, String>>,
            rememberedFirst: Boolean,
        ): ProxyProfile? {
        var measured = 0
        var bestProfile: ProxyProfile? = null
        var bestServer: Pair<String, String>? = null
        var bestKbps = -1L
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
                    "country=${server.country} host=${server.ip} port=$port proto=$proto" +
                    if (rememberedFirst) " rememberedFirst=true" else "",
            )
            val started = System.currentTimeMillis()
            try {
                connectOpenVpn(candidate, timeoutMs = PROTON_ATTEMPT_TIMEOUT_MS)
            } catch (error: CancellationException) {
                stop()
                throw error
            } catch (error: Throwable) {
                updateProtonScore(server.hostname, proto, server.ip, -1)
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
            updateProtonScore(server.hostname, proto, server.ip, +2)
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
                updateProtonScore(server.hostname, proto, server.ip, -1)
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
            if (proof == 0L) {
                ProtonStepStore.note(
                    "Proton data proof inconclusive · ${server.name} · accepted",
                )
                AppLogRepository.warning(
                    LogSource.PERSONAL,
                    "Proton data proof inconclusive accepted server=${server.name} " +
                        "host=${server.ip}:$port/$proto " +
                        "rx=${stats().rxBytes} tx=${stats().txBytes}",
                )
            } else {
                ProtonStepStore.note(
                    "Proton data verified · ${server.name} · ${proof}ms",
                )
                AppLogRepository.success(
                    LogSource.PERSONAL,
                    "Proton data verified server=${server.name} " +
                        "host=${server.ip}:$port/$proto proofMs=$proof " +
                        "rx=${stats().rxBytes} tx=${stats().txBytes}",
                )
            }
            activeProtonEntry = entry
            if (settings.protonSpeedRanking == "off") {
                remember(server.name, server.hostname, proto, server.ip, server.country)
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
                    remember(server.name, server.hostname, proto, server.ip, server.country)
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
                remember(server.name, server.hostname, proto, server.ip, server.country)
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
            activeProtonEntry = candidates.firstOrNull {
                it.first.hostname == bestServer.first && it.second == bestServer.second
            } ?: activeProtonEntry
            remember(fallback.name, bestServer.first, bestServer.second)
            ProtonStepStore.note("Proton connected · ${fallback.name}")
            ProtonStepStore.finish(ok = true)
            return fallback
        }
        return null
        }
        if (remembered.isNotEmpty()) {
            attemptAll(remembered, rememberedFirst = true)?.let {
                lastProtonCandidates = remembered
                return it
            }
            AppLogRepository.warning(
                LogSource.PERSONAL,
                "Proton remembered-first failed; now full probe/race",
            )
            ProtonStepStore.note(
                "Proton remembered server failed · scanning others",
            )
        }
        // Ping-like parallel probe (v2rayNG style) + handshake race.
        val scanned = shortlistProtonCandidates(
            allCandidates.filter { it !in remembered },
            settings.protonProtocol,
        )
        lastProtonCandidates = remembered + scanned
        AppLogRepository.info(
            LogSource.PERSONAL,
            "Proton standby candidates pre-warmed=${lastProtonCandidates.size} " +
                "(single-instance OpenVPN/one TUN: no true standby tunnel; " +
                "stall switch races these, no full rescan)",
        )
        ProtonStepStore.note(
            "Proton ${scanned.size} servers to try",
        )
        attemptAll(scanned, rememberedFirst = false)?.let { return it }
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
            val weak = PowWeakLink.detect(
                appContext, PowEngineStore.get(appContext).snapshot(),
            ).weak
            for (batch in servers.chunked(if (weak) 8 else 32)) {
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
                                socket.connect(InetSocketAddress(server.ip, 443), if (weak) 3_000 else 1_800)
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
            val scores = protonScores()
            fun scoreOf(e: Pair<com.yosra.vpn.profiles.ProtonServer, String>): Int {
                val own = scores[e.first.hostname to e.second]?.first ?: 0
                val subnet = e.first.ip.substringBeforeLast('.')
                val sub = scores.values.filter { it.second == subnet }
                    .sumOf { it.first }.coerceIn(-3, 3)
                return own * 2 + sub
            }
            val answering = known.filter { rtt.containsKey(it.first.hostname) }
                .sortedWith(
                    compareBy<Pair<com.yosra.vpn.profiles.ProtonServer, String>> {
                        if ((it.first.hostname to it.second) in bad) 1 else 0
                    }.thenByDescending { scoreOf(it) }
                    .thenBy {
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
            val base = if (clean.isNotEmpty()) clean + ordered.filter { it !in clean }
            else ordered
            return raceProtonHandshake(base)
        } finally {
            cancelHook?.dispose()
        }
    }

    // ---- Persistent ordering memory ----
    /** hostname|proto -> (score, /24 subnet). Older than 7d ignored. */
    private fun protonScores(): Map<Pair<String, String>, Pair<Int, String>> {
        val cutoff = System.currentTimeMillis() - 7 * 24 * 3600_000L
        return store.snapshot().protonServerScores.split(';').mapNotNull { e ->
            val p = e.split('|')
            if (p.size < 5) return@mapNotNull null
            val at = p[4].toLongOrNull() ?: return@mapNotNull null
            if (at < cutoff) return@mapNotNull null
            (p[0] to p[1].lowercase()) to
                ((p[3].toIntOrNull() ?: 0).coerceIn(-3, 3) to
                    p[2].substringBeforeLast('.'))
        }.toMap()
    }

    private fun updateProtonScore(hostname: String, proto: String, ip: String, delta: Int) {
        if (hostname.isBlank()) return
        runCatching {
            val cur = store.snapshot()
            val cutoff = System.currentTimeMillis() - 7 * 24 * 3600_000L
            val entries = cur.protonServerScores.split(';').mapNotNull { e ->
                val p = e.split('|')
                if (p.size < 5 || (p[4].toLongOrNull() ?: 0L) < cutoff) null
                else p
            }.toMutableList()
            val idx = entries.indexOfFirst {
                it[0] == hostname && it[1].equals(proto, true)
            }
            val old = if (idx >= 0) entries[idx][3].toIntOrNull() ?: 0 else 0
            val entry = listOf(
                hostname, proto.lowercase(), ip,
                (old + delta).coerceIn(-3, 3).toString(),
                System.currentTimeMillis().toString(),
            )
            if (idx >= 0) entries[idx] = entry else entries += entry
            store.save(cur.copy(
                protonServerScores = entries.takeLast(80)
                    .joinToString(";") { it.joinToString("|") },
            ))
        }
    }

    /**
     * Simultaneous handshake race: batches of 6 servers get a real
     * OpenVPN tls-crypt hard-reset control packet in parallel (no TUN,
     * no credentials, no session kept). A server whose control channel
     * answers with a valid hard-reset is handshake-responsive; dead /
     * filtered servers (TCP ping answers, OpenVPN handshake dropped —
     * the 4x12s NL timeouts of 27 Dec) simply never reply and cost one
     * parallel 5s batch instead of 12s each in sequence. First batch
     * with responders wins and real connection starts at once with the
     * fastest responder; non-responders stay as ordered fallback, so
     * if the probe itself ever misbehaves the old path still connects.
     * The library is single-instance (one TUN/state), so parallel real
     * tunnels are unsafe; this races the handshake, one TUN follows.
     */
    private suspend fun raceProtonHandshake(
        base: List<Pair<com.yosra.vpn.profiles.ProtonServer, String>>,
    ): List<Pair<com.yosra.vpn.profiles.ProtonServer, String>> {
        if (base.size <= 1) return base
        val key = runCatching { ProtonOpenVpnCatalog.tlsCryptKeyBytes() }
            .getOrDefault(ByteArray(0))
        if (key.size != 256) return base
        val head = base.take(24)
        val rest = base.drop(24)
        val tried = mutableListOf<Pair<com.yosra.vpn.profiles.ProtonServer, String>>()
        for (batch in head.chunked(6)) {
            currentCoroutineContext().ensureActive()
            val started = System.currentTimeMillis()
            // Exit on the FIRST responder (27 Dec log: batch waited the
            // full 5.3s for all 6 although SG-FREE#33 answered early).
            // Losers are cancelled and their sockets closed via the
            // cancellation hook, so no probe lingers or blocks return.
            var winner: Triple<Pair<com.yosra.vpn.profiles.ProtonServer, String>, Boolean, Long>? = null
            var completed = 0
            supervisorScope {
                val jobs = batch.map { entry ->
                    async(Dispatchers.IO) {
                        val t0 = System.currentTimeMillis()
                        val job = currentCoroutineContext()[Job]
                        val ok = runCatching {
                            probeOpenVpnHandshake(entry.first.ip, entry.second, key) { close ->
                                job?.invokeOnCompletion { cause -> if (cause is CancellationException) close() }
                            }
                        }.getOrDefault(false)
                        Triple(entry, ok, System.currentTimeMillis() - t0)
                    }
                }
                val pending = jobs.toMutableList()
                while (pending.isNotEmpty() && winner == null) {
                    val done = select {
                        pending.forEach { job -> job.onAwait { it to job } }
                    }
                    pending.remove(done.second)
                    completed++
                    val (entry, ok, ms) = done.first
                    ProtonStepStore.scan(
                        entry.first.name, accepted = ok,
                        detail = "${entry.first.ip} " +
                            if (ok) "handshake ${ms}ms" else "handshake no answer",
                    )
                    if (!ok) updateProtonScore(
                        entry.first.hostname, entry.second, entry.first.ip, -1,
                    ) else winner = done.first
                }
                jobs.forEach { it.cancel() }
            }
            AppLogRepository.info(
                LogSource.PERSONAL,
                "Proton handshake race batch=${batch.size} " +
                    "responders=${if (winner != null) 1 else 0} " +
                    "completed=$completed earlyExit=${winner != null} " +
                    "elapsedMs=${System.currentTimeMillis() - started} " +
                    "servers=${batch.joinToString(",") { it.first.name }}",
            )
            tried += batch
            val w = winner
            if (w != null) {
                val winnerOrder = listOf(w.first)
                val others = (tried + head.drop(tried.size) + rest)
                    .filter { it !in winnerOrder }
                ProtonStepStore.note(
                    "Proton handshake race · first answering " +
                        "${w.first.first.name} · ${w.third}ms",
                )
                return winnerOrder + others
            }
        }
        AppLogRepository.warning(
            LogSource.PERSONAL,
            "Proton handshake race: no responder in ${head.size}; " +
                "falling back to ordered real attempts",
        )
        return base
    }

    /** One tls-crypt P_CONTROL_HARD_RESET_CLIENT_V2, expects a valid
     *  P_CONTROL_HARD_RESET_SERVER_V2 back. Client encrypts with key
     *  direction inverse (key[1]), server replies with key[0]. */
    private fun probeOpenVpnHandshake(
        ip: String, proto: String, key: ByteArray,
        registerClose: (() -> Unit) -> Unit = {},
    ): Boolean {
        val sessionId = ByteArray(8).also { SecureRandom().nextBytes(it) }
        val packetId = ByteArray(8)
        val now = (System.currentTimeMillis() / 1000L).toInt()
        packetId[3] = 1 // packet id 1, big-endian
        packetId[4] = (now ushr 24).toByte()
        packetId[5] = (now ushr 16).toByte()
        packetId[6] = (now ushr 8).toByte()
        packetId[7] = now.toByte()
        val header = byteArrayOf((7 shl 3).toByte()) + sessionId + packetId
        val plain = byteArrayOf(0, 0, 0, 0, 0) // ack count 0 + msg packet id 0
        val packet = tlsCryptWrap(header, plain, key, client = true)
        val reply: ByteArray = if (proto == "udp") {
            DatagramSocket().use { socket ->
                registerClose { runCatching { socket.close() } }
                registerClose { runCatching { socket.close() } }
                runCatching { service.protect(socket) }
                socket.soTimeout = 5_000
                val addr = InetAddress.getByName(ip)
                socket.send(DatagramPacket(packet, packet.size, addr, 1194))
                val buf = ByteArray(2048)
                val resp = DatagramPacket(buf, buf.size)
                socket.receive(resp)
                buf.copyOf(resp.length)
            }
        } else {
            Socket().use { socket ->
                registerClose { runCatching { socket.close() } }
                runCatching { service.protect(socket) }
                socket.connect(InetSocketAddress(ip, 443), 3_000)
                socket.soTimeout = 5_000
                val out = socket.getOutputStream()
                out.write(byteArrayOf(
                    (packet.size ushr 8).toByte(), packet.size.toByte(),
                ))
                out.write(packet)
                out.flush()
                val input = socket.getInputStream()
                val lenBuf = ByteArray(2)
                var read = 0
                while (read < 2) {
                    val n = input.read(lenBuf, read, 2 - read)
                    if (n <= 0) return false
                    read += n
                }
                val len = ((lenBuf[0].toInt() and 0xff) shl 8) or
                    (lenBuf[1].toInt() and 0xff)
                if (len !in 1..4096) return false
                val buf = ByteArray(len)
                read = 0
                while (read < len) {
                    val n = input.read(buf, read, len - read)
                    if (n <= 0) return false
                    read += n
                }
                buf
            }
        }
        if (reply.size < 1 + 8 + 8 + 32) return false
        val opcode = (reply[0].toInt() and 0xff) ushr 3
        if (opcode != 8) return false // HARD_RESET_SERVER_V2
        return tlsCryptVerify(reply, key, client = false)
    }

    private fun tlsCryptKeys(key: ByteArray, client: Boolean): Pair<ByteArray, ByteArray> {
        // struct key2 { key[2] }; each key = cipher[64] + hmac[64],
        // first 32 bytes of each used. Client encrypt = key[1].
        val idx = if (client) 1 else 0
        val base = idx * 128
        return key.copyOfRange(base, base + 32) to
            key.copyOfRange(base + 64, base + 96)
    }

    private fun tlsCryptWrap(
        header: ByteArray, plain: ByteArray, key: ByteArray, client: Boolean,
    ): ByteArray {
        val (ke, ka) = tlsCryptKeys(key, client)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ka, "HmacSHA256"))
        mac.update(header)
        val tag = mac.doFinal(plain)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE, SecretKeySpec(ke, "AES"),
            IvParameterSpec(tag.copyOfRange(0, 16)),
        )
        return header + tag + cipher.doFinal(plain)
    }

    private fun tlsCryptVerify(packet: ByteArray, key: ByteArray, client: Boolean): Boolean {
        val header = packet.copyOfRange(0, 17)
        val tag = packet.copyOfRange(17, 49)
        val cipherText = packet.copyOfRange(49, packet.size)
        val (ke, ka) = tlsCryptKeys(key, client)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, SecretKeySpec(ke, "AES"),
            IvParameterSpec(tag.copyOfRange(0, 16)),
        )
        val plain = cipher.doFinal(cipherText)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ka, "HmacSHA256"))
        mac.update(header)
        val expected = mac.doFinal(plain)
        return expected.contentEquals(tag)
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
     * Lightweight mid-session data-path probe through the TUN:
     * IP-literal TLS (no DNS), small download, ~3.5s cap. True =
     * data really passes now. Own app is inside the Proton TUN and
     * the OpenVPN socket is protect()ed, so this tests the tunnel.
     */
    suspend fun probeProtonDataPath(): Boolean {
        if (tunDescriptor == null) return false
        val rxStart = stats().rxBytes
        val ok = withContext(Dispatchers.IO) {
            var socket: SSLSocket? = null
            try {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                socket = factory.createSocket() as SSLSocket
                socket.connect(InetSocketAddress("104.16.123.96", 443), 2_000)
                socket.soTimeout = 2_000
                socket.sslParameters = SSLParameters().apply {
                    serverNames = listOf(SNIHostName("speed.cloudflare.com"))
                }
                socket.startHandshake()
                socket.outputStream.write(
                    ("GET /__down?bytes=4096 HTTP/1.1\r\n" +
                        "Host: speed.cloudflare.com\r\n" +
                        "Connection: close\r\n\r\n").toByteArray(),
                )
                socket.outputStream.flush()
                val buffer = ByteArray(4096)
                socket.inputStream.read(buffer) > 0
            } catch (e: Throwable) {
                AppLogRepository.warning(
                    LogSource.PERSONAL,
                    "Proton mid-session probe failed " +
                        "${e.javaClass.simpleName}: " +
                        e.message.orEmpty().take(70),
                )
                false
            } finally {
                runCatching { socket?.close() }
            }
        }
        val rxDelta = stats().rxBytes - rxStart
        AppLogRepository.info(
            LogSource.PERSONAL,
            "Proton mid-session probe ok=$ok rxDelta=$rxDelta",
        )
        if (ok || rxDelta >= 4_096L) {
            activeProtonEntry?.let { (server, proto) ->
                recordProtonDataVerified(
                    server.hostname, proto, server.ip, server.country,
                    rxDelta,
                )
            }
            return true
        }
        return false
    }

    /** Record a server that actually passed data (proof/healthy
     *  traffic), ranked later by recency + amount of data carried. */
    private fun recordProtonDataVerified(
        hostname: String, proto: String, ip: String, country: String,
        rxAmount: Long,
    ) {
        if (hostname.isBlank()) return
        runCatching {
            val cur = store.snapshot()
            val cutoff = System.currentTimeMillis() - 30L * 24 * 3600_000L
            val entries = cur.protonDataVerifiedServers.split(';')
                .mapNotNull { e ->
                    val parts = e.split('|')
                    if (parts.size < 6 ||
                        (parts[4].toLongOrNull() ?: 0L) < cutoff
                    ) null else parts.toMutableList()
                }.toMutableList()
            val idx = entries.indexOfFirst {
                it[0] == hostname && it[1].equals(proto, true)
            }
            val oldRx = if (idx >= 0) entries[idx][5].toLongOrNull() ?: 0L else 0L
            val entry = mutableListOf(
                hostname, proto.lowercase(), ip, country,
                System.currentTimeMillis().toString(),
                (oldRx + rxAmount.coerceAtLeast(0L)).toString(),
            )
            if (idx >= 0) entries[idx] = entry else entries += entry
            store.save(cur.copy(
                protonDataVerifiedServers = entries.takeLast(24)
                    .joinToString(";") { it.joinToString("|") },
            ))
        }
    }

    /**
     * Remembered data-verified servers matching the selected country
     * (allCandidates already country-filtered; Auto = global), best
     * first: verified within 24h ranked by data amount, then older
     * by recency. Seeds from the previously selected server (it was
     * picked only after data proof in older builds) so SG33-style
     * winners are first immediately after upgrade.
     */
    private fun rememberedDataVerified(
        all: List<Pair<com.yosra.vpn.profiles.ProtonServer, String>>,
    ): List<Pair<com.yosra.vpn.profiles.ProtonServer, String>> {
        val settings = store.snapshot()
        val bad = protonNoDataSet()
        val cutoff = System.currentTimeMillis() - 30L * 24 * 3600_000L
        data class Rec(val host: String, val proto: String,
            val at: Long, val rx: Long)
        var recs = settings.protonDataVerifiedServers.split(';')
            .mapNotNull { e ->
                val parts = e.split('|')
                if (parts.size < 6) return@mapNotNull null
                val at = parts[4].toLongOrNull() ?: return@mapNotNull null
                if (at < cutoff) null
                else Rec(parts[0], parts[1].lowercase(), at,
                    parts[5].toLongOrNull() ?: 0L)
            }
        if (recs.isEmpty() && settings.protonServerHostname.isNotBlank()) {
            recs = listOf(Rec(
                settings.protonServerHostname,
                settings.protonServerProtocol.lowercase().ifBlank { "tcp" },
                System.currentTimeMillis(), 0L,
            ))
        }
        val dayAgo = System.currentTimeMillis() - 24 * 3600_000L
        val ranked = recs.sortedWith(
            compareByDescending<Rec> { it.at >= dayAgo }
                .thenByDescending { if (it.at >= dayAgo) it.rx else it.at }
                .thenByDescending { it.at },
        )
        val out = mutableListOf<Pair<com.yosra.vpn.profiles.ProtonServer, String>>()
        for (rec in ranked) {
            if ((rec.host to rec.proto) in bad) continue
            val match = all.firstOrNull {
                it.first.hostname == rec.host && it.second == rec.proto
            } ?: continue
            if (match !in out) out += match
            if (out.size >= 3) break
        }
        return out
    }

    /**
     * Mid-session stall switch WITHOUT a full rescan: reuse the
     * answering candidates from this connection (already country-
     * filtered), handshake-race the head, try at most 3 bounded
     * attempts. The stalled server is blacklisted only after a
     * successful switch (or repeated stalls). If every switch
     * attempt fails, reconnect the old server (rollback) so the
     * user is never left disconnected by the switch itself.
     * Returns (profile, switched) or null if even rollback failed.
     */
    suspend fun switchProtonAfterStall(): Pair<ProxyProfile, Boolean>? {
        val oldProfile = activeProfile ?: return null
        val oldEntry = activeProtonEntry
        val settings = store.snapshot()
        val stalls = (oldEntry?.first?.hostname ?: oldProfile.id).let { host ->
            val n = (protonStallCounts[host] ?: 0) + 1
            protonStallCounts[host] = n
            n
        }
        val pool = lastProtonCandidates.filter {
            it.first.hostname != oldEntry?.first?.hostname ||
                it.second != oldEntry.second
        }.take(12)
        AppLogRepository.warning(
            LogSource.PERSONAL,
            "Proton stall switch start old=${oldEntry?.first?.name ?: oldProfile.name} " +
                "stalls=$stalls knownCandidates=${pool.size} rescan=false",
        )
        ProtonStepStore.note("Proton data stalled · switching server (no rescan)")
        if (pool.isNotEmpty()) {
            val ordered = raceProtonHandshake(pool)
            val deadline = System.currentTimeMillis() + 35_000L
            for (entry in ordered.take(3)) {
                currentCoroutineContext().ensureActive()
                if (System.currentTimeMillis() > deadline) break
                val (server, proto) = entry
                val candidate = ProtonOpenVpnCatalog.profile(
                    server, proto,
                    settings.protonUsername, settings.protonPassword,
                )
                val port = if (proto == "tcp") 443 else 1194
                AppLogRepository.info(
                    LogSource.PERSONAL,
                    "Proton stall switch attempt server=${server.name} " +
                        "host=${server.ip}:$port/$proto",
                )
                try {
                    stop()
                    activeProfile = candidate
                    connectOpenVpn(candidate, timeoutMs = 8_000L)
                    if (verifyProtonData() == null) {
                        updateProtonScore(server.hostname, proto, server.ip, -1)
                        markProtonNoData(server.hostname, proto)
                        AppLogRepository.warning(
                            LogSource.PERSONAL,
                            "Proton stall switch no-data server=${server.name}; next",
                        )
                        continue
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    updateProtonScore(server.hostname, proto, server.ip, -1)
                    AppLogRepository.warning(
                        LogSource.PERSONAL,
                        "Proton stall switch attempt failed server=${server.name} " +
                            "reason=${error.message.orEmpty().take(80)}",
                    )
                    continue
                }
                // Success: only now blacklist the stalled server.
                activeProtonEntry = entry
                lastProtonCandidates = ordered
                updateProtonScore(server.hostname, proto, server.ip, +2)
                if (oldEntry != null) {
                    markProtonNoData(oldEntry.first.hostname, oldEntry.second)
                    updateProtonScore(
                        oldEntry.first.hostname, oldEntry.second,
                        oldEntry.first.ip, -1,
                    )
                }
                recordProtonDataVerified(
                    server.hostname, proto, server.ip, server.country,
                    stats().rxBytes,
                )
                val current = store.snapshot()
                store.save(current.copy(
                    protonServerHostname = server.hostname,
                    protonServerProtocol = proto,
                ))
                ProtonStepStore.note("Proton switched · ${candidate.name}")
                AppLogRepository.success(
                    LogSource.PERSONAL,
                    "Proton stall switch ok server=${server.name} " +
                        "host=${server.ip}:$port/$proto oldBlacklisted=true",
                )
                return candidate to true
            }
        }
        // Rollback: keep the old server rather than disconnecting.
        AppLogRepository.warning(
            LogSource.PERSONAL,
            "Proton stall switch failed; rolling back to old server " +
                "${oldEntry?.first?.name ?: oldProfile.name}",
        )
        ProtonStepStore.note("Proton switch failed · keeping previous server")
        return try {
            stop()
            activeProfile = oldProfile
            connectOpenVpn(oldProfile, timeoutMs = PROTON_ATTEMPT_TIMEOUT_MS)
            if (verifyProtonData() == null && stalls >= 2 && oldEntry != null) {
                // Repeated stall: blacklist for next connection, but
                // stay on it now instead of leaving user offline.
                markProtonNoData(oldEntry.first.hostname, oldEntry.second)
            }
            AppLogRepository.success(
                LogSource.PERSONAL,
                "Proton stall rollback ok server=${oldProfile.name}",
            )
            oldProfile to false
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            AppLogRepository.error(
                LogSource.PERSONAL,
                "Proton stall rollback failed: " +
                    error.message.orEmpty().take(80),
            )
            null
        }
    }

    /**
     * Real-data proof after handshake. Returns proof ms, 0 =
     * inconclusive (probe mechanism failed; accept the handshake
     * server, never blacklist), null = probes ran through TUN and
     * carried no data. Run168 bound sockets to own VPN network while
     * app was disallowed from TUN: every probe EPERM, good servers
     * rejected. Now Proton TUN includes own app (OpenVPN socket is
     * protect()ed) and probes are normal unbound sockets routed by
     * TUN. Cap ~5s, IP-literal rounds only, no DNS, one summary log line. rxDelta >=32KB
     * accepts even if the proof download times out incomplete;
     * only small rxDelta rejects. Handshake budget 12s, CONNECTED
     * checked before deadline so a late connect is never killed.
     */
    private suspend fun verifyProtonData(): Long? {
        val started = System.currentTimeMillis()
        val deadline = started + PROTON_DATA_TIMEOUT_MS
        while (tunDescriptor == null && System.currentTimeMillis() < deadline) {
            currentCoroutineContext().ensureActive()
            delay(100)
        }
        if (tunDescriptor == null) {
            AppLogRepository.warning(
                LogSource.PERSONAL,
                "Proton data proof inconclusive: TUN not ready",
            )
            return 0L
        }
        delay(400)
        val rxStart = stats().rxBytes
        var lastFailure = ""
        var mechanismFailure = false
        // IP-literal ONLY, both rounds (27 Dec run172: PL-FREE#2 and
        // SG-FREE#18 still died on UnknownHost speed.cloudflare.com
        // after 12.6s — round 1 IP target timed out, round 2 fell
        // back to DNS). No hostname is ever resolved here; SNI/Host
        // still name speed.cloudflare.com. Whole proof capped ~5s,
        // so a no-data server is rejected fast, next tried.
        val targets = listOf("104.16.123.96", "104.16.124.96")
        for ((index, ip) in targets.withIndex()) {
            currentCoroutineContext().ensureActive()
            val remaining = deadline - System.currentTimeMillis()
            if (remaining < 600L) break
            val roundDeadline = if (index == 0) {
                minOf(deadline, System.currentTimeMillis() + 2_600L)
            } else deadline
            val result = withContext(Dispatchers.IO) {
                var failure = ""
                var bytes = 0L
                var ok = false
                var socket: SSLSocket? = null
                try {
                    fun left(): Int =
                        (roundDeadline - System.currentTimeMillis())
                            .coerceIn(200L, 5_000L).toInt()
                    val factory = SSLSocketFactory.getDefault()
                        as SSLSocketFactory
                    socket = factory.createSocket() as SSLSocket
                    socket.connect(InetSocketAddress(ip, 443), left())
                    socket.soTimeout = left()
                    socket.sslParameters = SSLParameters().apply {
                        serverNames = listOf(SNIHostName("speed.cloudflare.com"))
                    }
                    socket.startHandshake()
                    socket.soTimeout = left()
                    val req = "GET /__down?bytes=32768 HTTP/1.1\r\n" +
                        "Host: speed.cloudflare.com\r\n" +
                        "Connection: close\r\n\r\n"
                    socket.outputStream.write(req.toByteArray())
                    socket.outputStream.flush()
                    val buffer = ByteArray(16 * 1024)
                    while (bytes < 32_768L &&
                        System.currentTimeMillis() < roundDeadline
                    ) {
                        socket.soTimeout = left()
                        val read = socket.inputStream.read(buffer)
                        if (read <= 0) break
                        bytes += read
                    }
                    ok = bytes > 0L
                } catch (e: Throwable) {
                    if (bytes > 0L) ok = true
                    failure = "ip=$ip ${e.javaClass.simpleName}: " +
                        e.message.orEmpty().take(70)
                } finally {
                    runCatching { socket?.close() }
                }
                Triple(ok, bytes, failure)
            }
            val (ok, bytes, failure) = result
            if (failure.isNotBlank()) lastFailure = failure
            if (failure.contains("EPERM") ||
                failure.contains("Binding socket") ||
                failure.contains("Operation not permitted")
            ) {
                mechanismFailure = true
                break
            }
            // rx growth through the tunnel IS the proof; download
            // need not complete. Accept rx>=16KB (CA#28/#27 lesson).
            repeat(4) {
                if (stats().rxBytes - rxStart >= 16_384L ||
                    bytes >= 16_384L
                ) {
                    return System.currentTimeMillis() - started
                }
                delay(120)
            }
            if (ok && stats().rxBytes - rxStart >= 16_384L) {
                return System.currentTimeMillis() - started
            }
        }
        val rxDelta = stats().rxBytes - rxStart
        if (rxDelta >= 16_384L) {
            return System.currentTimeMillis() - started
        }
        if (mechanismFailure) {
            AppLogRepository.warning(
                LogSource.PERSONAL,
                "Proton data proof inconclusive mechanismFailure=$lastFailure " +
                    "rxDelta=$rxDelta elapsedMs=${System.currentTimeMillis() - started}",
            )
            return 0L
        }
        AppLogRepository.warning(
            LogSource.PERSONAL,
            "Proton data proof failed rxDelta=$rxDelta " +
                "elapsedMs=${System.currentTimeMillis() - started} " +
                "failure=$lastFailure",
        )
        return null
    }

    /** Download speed sample through TUN: IP-literal TLS (no DNS,
     *  no FileNotFound/403 from hostname route), time-boxed: at most
     *  4s or 2MB, whichever first — never wait for a full 8MB on a
     *  slow server. kbps from bytes actually received. */
    private suspend fun measureProtonSpeedKbps(): Long? = withContext(Dispatchers.IO) {
        var socket: SSLSocket? = null
        try {
            val rxBefore = stats().rxBytes
            val started = System.currentTimeMillis()
            val deadline = started + 4_000L
            var bytes = 0L
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            socket = factory.createSocket() as SSLSocket
            socket.connect(InetSocketAddress("104.16.123.96", 443), 2_500)
            socket.soTimeout = 2_500
            socket.sslParameters = SSLParameters().apply {
                serverNames = listOf(SNIHostName("speed.cloudflare.com"))
            }
            socket.startHandshake()
            socket.outputStream.write(
                ("GET /__down?bytes=2000000 HTTP/1.1\r\n" +
                    "Host: speed.cloudflare.com\r\n" +
                    "Connection: close\r\n\r\n").toByteArray(),
            )
            socket.outputStream.flush()
            val buffer = ByteArray(64 * 1024)
            var headerDone = false
            var pending = ByteArray(0)
            while (bytes < 2_000_000L &&
                System.currentTimeMillis() < deadline
            ) {
                socket.soTimeout =
                    (deadline - System.currentTimeMillis())
                        .coerceIn(200L, 2_500L).toInt()
                val read = try {
                    socket.inputStream.read(buffer)
                } catch (e: Throwable) {
                    if (bytes > 0L) break else throw e
                }
                if (read <= 0) break
                if (!headerDone) {
                    pending += buffer.copyOf(read)
                    val text = String(pending, Charsets.ISO_8859_1)
                    val idx = text.indexOf("\r\n\r\n")
                    if (idx < 0) continue
                    headerDone = true
                    bytes += (pending.size - (idx + 4)).coerceAtLeast(0)
                    pending = ByteArray(0)
                } else {
                    bytes += read
                }
            }
            val elapsed = (System.currentTimeMillis() - started)
                .coerceAtLeast(1L)
            val rxDelta = stats().rxBytes - rxBefore
            val kbps = if (bytes <= 0L || rxDelta <= 0L) null
                else bytes * 8L / elapsed
            AppLogRepository.info(
                LogSource.PERSONAL,
                "Proton speed sample bytes=$bytes elapsedMs=$elapsed " +
                    "kbps=${kbps ?: -1} rxDelta=$rxDelta cap=4s/2MB",
            )
            kbps
        } catch (e: Throwable) {
            AppLogRepository.warning(
                LogSource.PERSONAL,
                "Proton speed probe inconclusive failure=" +
                    "${e.javaClass.simpleName}: ${e.message.orEmpty().take(80)}",
            )
            null
        } finally {
            runCatching { socket?.close() }
        }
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
        while (true) {
            // CONNECTED is checked before the deadline on every pass:
            // SG-FREE#28 reached CONNECTED at ~5.8s of a 6s budget and
            // the old deadline-first loop killed it anyway.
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
            if (System.currentTimeMillis() >= deadline) break
            delay(100)
        }
        // Final check: a CONNECTED landing exactly on the deadline
        // is a success, never a timeout.
        if (ovpnState == OvpnState.CONNECTED) {
            AppLogRepository.success(
                LogSource.PERSONAL,
                "OpenVPN connected remote=${profile.serverHost}:${profile.serverPort}",
            )
            return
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
        AppRoutingPreferences.applyTo(
            builder, appContext,
            includeOwnApp = activeProfile?.id?.startsWith("proton:") == true,
        )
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
        const val PROTON_ATTEMPT_TIMEOUT_MS = 12_000L
        const val PROTON_DATA_TIMEOUT_MS = 5_000L
        const val PROTON_NO_DATA_TTL_MS = 30 * 60_000L
    }
}
