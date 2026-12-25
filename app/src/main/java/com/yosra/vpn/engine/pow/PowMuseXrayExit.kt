package com.yosra.vpn.engine.pow

import android.content.Context
import com.yosra.vpn.auto.AutoConfigStore
import com.yosra.vpn.auto.AutoCountryCatalog
import com.yosra.vpn.auto.PatternihaList
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import com.yosra.vpn.mci.MciEdge
import com.yosra.vpn.mci.MciXrayBatchRoute
import com.yosra.vpn.mci.MciXrayCore
import com.yosra.vpn.mci.MciXrayRuntimeOptions
import com.yosra.vpn.profiles.DirectCompatProfileParser
import com.yosra.vpn.profiles.ProfileUriParser
import com.yosra.vpn.profiles.ProxyProfile
import com.yosra.vpn.settings.AdvancedSettingsData
import com.yosra.vpn.settings.CONNECTION_MODE_PROXY
import java.net.ServerSocket
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Xray chained-exit hunt for «دسترسی به میوس» (Heydar 25 Dec 2026):
 * Psiphon's server pool is limited and may be entirely flagged by
 * Muse, so after a few flagged Psiphon servers the hunt moves to
 * the larger cached Xray config pool behind the WARP carrier.
 *
 * Cache-only, never fetch: feed downloads and ECH resolution would
 * touch the phone network and break the no-Iran-trace rule, so only
 * configs already on disk are used (verified-country catalog first,
 * provisional label country second — the live reputation probe
 * re-verifies country and flags before any switch). Candidates are
 * probed in parallel batches behind WARP on ephemeral ports while
 * Psiphon keeps carrying traffic; only a winner that passes the
 * full Muse probe on its final port is handed to the coordinator.
 * Steps/logs never show a config URI or host (credentials).
 */
internal class PowMuseXrayExit(context: Context) {
    private val appContext = context.applicationContext
    val core = MciXrayCore(appContext)

    data class Winner(
        val exitCountry: String,
        val exitIp: String,
        val port: Int,
    )

    private data class Candidate(
        val uri: String,
        val catalogCountry: String,
        val delayMs: Long,
        val knownExitIp: String = "",
        val profile: ProxyProfile,
        val edge: MciEdge,
        val identity: com.yosra.vpn.profiles.RuntimeProxyIdentity,
    )

    /**
     * Probe up to [PowMuseAccess.MAX_XRAY_ATTEMPTS] cached configs
     * behind WARP; on a clean winner restart it alone on [exitPort],
     * re-probe there, and leave [core] running for the coordinator.
     * Returns null (core stopped) when nothing clean was found.
     */
    suspend fun hunt(
        strictCountry: String?,
        exitPort: Int,
        exitAddress: String,
        currentExitSocksPort: Int,
        note: (String, Boolean) -> Unit,
    ): Winner? {
        var candidates = candidates(strictCountry)
        AppLogRepository.info(
            LogSource.POW,
            "Muse Xray hunt pool: ${candidates.size} cached candidates " +
                "strictCountry=${strictCountry ?: "auto"}",
        )
        // Pre-filter: known exit IPs already flagged proxy/hosting
        // are dropped before connecting (Heydar 25 Dec: a single
        // Xray US exit was still blocked — datacenter IP). Unknown
        // reputation stays; the live probe still decides.
        val known = candidates.filter { it.knownExitIp.isNotBlank() }
        if (known.isNotEmpty()) {
            val flagged = coroutineScope {
                known.map { c ->
                    async {
                        c to PowMuseAccess.reputationOfIp(
                            currentExitSocksPort, c.knownExitIp,
                        )
                    }
                }.awaitAll()
            }.filter { (_, probe) ->
                probe.proxyFlag == true || probe.hostingFlag == true
            }.map { it.first.uri }.toHashSet()
            if (flagged.isNotEmpty()) {
                note(
                    "Muse access: ${flagged.size} Xray exits pre-filtered " +
                        "as flagged proxy/hosting IPs",
                    true,
                )
                candidates = candidates.filter { it.uri !in flagged }
            }
        }
        if (candidates.isEmpty()) {
            note(
                "Muse access: no cached Xray configs for a Muse country; " +
                    "run Xray Auto once to populate them, staying on Psiphon",
                true,
            )
            return null
        }
        note(
            "Muse access: Psiphon servers appear flagged; trying " +
                "${candidates.size} Xray exits behind WARP",
            true,
        )
        val accepted = mutableListOf<Pair<Candidate, PowMuseAccess.ProbeResult>>()
        var tried = 0
        for (batch in candidates.chunked(BATCH_SIZE)) {
            if (accepted.isNotEmpty()) break
            val ports = batch.map { ServerSocket(0).use { s -> s.localPort } }
            val routes = batch.mapIndexed { i, c -> route(c, "127.0.0.1", ports[i]) }
            val started = runCatching {
                core.startBatch(routes, batch.first().profile, domesticDirectEnabled = false)
            }
            if (started.isFailure) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "Muse Xray batch failed to start: ${started.exceptionOrNull()?.message}",
                )
                runCatching { core.stop() }
                continue
            }
            try {
                val results = withTimeoutOrNull(BATCH_BUDGET_MS) {
                    coroutineScope {
                        batch.indices.map { i ->
                            async { PowMuseAccess.probe(ports[i]) }
                        }.awaitAll()
                    }
                }
                batch.forEachIndexed { i, candidate ->
                    tried += 1
                    val probe = results?.getOrNull(i)
                    val ok = probe != null &&
                        probe.verdict == PowMuseAccess.Verdict.ACCEPTED &&
                        PowMuseAccess.isSupportedCountry(probe.exitCountry) &&
                        (strictCountry == null ||
                            probe.exitCountry.equals(strictCountry, ignoreCase = true))
                    AppLogRepository.info(
                        LogSource.POW,
                        "Muse Xray candidate $tried/${candidates.size} " +
                            "catalog=${candidate.catalogCountry} " +
                            "verdict=${probe?.verdict} country=${probe?.exitCountry} " +
                            "proxy=${probe?.proxyFlag} hosting=${probe?.hostingFlag}",
                    )
                    note(
                        "Muse access: Xray exit $tried of ${candidates.size} " +
                            "(${probe?.exitCountry?.ifBlank { candidate.catalogCountry } ?: candidate.catalogCountry}): " +
                            if (ok) {
                                "clean IP reputation"
                            } else {
                                "flagged or unverified (proxy=${probe?.proxyFlag}, " +
                                    "hosting=${probe?.hostingFlag})"
                            },
                        !ok,
                    )
                    if (ok && probe != null) accepted += candidate to probe
                }
            } finally {
                runCatching { core.stop() }
            }
        }
        // Winner must pass again on the exact port traffic will use.
        for ((candidate, _) in accepted) {
            val started = runCatching {
                core.startBatch(
                    listOf(route(candidate, exitAddress, exitPort)),
                    candidate.profile,
                    domesticDirectEnabled = false,
                )
            }
            if (started.isFailure) {
                runCatching { core.stop() }
                continue
            }
            val probe = PowMuseAccess.probe(exitPort)
            val ok = probe.verdict == PowMuseAccess.Verdict.ACCEPTED &&
                PowMuseAccess.isSupportedCountry(probe.exitCountry) &&
                (strictCountry == null ||
                    probe.exitCountry.equals(strictCountry, ignoreCase = true))
            if (ok) {
                note(
                    "Muse access: clean Xray exit found (country " +
                        "${probe.exitCountry}, not proxy/hosting); switching exit",
                    false,
                )
                return Winner(probe.exitCountry, probe.exitIp, exitPort)
            }
            runCatching { core.stop() }
        }
        note(
            "Muse access: no clean Xray exit among $tried tried; staying on Psiphon",
            true,
        )
        return null
    }

    suspend fun stop() = runCatching { core.stop() }
    fun signalStop() = core.signalStop()
    fun isRunning(): Boolean = core.isRunning()

    private fun route(candidate: Candidate, address: String, port: Int): MciXrayBatchRoute =
        MciXrayBatchRoute(
            tag = "muse-xray",
            edge = candidate.edge,
            settings = AdvancedSettingsData.DEFAULT.copy(
                connectionMode = CONNECTION_MODE_PROXY,
                socksAddress = address,
                socksPort = port,
                socksUdp = false,
                iranDirect = false,
            ).validated(),
            runtimeOptions = MciXrayRuntimeOptions(
                identityOverride = candidate.identity,
                finalmaskEnabled = false,
                preserveEmptyAlpn = true,
                preserveTransportFields = true,
                quietLogging = true,
                chainSocksPort = PowCoreConfig.CHAIN_SOCKS_PORT,
            ),
        )

    /** Cache-only candidates: verified catalog first, provisional second. */
    private fun candidates(strictCountry: String?): List<Candidate> {
        val store = AutoConfigStore(appContext)
        AppLogRepository.info(
            LogSource.POW,
            "Muse Xray cache: verifiedCatalog=${store.countryCatalog().size} " +
                "cachedFeedUris=${store.cachedFeedUris().size}",
        )
        val now = System.currentTimeMillis()
        fun wanted(country: String): Boolean =
            PowMuseAccess.isSupportedCountry(country) &&
                (strictCountry == null || country.equals(strictCountry, ignoreCase = true))
        val verified = AutoCountryCatalog.fresh(store.countryCatalog(), now)
            .filter { wanted(it.countryCode) }
            .sortedBy { it.delayMs }
        val seenIp = HashSet<String>()
        val seenNode = HashSet<String>()
        val perCountry = HashMap<String, Int>()
        val picked = mutableListOf<Triple<String, String, Long>>()
        val knownExitIps = HashMap<String, String>()
        for (entry in verified) {
            if (picked.size >= PowMuseAccess.MAX_XRAY_ATTEMPTS) break
            if (entry.exitIp.isNotBlank() && !seenIp.add(entry.exitIp)) continue
            val node = PatternihaList.classify(entry.uri)?.nodeKey
            if (node != null && !seenNode.add(node)) continue
            val count = perCountry.getOrDefault(entry.countryCode, 0)
            if (strictCountry == null && count >= PER_COUNTRY_CAP) continue
            perCountry[entry.countryCode] = count + 1
            picked += Triple(entry.uri, entry.countryCode, entry.delayMs)
            knownExitIps[entry.uri] = entry.exitIp
        }
        if (picked.size < PowMuseAccess.MAX_XRAY_ATTEMPTS) {
            val known = picked.map { it.first }.toHashSet()
            for (uri in store.cachedFeedUris()) {
                if (picked.size >= PowMuseAccess.MAX_XRAY_ATTEMPTS) break
                if (uri in known) continue
                val country = AutoCountryCatalog.provisionalCountry(uri) ?: continue
                if (!wanted(country)) continue
                val node = PatternihaList.classify(uri)?.nodeKey
                if (node != null && !seenNode.add(node)) continue
                val count = perCountry.getOrDefault(country, 0)
                if (strictCountry == null && count >= PER_COUNTRY_CAP) continue
                perCountry[country] = count + 1
                picked += Triple(uri, country, Long.MAX_VALUE)
            }
        }
        return picked.mapNotNull { (uri, country, delay) ->
            prepare(store, uri, country, delay, knownExitIps[uri].orEmpty())
        }
    }

    private fun prepare(
        store: AutoConfigStore,
        uri: String,
        country: String,
        delayMs: Long,
        knownExitIp: String = "",
    ): Candidate? {
        // ECH domain-form needs a key; only a cached key may be used,
        // never a fresh lookup on the phone network.
        var runtimeUri = uri
        val ech = PatternihaList.echValue(uri)
        if (ech.isNotBlank() && !com.yosra.vpn.auto.EchDns.isBase64List(ech)) {
            val key = store.echKey(ech)?.first.orEmpty()
            if (key.isBlank()) return null
            runtimeUri = PatternihaList.withEchKey(uri, key)
        }
        val profile = runCatching {
            ProfileUriParser.parse(
                runtimeUri,
                id = ProxyProfile.AUTO_RUN_PREFIX + Integer.toHexString(uri.hashCode()),
                nameOverride = "Muse Xray exit",
            )
        }.getOrNull() ?: return null
        val direct = runCatching { DirectCompatProfileParser.parse(profile) }
            .getOrNull() ?: return null
        return Candidate(
            uri = uri,
            catalogCountry = country,
            delayMs = delayMs,
            profile = profile,
            edge = MciEdge(direct.address, direct.port, "auto", 1),
            identity = direct.identity,
            knownExitIp = knownExitIp,
        )
    }

    private companion object {
        const val BATCH_SIZE = 5
        const val PER_COUNTRY_CAP = 4
        const val BATCH_BUDGET_MS = 45_000L
    }
}
