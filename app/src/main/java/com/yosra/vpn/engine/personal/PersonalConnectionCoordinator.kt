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
        val allCandidates = ProtonOpenVpnCatalog.candidates(
            appContext,
            country = settings.protonCountry,
            freeOnly = settings.protonFreeOnly,
            protocol = settings.protonProtocol,
            preferredHostname = settings.protonServerHostname,
            preferredProtocol = settings.protonServerProtocol,
        )
        check(allCandidates.isNotEmpty()) { "No Proton servers for the chosen country" }
        ProtonStepStore.reset()
        // Ping-like parallel probe first (v2rayNG style): resolve every
        // hostname via direct-IP DoH, TCP-connect-probe all candidates
        // in parallel, handshake only answering servers fastest-first.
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
                    protonCandidates = "",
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
            if (settings.protonSpeedRanking == "off") {
                remember(server.name, server.hostname, proto)
                ProtonStepStore.note("Proton connected · ${candidate.name}")
                ProtonStepStore.finish(ok = true)
                return candidate
            }
            measured++
            val kbps = measureProtonSpeedKbps()
            if (kbps == null) {
                ProtonStepStore.note("Proton speed not measured")
                remember(server.name, server.hostname, proto)
                ProtonStepStore.note("Proton connected · ${candidate.name}")
                ProtonStepStore.finish(ok = true)
                return candidate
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
     * Ping-like parallel probe for ALL candidates (run 153 only probed
     * literal IPs, so hostname servers each burned a 6s sequential
     * handshake: US took 36x6s). Hostnames resolve via direct-IP DoH
     * (1.1.1.1, then 8.8.8.8) bypassing poisoned system DNS, cached 7d;
     * the resolved IP also becomes the OpenVPN remote. TCP 443 connect
     * probe in parallel batches (24 x 1.8s), RTT-sorted; only answering
     * servers get a real handshake. UDP cannot be pinged reliably
     * (tls-crypt drops unauthenticated resets) and parallel OpenVPN
     * tunnels are unsafe on one TUN/engine state, so UDP handshakes run
     * only on TCP-answering servers, fastest first, capped. Remembered
     * last-healthy pair always stays first. Disconnect closes probe
     * sockets immediately via job cancellation.
     */
    private suspend fun shortlistProtonCandidates(
        all: List<Pair<com.yosra.vpn.profiles.ProtonServer, String>>,
        protocol: String,
    ): List<Pair<com.yosra.vpn.profiles.ProtonServer, String>> {
        val started = System.currentTimeMillis()
        val servers = all.map { it.first }.distinctBy { it.hostname }
        val literal = Regex("[0-9]+(\\.[0-9]+){3}")
        val prefs = appContext.getSharedPreferences("proton_dns_cache", 0)
        val resolved = mutableMapOf<String, String>()
        val needResolve = mutableListOf<com.yosra.vpn.profiles.ProtonServer>()
        for (server in servers) {
            if (server.ip.matches(literal)) {
                resolved[server.hostname] = server.ip
            } else {
                val cached = prefs.getString(server.hostname, null)
                val parts = cached?.split('|')
                val fresh = parts != null && parts.size == 2 &&
                    parts[0].matches(literal) &&
                    System.currentTimeMillis() - (parts[1].toLongOrNull() ?: 0L) < 7L * 24 * 3600 * 1000
                if (fresh) resolved[server.hostname] = parts!![0] else needResolve += server
            }
        }
        val openSockets = java.util.Collections.synchronizedSet(mutableSetOf<Socket>())
        val openConns = java.util.Collections.synchronizedSet(mutableSetOf<HttpsURLConnection>())
        val cancelHook = currentCoroutineContext()[Job]?.invokeOnCancellation {
            synchronized(openSockets) { openSockets.forEach { runCatching { it.close() } } }
            synchronized(openConns) { openConns.forEach { runCatching { it.disconnect() } } }
        }
        try {
            // Parallel DoH resolution.
            for (batch in needResolve.chunked(16)) {
                currentCoroutineContext().ensureActive()
                val results = coroutineScope {
                    batch.map { server ->
                        async(Dispatchers.IO) {
                            server.hostname to resolveViaDoh(server.hostname, openConns)
                        }
                    }.awaitAll()
                }
                val editor = prefs.edit()
                for ((host, ip) in results) {
                    if (ip != null) {
                        resolved[host] = ip
                        editor.putString(host, "$ip|${System.currentTimeMillis()}")
                    }
                }
                editor.apply()
                ProtonStepStore.note(
                    "Proton resolving ${resolved.size}/${servers.size} servers",
                )
            }
            // Parallel TCP-connect probe, RTT measured.
            val rtt = mutableMapOf<String, Long>()
            val probeTargets = servers.filter { resolved.containsKey(it.hostname) }
            var probedCount = 0
            for (batch in probeTargets.chunked(24)) {
                currentCoroutineContext().ensureActive()
                val results = coroutineScope {
                    batch.map { server ->
                        async(Dispatchers.IO) {
                            val ip = resolved.getValue(server.hostname)
                            val t0 = System.currentTimeMillis()
                            val ok = runCatching {
                                val socket = Socket()
                                openSockets += socket
                                try {
                                    runCatching { service.protect(socket) }
                                    socket.connect(InetSocketAddress(ip, 443), 1_800)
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
                for ((server, ok, ms) in results) {
                    probedCount++
                    if (ok) rtt[server.hostname] = ms
                    ProtonStepStore.scan(
                        server.name, accepted = ok,
                        detail = "${resolved[server.hostname]}:443 " +
                            if (ok) "ping ${ms}ms" else "no answer",
                    )
                }
                ProtonStepStore.note(
                    "Proton probe $probedCount/${probeTargets.size} · " +
                        "${rtt.size} answering",
                )
            }
            val unresolved = servers.size - resolved.size
            AppLogRepository.info(
                LogSource.PERSONAL,
                "Proton probe total=${servers.size} resolved=${resolved.size} " +
                    "unresolved=$unresolved reachable=${rtt.size} " +
                    "elapsedMs=${System.currentTimeMillis() - started}",
            )
            fun withIp(
                entry: Pair<com.yosra.vpn.profiles.ProtonServer, String>,
            ): Pair<com.yosra.vpn.profiles.ProtonServer, String> {
                val ip = resolved[entry.first.hostname] ?: return entry
                return entry.first.copy(ip = ip) to entry.second
            }
            val remembered = withIp(all.first())
            val answering = all.filter { rtt.containsKey(it.first.hostname) }
                .sortedWith(
                    compareBy<Pair<com.yosra.vpn.profiles.ProtonServer, String>> {
                        if (it.second == "tcp") 0 else 1
                    }.thenBy { rtt[it.first.hostname] ?: Long.MAX_VALUE },
                )
                .map { withIp(it) }
            val tcpCap = 12
            val udpCap = 8
            val shortlisted = answering.filter { it.second == "tcp" }.take(tcpCap) +
                answering.filter { it.second == "udp" }.take(udpCap)
            // Fallbacks, bounded: DoH failed (unresolved hostnames) or
            // TCP 443 blocked wholesale while UDP might still work.
            val fallback = when {
                shortlisted.isNotEmpty() -> emptyList()
                unresolved > 0 -> all.filter { !resolved.containsKey(it.first.hostname) }
                    .take(8).map { withIp(it) }
                protocol.lowercase() != "tcp" -> all.filter { it.second == "udp" }
                    .take(udpCap).map { withIp(it) }
                else -> emptyList()
            }
            if (fallback.isNotEmpty()) {
                AppLogRepository.info(
                    LogSource.PERSONAL,
                    "Proton probe fallback attempts=${fallback.size} " +
                        "reason=${if (unresolved > 0) "doh-unresolved" else "tcp-blocked-udp-try"}",
                )
            }
            return (listOf(remembered) + shortlisted + fallback)
                .distinctBy { it.first.hostname to it.second }
        } finally {
            cancelHook?.dispose()
        }
    }

    /** Direct-IP DoH A lookup; null when both resolvers fail. */
    private fun resolveViaDoh(
        hostname: String,
        openConns: MutableSet<HttpsURLConnection>,
    ): String? {
        val literal = Regex("[0-9]+(\\.[0-9]+){3}")
        for (resolver in listOf("1.1.1.1", "8.8.8.8")) {
            val ip = runCatching {
                val url = URL(
                    "https://$resolver/dns-query?name=$hostname&type=A",
                )
                val conn = url.openConnection() as HttpsURLConnection
                openConns += conn
                try {
                    conn.connectTimeout = 2_500
                    conn.readTimeout = 2_500
                    conn.setRequestProperty("Accept", "application/dns-json")
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val answers = JSONObject(body).optJSONArray("Answer")
                    var found: String? = null
                    if (answers != null) {
                        for (i in 0 until answers.length()) {
                            val data = answers.optJSONObject(i)?.optString("data").orEmpty()
                            if (data.matches(literal)) { found = data; break }
                        }
                    }
                    found
                } finally {
                    openConns -= conn
                    runCatching { conn.disconnect() }
                }
            }.getOrNull()
            if (ip != null) return ip
        }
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
    }
}
