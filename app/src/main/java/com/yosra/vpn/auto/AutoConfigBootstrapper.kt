package com.yosra.vpn.auto

import android.content.Context
import android.os.SystemClock
import com.yosra.vpn.core.ConnectionStateStore
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import com.yosra.vpn.mci.MciEdge
import com.yosra.vpn.mci.MciXrayBatchRoute
import com.yosra.vpn.mci.MciXrayCore
import com.yosra.vpn.mci.MciXrayRuntimeOptions
import com.yosra.vpn.profiles.DirectCompatProfile
import com.yosra.vpn.profiles.DirectCompatProfileParser
import com.yosra.vpn.profiles.LocalForwardProfile
import com.yosra.vpn.profiles.ProfileUriParser
import com.yosra.vpn.profiles.ProxyProfile
import com.yosra.vpn.settings.AdvancedSettingsData
import com.yosra.vpn.settings.CONNECTION_MODE_PROXY
import com.yosra.vpn.vpn.ConnectEdgePoolStore
import com.yosra.vpn.vpn.UnderlyingNetworkSnapshot
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

/**
 * Engine 1 Auto mode: picks a working Freeport alive config for this network. Runs only inside a connect
 * (no background work): operator/DPI type -> list -> clean-IP copies -> capped batch real-delay test
 * (about 24 configs per Xray process, ~6 s) -> top 10 kept per network.
 */
class AutoConfigBootstrapper(context: Context) {
    private val appContext = context.applicationContext
    val store = AutoConfigStore(appContext)
    private val edgePoolStore = ConnectEdgePoolStore(appContext)

    private data class Prepared(val candidate: AutoCandidate, val profile: ProxyProfile, val direct: DirectCompatProfile)

    fun networkKey(snapshot: UnderlyingNetworkSnapshot): String = snapshot.fingerprint.learningKey()

    fun healthy(snapshot: UnderlyingNetworkSnapshot, now: Long = System.currentTimeMillis()): List<AutoRankedEntry> =
        AutoRanking.healthy(store.ranking(networkKey(snapshot)), now)

    fun recordFailure(snapshot: UnderlyingNetworkSnapshot, uri: String) =
        store.update(networkKey(snapshot)) { AutoRanking.markFailure(it, uri) }

    fun recordSuccess(snapshot: UnderlyingNetworkSnapshot, uri: String) =
        store.update(networkKey(snapshot)) { AutoRanking.markSuccess(it, uri) }

    /** The concrete profile Auto connects with; ECH links get a freshly fetched key. */
    suspend fun profileFor(
        uri: String,
        snapshot: UnderlyingNetworkSnapshot,
        systemDns: List<InetAddress>,
    ): ProxyProfile? {
        val runtimeUri = withEchKey(uri, snapshot, systemDns, HashMap())
        return runCatching {
            ProfileUriParser.parse(
                runtimeUri,
                id = ProxyProfile.AUTO_RUN_PREFIX + Integer.toHexString(uri.hashCode()),
                nameOverride = "Auto · " + PatternihaList.displayName(uri),
            )
        }.getOrNull()
    }

    suspend fun bootstrap(
        snapshot: UnderlyingNetworkSnapshot,
        settings: AdvancedSettingsData,
        systemDns: List<InetAddress>,
        chainSocksPort: Int? = null,
    ): List<AutoRankedEntry> {
        val fingerprint = snapshot.fingerprint
        val key = networkKey(snapshot)

        // 1. Operator + DPI type
        val carrier = fingerprint.carrierClass.ifBlank { "unknown" }
        AutoBootstrapStore.stage(AutoStage.OPERATOR, AutoStageState.RUNNING, carrier)
        XrayLiveFlow.done(XrayFlowStageId.OPERATOR, carrier, listOf("IPv6" to fingerprint.hasIpv6.toString()))
        val cachedDpi = store.dpi(key)
        XrayLiveFlow.start(XrayFlowStageId.DPI, if (cachedDpi != null) "از حافظه" else "تست SNI و IP")
        val dpi = cachedDpi ?: run {
            val counts = DpiProbe(snapshot.network).run()
            val decision = DpiDecision.classify(counts.reachable, counts.fragOk, carrier)
            log("AUTO DPI reachable=${counts.reachable} fragOk=${counts.fragOk} carrier=$carrier -> ${decision.dpi} (${decision.confidence}, ${decision.by})")
            if (decision.dpi != DpiType.UNKNOWN) store.saveDpi(key, decision.dpi)
            decision.dpi
        }
        AutoBootstrapStore.stage(AutoStage.OPERATOR, AutoStageState.DONE, "$carrier · ${dpiLabel(dpi)}")
        XrayLiveFlow.done(XrayFlowStageId.DPI, dpiLabel(dpi), listOf("DPI" to dpi.name, "cache" to (cachedDpi != null).toString()))
        XrayLiveFlow.start(XrayFlowStageId.LIST, "GitHub → jsDelivr → API")
        coroutineContext.ensureActive()

        // 2. List
        AutoBootstrapStore.stage(AutoStage.LIST, AutoStageState.RUNNING)
        val fetcher = PatternihaFetcher(store, snapshot.network)
        val list = fetcher.load()
        val primaryParsed = list?.let { PatternihaList.parse(it.text) }.orEmpty()
        val extraResults = fetcher.loadExtra()
        val extraByFeed = extraResults.map { result ->
            (result.feed?.name ?: result.source) to
                PatternihaList.parse(result.text).take(result.feed?.cap ?: 0)
        }
        extraByFeed.forEach { (name, configs) ->
            log("AUTO source $name: ${configs.size} configs")
        }
        val extraParsed = extraByFeed.flatMap { it.second }
        val parsed = PatternihaList.mergeFeeds(primaryParsed, extraParsed)
        if (extraParsed.isNotEmpty()) {
            log("AUTO extra feeds: ${extraParsed.size} candidates from ${AutoConfigFeed.EXTRA_FEEDS.size} public sources")
        }
        // Subscription refresh diff: new servers queue for country classification on their
        // own, removed ones leave the catalog. Only on a complete feed set, so a dead feed
        // never prunes verified configs.
        val feedComplete = list != null &&
            (!store.extraSourcesEnabled() || extraResults.size == AutoConfigFeed.EXTRA_FEEDS.size)
        val reconcile = reconcileCountryQueue(parsed, feedComplete)
        if (parsed.isEmpty()) {
            AutoBootstrapStore.fail("Config list could not be downloaded (GitHub/jsDelivr)", AutoStage.LIST)
            XrayLiveFlow.fail(XrayFlowStageId.LIST, "GitHub / jsDelivr / API در دسترس نبود")
            return emptyList()
        }
        AutoBootstrapStore.stage(
            AutoStage.LIST,
            AutoStageState.DONE,
            "${parsed.size} · ${list?.source}" +
                if (extraByFeed.isNotEmpty()) " · +${extraParsed.size} از ${extraByFeed.size} منبع اضافه" else "",
        )
        XrayLiveFlow.done(
            XrayFlowStageId.LIST,
            "${parsed.size} کانفیگ",
            listOf(
                "source" to (list?.source ?: "-"),
                "extra sources" to extraByFeed.joinToString(", ") { "${it.first}=${it.second.size}" },
                "ECH" to parsed.count { it.variant == AutoVariant.ECH }.toString(),
                "fm+cs" to parsed.count { it.variant == AutoVariant.FM }.toString(),
            ) + listOfNotNull(reconcile?.let {
                "سرور جدید در صف کشور" to "+${it.newUris.size} · صف ${it.queue.size}"
            }),
        )
        XrayLiveFlow.start(XrayFlowStageId.CLEAN_IP)
        coroutineContext.ensureActive()

        // 3. Clean IP copies: FM always; ECH only when Patterniha uses 127.0.0.1:40443
        // (DirectCompat drops loopback, so those ECH links never reached the probe).
        AutoBootstrapStore.stage(AutoStage.CLEAN_IP, AutoStageState.RUNNING)
        val cleanIps = buildList {
            edgePoolStore.champion(fingerprint, ProxyProfile.AUTO_ID)?.address?.let(::add)
            edgePoolStore.pool(fingerprint, ProxyProfile.AUTO_ID)?.map(MciEdge::address)?.let(::addAll)
            addAll(DEFAULT_CLEAN_IPS)
        }.filter { !it.contains(':') }.distinct().take(CLEAN_IP_ALTERNATES)
        fun isLoopbackHost(address: String): Boolean =
            address.equals(LocalForwardProfile.HOST, ignoreCase = true) ||
                address.equals("localhost", ignoreCase = true)
        val base = PatternihaList.order(parsed, dpi, fingerprint.hasIpv6, MAX_CANDIDATES)
        val copies = base.filter { it.variant == AutoVariant.FM }.take(CLEAN_IP_SOURCES).flatMap { c ->
            cleanIps.filter { it != c.address }.take(2).map { ip ->
                c.copy(uri = PatternihaList.withAddress(c.uri, ip), address = ip, cleanIp = true)
            }
        }
        val echPlaceholders = base.filter { it.variant == AutoVariant.ECH && isLoopbackHost(it.address) }
        val echCopies = echPlaceholders.flatMap { c ->
            cleanIps.take(CLEAN_IP_ALTERNATES).map { ip ->
                c.copy(uri = PatternihaList.withAddress(c.uri, ip), address = ip, cleanIp = true)
            }
        }
        val stripped = parsed.filterNot { it.variant == AutoVariant.ECH && isLoopbackHost(it.address) }
        val selectedCountry = store.selectedCountry()
        val catalogNow = System.currentTimeMillis()
        val catalogForCountry = if (selectedCountry.isBlank()) emptyList()
            else AutoCountryCatalog.forCountry(store.countryCatalog(), selectedCountry, catalogNow)
        if (selectedCountry.isNotBlank()) {
            log("AUTO selected exit country=$selectedCountry verified configs=${catalogForCountry.size}")
            XrayLiveFlow.start(XrayFlowStageId.LIST, "کشور انتخابی $selectedCountry · ${catalogForCountry.size} کانفیگ تأییدشده")
        }
        val catalogCandidates = catalogForCountry.mapNotNull { PatternihaList.classify(it.uri) }
        // Before the first scan the catalog is empty: provisional label countries make the
        // chosen country selectable and testable right away; verified exits replace guesses.
        val provisionalCandidates = if (selectedCountry.isBlank()) emptyList() else {
            val verifiedUris = catalogCandidates.mapTo(HashSet()) { it.uri }
            parsed.filter { it.uri !in verifiedUris &&
                AutoCountryCatalog.provisionalCountry(it.uri) == selectedCountry }
        }
        if (selectedCountry.isNotBlank()) {
            log("AUTO country $selectedCountry provisional configs=${provisionalCandidates.size}")
        }
        val ordered = (catalogCandidates + provisionalCandidates + PatternihaList.withExtraQuota(
            PatternihaList.order(stripped + copies + echCopies, dpi, fingerprint.hasIpv6, MAX_CANDIDATES),
            extraParsed,
            AutoConfigFeed.EXTRA_QUOTA,
        )).distinctBy(AutoCandidate::uri).take(MAX_CANDIDATES)
        log(
            "AUTO clean-IP: ${cleanIps.size} IPs, FM copies=${copies.size}, " +
                "ECH placeholders=${echPlaceholders.size} -> remapped=${echCopies.size}",
        )
        AutoBootstrapStore.stage(AutoStage.CLEAN_IP, AutoStageState.DONE, "${cleanIps.size} IP · ${copies.size + echCopies.size}")
        XrayLiveFlow.done(
            XrayFlowStageId.CLEAN_IP,
            "${cleanIps.size} IP · ${copies.size + echCopies.size} نسخه",
            listOf("IPs" to cleanIps.take(4).joinToString(", ")),
        )
        XrayLiveFlow.start(XrayFlowStageId.ECH, "UDP type-65 → DoH → cache")

        // 4. Batch real-delay test
        AutoBootstrapStore.stage(
            AutoStage.TEST,
            AutoStageState.RUNNING,
            "0/${ordered.size}" + if (chainSocksPort != null) " · از داخل WARP" else "",
        )
        if (chainSocksPort != null) {
            log("AUTO chained exit: testing ${ordered.size} configs through WARP entry 127.0.0.1:$chainSocksPort")
        }
        val echCache = HashMap<String, String>()
        var droppedLoopback = 0
        val prepared = ordered.mapNotNull { c ->
            val testUri = withEchKey(c.uri, snapshot, systemDns, echCache)
            runCatching {
                val profile = ProfileUriParser.parse(testUri)
                val direct = DirectCompatProfileParser.parse(profile)
                if (direct == null) {
                    if (isLoopbackHost(c.address)) droppedLoopback++
                    return@runCatching null
                }
                Prepared(c, profile, direct)
            }.getOrNull()
        }
        val total = prepared.size
        val echReady = prepared.count { it.candidate.variant == AutoVariant.ECH }
        log(
            "AUTO prepared $total/${ordered.size} (ECH=$echReady, keys=${echCache.size}, " +
                "loopback-dropped=$droppedLoopback)",
        )
        XrayLiveFlow.done(XrayFlowStageId.ECH, "${echCache.size} کلید", listOf("domains" to echCache.keys.take(3).joinToString(", ")))
        XrayLiveFlow.start(XrayFlowStageId.BATCH, "0/$total", listOf("batch" to "$BATCH_SIZE", "probe" to "gstatic 204"))
        XrayLiveFlow.progress(0, total, "0/$total")
        val tested = AtomicInteger(0)
        val okAll = ArrayList<Pair<AutoCandidate, Long>>()
        val verifiedCountries = HashMap<String, Pair<String, String>>()
        for (batch in prepared.chunked(BATCH_SIZE).take(MAX_BATCHES)) {
            coroutineContext.ensureActive()
            val result = testBatch(batch, settings, depth = 0, chainSocksPort = chainSocksPort) {
                val done = tested.incrementAndGet()
                ConnectionStateStore.updateConnectRouteProgress(done, total)
                AutoBootstrapStore.stage(AutoStage.TEST, AutoStageState.RUNNING, "$done/$total")
                XrayLiveFlow.progress(done, total, "$done/$total")
            }
            okAll += result.ok
            verifiedCountries += result.countries
            AutoBootstrapStore.stage(AutoStage.TEST, AutoStageState.RUNNING, "${tested.get()}/$total · ${okAll.size} OK")
            XrayLiveFlow.start(XrayFlowStageId.BATCH, "${tested.get()}/$total · ${okAll.size} OK")
            if (selectedCountry.isBlank() && okAll.size >= ENOUGH_WORKING) break
            if (selectedCountry.isNotBlank() &&
                okAll.count { verifiedCountries[it.first.uri]?.first == selectedCountry } >= ENOUGH_WORKING) break
        }
        // Persist every verified real exit country, whatever was selected.
        val catalogStamp = System.currentTimeMillis()
        store.mergeCountryCatalog(okAll.mapNotNull { (c, delay) ->
            verifiedCountries[c.uri]?.let { (cc, ip) -> AutoCountryEntry(c.uri, cc, ip, delay, catalogStamp) }
        }, catalogStamp)
        val ok = if (selectedCountry.isBlank()) okAll
            else okAll.filter { verifiedCountries[it.first.uri]?.first == selectedCountry }
        if (ok.isEmpty()) {
            val message = if (selectedCountry.isBlank()) "No healthy config was found"
                else "No verified config for the selected country $selectedCountry; not connecting from another country"
            AutoBootstrapStore.fail(message, AutoStage.TEST)
            XrayLiveFlow.fail(XrayFlowStageId.BATCH, message)
            return emptyList()
        }
        if (selectedCountry.isNotBlank()) {
            log("AUTO country $selectedCountry: ${ok.size} verified configs, exit=${verifiedCountries[ok.minByOrNull { it.second }?.first?.uri]}")
        }
        val now = System.currentTimeMillis()
        val fresh = ok.sortedBy { it.second }.map { (c, delay) -> AutoRankedEntry(c.uri, delay, now) }
        val merged = AutoRanking.merge(store.ranking(key), fresh, now)
        store.saveRanking(key, merged)
        ok.minByOrNull { it.second }?.first?.takeIf { it.cleanIp }?.let { best ->
            edgePoolStore.saveChampion(fingerprint, ProxyProfile.AUTO_ID, MciEdge(best.address, 443, "auto-clean", 1))
        }
        AutoBootstrapStore.stage(AutoStage.TEST, AutoStageState.DONE, "${ok.size} OK · ${fresh.first().delayMs} ms")
        XrayLiveFlow.done(XrayFlowStageId.BATCH, "${tested.get()}/$total · ${ok.size} OK")
        XrayLiveFlow.done(
            XrayFlowStageId.RANKING,
            "${merged.size} کانفیگ · بهترین ${fresh.first().delayMs} ms",
            fresh.take(3).mapIndexed { i, e -> "#${i + 1}" to "${e.delayMs} ms · ${PatternihaList.displayName(e.uri)}" },
        )
        log("AUTO ranked ${merged.size} configs for network; best=${fresh.first().delayMs}ms ${PatternihaList.displayName(fresh.first().uri)}")
        return merged
    }


    /**
     * Subscription-refresh diff for the country catalog: new unverified servers enter the
     * scan queue automatically, configs that left the subscription leave the catalog.
     * Skipped on a partial feed set so a dead feed cannot prune verified entries.
     */
    private fun reconcileCountryQueue(
        parsed: List<AutoCandidate>,
        feedComplete: Boolean,
    ): AutoCountryCatalog.ReconcileResult? {
        if (parsed.isEmpty()) return null
        if (!feedComplete) {
            log("AUTO country queue: partial feed set, skipping catalog prune/queue diff")
            return null
        }
        val result = store.reconcileCountryCatalog(parsed.map(AutoCandidate::uri))
        log(
            "AUTO country queue: +${result.newUris.size} new servers queued for country scan" +
                (if (result.firstSync) " (initial backlog)" else "") +
                ", queue=${result.queue.size}, removed from catalog=${result.removedCount}",
        )
        return result
    }

    /**
     * Background country scan: gradually tests free configs one batch at a time and stores each
     * one's real exit country (probed through the config) in the persistent catalog. Bounded per
     * run, stops when [stillWanted] goes false, never blocks the live connection.
     */
    suspend fun scanCountries(
        snapshot: UnderlyingNetworkSnapshot,
        settings: AdvancedSettingsData,
        systemDns: List<InetAddress>,
        stillWanted: () -> Boolean,
        chainSocksPort: Int? = null,
    ) {
        if (!stillWanted()) return
        val fetcher = PatternihaFetcher(store, snapshot.network)
        val primaryResult = fetcher.load()
        val primary = primaryResult?.let { PatternihaList.parse(it.text) }.orEmpty()
        val extraResults = fetcher.loadExtra()
        val extras = extraResults.flatMap { r -> PatternihaList.parse(r.text).take(r.feed?.cap ?: 0) }
        val parsed = PatternihaList.mergeFeeds(primary, extras)
        if (parsed.isEmpty()) return
        // A refresh may have landed since the connect: queue its new servers first.
        val feedComplete = primaryResult != null &&
            (!store.extraSourcesEnabled() || extraResults.size == AutoConfigFeed.EXTRA_FEEDS.size)
        val reconcile = reconcileCountryQueue(parsed, feedComplete)
        if (reconcile != null && reconcile.newUris.isNotEmpty() && !reconcile.firstSync) {
            XrayLiveFlow.branch(
                "دسته‌بندی کشور سرورهای جدید",
                "+${reconcile.newUris.size} سرور جدید از به‌روزرسانی ساب‌ها وارد صف شد",
                "صف اسکن کشور: ${reconcile.queue.size}",
            )
        }
        val now = System.currentTimeMillis()
        val known = AutoCountryCatalog.fresh(store.countryCatalog(), now).mapTo(HashSet()) { it.uri }
        val dpi = store.dpi(networkKey(snapshot)) ?: DpiType.UNKNOWN
        // Queued (newly arrived) servers first, then the general unverified backlog,
        // both under the same per-run cap.
        val byUri = parsed.associateBy(AutoCandidate::uri)
        val queued = store.countryScanQueue().mapNotNull { byUri[it] }.filter { it.uri !in known }
        val queuedUris = queued.mapTo(HashSet()) { it.uri }
        val backlog = parsed.filter { it.uri !in known && it.uri !in queuedUris }
        val todo = (
            PatternihaList.order(queued, dpi, snapshot.fingerprint.hasIpv6, COUNTRY_SCAN_PER_RUN) +
                PatternihaList.order(backlog, dpi, snapshot.fingerprint.hasIpv6, COUNTRY_SCAN_PER_RUN)
            ).distinctBy(AutoCandidate::uri).take(COUNTRY_SCAN_PER_RUN)
        if (todo.isEmpty()) {
            log("AUTO country scan: catalog up to date (${known.size} verified, queue empty)")
            return
        }
        log(
            "AUTO country scan: testing ${todo.size} configs " +
                "(${queued.size} queued new, ${known.size} already verified)",
        )
        val echCache = HashMap<String, String>()
        val prepared = todo.mapNotNull { c ->
            val testUri = withEchKey(c.uri, snapshot, systemDns, echCache)
            runCatching {
                val profile = ProfileUriParser.parse(testUri)
                val direct = DirectCompatProfileParser.parse(profile) ?: return@runCatching null
                Prepared(c, profile, direct)
            }.getOrNull()
        }
        var verified = 0
        for (batch in prepared.chunked(BATCH_SIZE)) {
            coroutineContext.ensureActive()
            if (!stillWanted()) break
            val result = testBatch(batch, settings, depth = 0, chainSocksPort = chainSocksPort) {}
            val stamp = System.currentTimeMillis()
            val entries = result.ok.mapNotNull { (c, delay) ->
                result.countries[c.uri]?.let { (cc, ip) -> AutoCountryEntry(c.uri, cc, ip, delay, stamp) }
            }
            store.mergeCountryCatalog(entries, stamp)
            verified += entries.size
            log("AUTO country scan batch: +${entries.size} verified (total this run $verified)")
        }
        val counts = AutoCountryCatalog.counts(store.countryCatalog(), System.currentTimeMillis())
        log("AUTO country catalog: ${counts.sumOf { it.second }} configs in ${counts.size} countries")
    }

    /**
     * After a connect: a ~256 KB download through the top cached configs in a separate batch core
     * (the active tunnel keeps its own core), so the next connect ranks by delay and real speed.
     * At most once per network per [SPEED_INTERVAL_MS]; [stillWanted] stops it on disconnect or
     * screen off.
     */
    suspend fun measureSpeeds(
        snapshot: UnderlyingNetworkSnapshot,
        settings: AdvancedSettingsData,
        systemDns: List<InetAddress>,
        stillWanted: () -> Boolean,
        chainSocksPort: Int? = null,
    ) {
        val key = networkKey(snapshot)
        val now = System.currentTimeMillis()
        if (now - store.speedTestedAt(key) in 0 until SPEED_INTERVAL_MS) return
        val top = healthy(snapshot, now).take(SPEED_CONFIGS)
        if (top.isEmpty() || !stillWanted()) return
        store.markSpeedTested(key, now)
        val prepared = top.mapNotNull { e ->
            val uri = withEchKey(e.uri, snapshot, systemDns, HashMap())
            runCatching {
                val profile = ProfileUriParser.parse(uri)
                val direct = DirectCompatProfileParser.parse(profile) ?: return@runCatching null
                e.uri to Pair(profile, direct)
            }.getOrNull()
        }
        if (prepared.isEmpty()) return
        val ports = prepared.map { ServerSocket(0).use { s -> s.localPort } }
        val routes = prepared.mapIndexed { i, (_, pd) ->
            MciXrayBatchRoute(
                tag = "speed$i",
                edge = MciEdge(pd.second.address, pd.second.port, "auto", 1),
                settings = settings.copy(
                    connectionMode = CONNECTION_MODE_PROXY,
                    socksAddress = "127.0.0.1",
                    socksPort = ports[i],
                    socksUdp = false,
                ).validated(),
                runtimeOptions = MciXrayRuntimeOptions(
                    identityOverride = pd.second.identity,
                    finalmaskEnabled = false,
                    preserveEmptyAlpn = true,
                    preserveTransportFields = true,
                    quietLogging = true,
                    chainSocksPort = chainSocksPort,
                ),
            )
        }
        val core = MciXrayCore(appContext)
        val speeds = HashMap<String, Long>()
        try {
            core.startBatch(routes, prepared.first().second.first)
            // One at a time: low impact on the live tunnel, and each sample is not shared.
            for ((i, entry) in prepared.withIndex()) {
                coroutineContext.ensureActive()
                if (!stillWanted()) break
                val kbps = runCatching { download(ports[i]) }.getOrNull() ?: continue
                speeds[entry.first] = kbps
                log("AUTO speed ${PatternihaList.displayName(entry.first)}: $kbps kbit/s")
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            log("AUTO speed test skipped: ${e.message}")
        } finally {
            runCatching { core.stop() }
        }
        if (speeds.isNotEmpty()) store.update(key) { AutoRanking.withSpeed(it, speeds) }
    }

    /**
     * Xray speed ranking with the EoW settings (Heydar 25 Dec):
     * distinct candidates, real TLS handshake + real data first
     * (the download itself), single destination speed.cloudflare.com,
     * sequential measurement until one reaches [minKbps] when
     * [stopAtPass] (Best), otherwise all measured (Fast background).
     * Returns uri -> kbit/s for measured candidates.
     */
    suspend fun measureCandidates(
        uris: List<String>,
        snapshot: UnderlyingNetworkSnapshot,
        settings: AdvancedSettingsData,
        systemDns: List<InetAddress>,
        chainSocksPort: Int? = null,
        minKbps: Int,
        stopAtPass: Boolean,
        onResult: (String, Long?) -> Unit = { _, _ -> },
    ): Map<String, Long> {
        val distinct = uris.distinct().take(MAX_SPEED_CANDIDATES)
        if (distinct.isEmpty()) return emptyMap()
        val prepared = distinct.mapNotNull { uri ->
            val runtimeUri = withEchKey(uri, snapshot, systemDns, HashMap())
            runCatching {
                val profile = ProfileUriParser.parse(runtimeUri)
                val direct = DirectCompatProfileParser.parse(profile)
                    ?: return@runCatching null
                uri to Pair(profile, direct)
            }.getOrNull()
        }
        if (prepared.isEmpty()) return emptyMap()
        val ports = prepared.map { ServerSocket(0).use { it.localPort } }
        val routes = prepared.mapIndexed { i, (_, pd) ->
            MciXrayBatchRoute(
                tag = "speed$i",
                edge = MciEdge(pd.second.address, pd.second.port, "auto", 1),
                settings = settings.copy(
                    connectionMode = CONNECTION_MODE_PROXY,
                    socksAddress = "127.0.0.1",
                    socksPort = ports[i],
                    socksUdp = false,
                ).validated(),
                runtimeOptions = MciXrayRuntimeOptions(
                    identityOverride = pd.second.identity,
                    finalmaskEnabled = false,
                    preserveEmptyAlpn = true,
                    preserveTransportFields = true,
                    quietLogging = true,
                    chainSocksPort = chainSocksPort,
                ),
            )
        }
        val core = MciXrayCore(appContext)
        val speeds = LinkedHashMap<String, Long>()
        try {
            core.startBatch(routes, prepared.first().second.first)
            for ((i, entry) in prepared.withIndex()) {
                coroutineContext.ensureActive()
                val kbps = runCatching { download(ports[i]) }.getOrNull()
                onResult(entry.first, kbps)
                log(
                    "AUTO speed candidate ${i + 1}/${prepared.size}: " +
                        "${kbps?.toString() ?: "invalid"} kbit/s (min $minKbps)",
                )
                if (kbps != null) {
                    speeds[entry.first] = kbps
                    if (stopAtPass && kbps >= minKbps) break
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            log("AUTO speed ranking skipped: ${e.message}")
        } finally {
            runCatching { core.stop() }
        }
        if (speeds.isNotEmpty()) {
            store.update(networkKey(snapshot)) { AutoRanking.withSpeed(it, speeds) }
        }
        return speeds
    }

    /** kbit/s of a [SPEED_BYTES] HTTPS download through the SOCKS port. */
    private fun download(port: Int): Long? {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
        Socket(proxy).use { raw ->
            raw.soTimeout = SPEED_TIMEOUT_MS
            raw.connect(InetSocketAddress.createUnresolved(SPEED_HOST, 443), SPEED_TIMEOUT_MS)
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(raw, SPEED_HOST, 443, true) as SSLSocket
            tls.use {
                it.startHandshake()
                it.outputStream.apply {
                    write("GET /__down?bytes=$SPEED_BYTES HTTP/1.1\r\nHost: $SPEED_HOST\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val input = it.inputStream
                if (!statusLine(input).contains(" 200")) return null
                // Time-boxed sample: max 4s or 2MB, whichever first;
                // kbps from partial bytes on a slow server.
                val started = SystemClock.elapsedRealtime()
                val deadline = started + SPEED_SAMPLE_MS
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (total < SPEED_BYTES &&
                    SystemClock.elapsedRealtime() < deadline
                ) {
                    it.soTimeout = (deadline -
                        SystemClock.elapsedRealtime())
                        .coerceIn(200L, SPEED_TIMEOUT_MS.toLong()).toInt()
                    val n = try {
                        input.read(buf)
                    } catch (e: Exception) {
                        if (total > 0L) break else throw e
                    }
                    if (n < 0) break
                    total += n
                }
                val ms = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1)
                val kbps = if (total < 16_384L) null else total * 8 / ms
                log(
                    "AUTO speed sample bytes=$total elapsedMs=$ms " +
                        "kbps=${kbps ?: -1} cap=4s/2MB",
                )
                return kbps
            }
        }
    }

    private suspend fun withEchKey(
        uri: String,
        snapshot: UnderlyingNetworkSnapshot,
        systemDns: List<InetAddress>,
        cache: MutableMap<String, String>,
    ): String {
        val ech = PatternihaList.echValue(uri)
        if (ech.isBlank() || EchDns.isBase64List(ech)) return uri
        val key = cache.getOrPut(ech) {
            EchKeyResolver(store, snapshot.network, systemDns).resolve(ech).value
        }
        return if (key.isNotBlank() && key != ech) PatternihaList.withEchKey(uri, key) else uri
    }

    private data class BatchResult(
        val ok: List<Pair<AutoCandidate, Long>>,
        /** uri -> (countryCode, exitIp) verified by connecting through the config itself. */
        val countries: Map<String, Pair<String, String>>,
    )

    private suspend fun testBatch(
        batch: List<Prepared>,
        settings: AdvancedSettingsData,
        depth: Int,
        chainSocksPort: Int? = null,
        onTested: () -> Unit,
    ): BatchResult {
        if (batch.isEmpty()) return BatchResult(emptyList(), emptyMap())
        val ports = batch.map { ServerSocket(0).use { s -> s.localPort } }
        val routes = batch.mapIndexed { i, p ->
            MciXrayBatchRoute(
                tag = "auto$i",
                edge = MciEdge(p.direct.address, p.direct.port, "auto", 1),
                settings = settings.copy(
                    connectionMode = CONNECTION_MODE_PROXY,
                    socksAddress = "127.0.0.1",
                    socksPort = ports[i],
                    socksUdp = false,
                ).validated(),
                runtimeOptions = MciXrayRuntimeOptions(
                    identityOverride = p.direct.identity,
                    finalmaskEnabled = false,
                    preserveEmptyAlpn = true,
                    preserveTransportFields = true,
                    quietLogging = true,
                    chainSocksPort = chainSocksPort,
                ),
            )
        }
        val core = MciXrayCore(appContext)
        val probeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val started = runCatching { core.startBatch(routes, batch.first().profile, logLevel = BATCH_LOG_LEVEL) }
            if (started.isFailure) {
                log("AUTO batch of ${batch.size} failed to start: ${started.exceptionOrNull()?.message}")
                runCatching { core.stop() }
                if (depth >= 2 || batch.size <= 2) {
                    batch.forEach { onTested() }
                    return BatchResult(emptyList(), emptyMap())
                }
                val half = batch.size / 2
                val a = testBatch(batch.take(half), settings, depth + 1, chainSocksPort, onTested)
                val b = testBatch(batch.drop(half), settings, depth + 1, chainSocksPort, onTested)
                return BatchResult(a.ok + b.ok, a.countries + b.countries)
            }
            val results = ConcurrentHashMap<Int, Long>()
            val countries = ConcurrentHashMap<String, Pair<String, String>>()
            val jobs = batch.indices.map { i ->
                probeScope.launch {
                    val r = runCatching { realDelay(ports[i]) }
                    val delay = r.getOrNull()
                    if (delay != null) {
                        results[i] = delay
                        // Real exit country: ask through this very config, never from its name.
                        runCatching { exitCountry(ports[i]) }.getOrNull()
                            ?.let { countries[batch[i].candidate.uri] = it }
                    } else {
                        log("AUTO probe auto$i ${batch[i].candidate.variant} ${PatternihaList.displayName(batch[i].candidate.uri)} failed: ${r.exceptionOrNull()?.let { it::class.java.simpleName + " " + it.message } ?: "bad status"}")
                    }
                    onTested()
                }
            }
            withTimeoutOrNull(TEST_BUDGET_MS + COUNTRY_BUDGET_MS) { jobs.joinAll() }
            log("AUTO batch ${batch.size}: ${results.size} OK, countries verified=${countries.size}")
            return BatchResult(results.map { (i, delay) -> batch[i].candidate to delay }, countries)
        } finally {
            probeScope.cancel()
            runCatching { core.stop() }
        }
    }

    /** Exit IP + country through the route's SOCKS port (ipwho.is over TLS). */
    private fun exitCountry(port: Int): Pair<String, String>? {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
        Socket(proxy).use { raw ->
            raw.soTimeout = COUNTRY_TIMEOUT_MS
            raw.connect(InetSocketAddress.createUnresolved("ipwho.is", 443), COUNTRY_TIMEOUT_MS)
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(raw, "ipwho.is", 443, true) as SSLSocket
            tls.use {
                it.startHandshake()
                it.outputStream.apply {
                    write("GET / HTTP/1.1\r\nHost: ipwho.is\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val body = it.inputStream.readBytes().toString(Charsets.UTF_8)
                val cc = Regex("\"country_code\"\\s*:\\s*\"([A-Z]{2})\"").find(body)?.groupValues?.get(1) ?: return null
                val ip = Regex("\"ip\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
                return cc to ip
            }
        }
    }

    /** gstatic generate_204 through the route (its time is the real delay), then one HTTPS page. */
    private fun realDelay(port: Int): Long? {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
        val started = SystemClock.elapsedRealtime()
        Socket(proxy).use { s ->
            s.soTimeout = PROBE_TIMEOUT_MS
            s.connect(InetSocketAddress.createUnresolved("www.gstatic.com", 80), PROBE_TIMEOUT_MS)
            s.getOutputStream().apply {
                write("GET /generate_204 HTTP/1.1\r\nHost: www.gstatic.com\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                flush()
            }
            if (!statusLine(s.getInputStream()).contains(" 204")) return null
        }
        val delay = SystemClock.elapsedRealtime() - started
        // The 204 through the tunnel is the pass criterion; the HTTPS page is a best-effort extra
        // that only penalises the delay when it fails (it used to reject working routes).
        val pageOk = runCatching { pageCheck(proxy) }.getOrDefault(false)
        return if (pageOk) delay else delay + PAGE_PENALTY_MS
    }

    private fun pageCheck(proxy: Proxy): Boolean {
        Socket(proxy).use { raw ->
            raw.soTimeout = PAGE_TIMEOUT_MS
            raw.connect(InetSocketAddress.createUnresolved(PAGE_HOST, 443), PAGE_TIMEOUT_MS)
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(raw, PAGE_HOST, 443, true) as SSLSocket
            ssl.use { tls ->
                tls.startHandshake()
                tls.outputStream.apply {
                    write("GET /robots.txt HTTP/1.1\r\nHost: $PAGE_HOST\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val status = statusLine(tls.inputStream)
                return Regex("^HTTP/\\d(?:\\.\\d)? [23]\\d\\d").containsMatchIn(status)
            }
        }
    }

    private fun statusLine(input: InputStream): String {
        val out = StringBuilder()
        while (out.length < 256) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            out.append(b.toChar())
        }
        return out.toString()
    }

    private fun dpiLabel(dpi: DpiType) = when (dpi) {
        DpiType.SNI -> "SNI"
        DpiType.IP -> "IP"
        DpiType.UNKNOWN -> "?"
    }

    private fun log(message: String) = runCatching {
        AppLogRepository.info(LogSource.ADAPTIVE, message)
        android.util.Log.i("Yosra-SNI", message)
    }

    companion object {
        const val BATCH_SIZE = 24
        const val MAX_BATCHES = 2
        const val MAX_CANDIDATES = 48
        const val ENOUGH_WORKING = 3
        const val TEST_BUDGET_MS = 9_000L
        const val COUNTRY_BUDGET_MS = 6_000L
        const val COUNTRY_TIMEOUT_MS = 5_000
        const val COUNTRY_SCAN_PER_RUN = 96
        const val PROBE_TIMEOUT_MS = 7_000
        const val PAGE_PENALTY_MS = 1_500L
        const val PAGE_TIMEOUT_MS = 2_000
        const val SPEED_INTERVAL_MS = 6L * 60 * 60 * 1000
        const val SPEED_CONFIGS = 3
        const val MAX_SPEED_CANDIDATES = 10
        const val SPEED_BYTES = 2_000_000L
        const val SPEED_SAMPLE_MS = 4_000L
        const val SPEED_TIMEOUT_MS = 6_000
        private const val SPEED_HOST = "speed.cloudflare.com"
        /** Set to "debug" to see each batch outbound error in logcat. */
        const val BATCH_LOG_LEVEL = "warning"
        const val CLEAN_IP_SOURCES = 6
        const val CLEAN_IP_ALTERNATES = 3
        private const val PAGE_HOST = "www.google.com"
        val DEFAULT_CLEAN_IPS = listOf("104.26.13.100", "104.26.14.40", "104.18.8.83")
    }
}