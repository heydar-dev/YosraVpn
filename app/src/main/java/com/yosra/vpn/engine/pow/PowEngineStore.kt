package com.yosra.vpn.engine.pow

import android.content.Context
import com.yosra.vpn.logging.AppLogRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

internal data class PowLastConnect(
    val protocol: String = "",
    val transport: String = "",
    val ip: String = "",
    val peer: String = "",
    /** chain / warp / psiphon; blank on records from before EoW exits. */
    val exitMode: String = "",
    val throughPsiphon: Boolean = true,
) {
    fun describe(): String {
        if (protocol.isBlank()) return ""
        if (protocol == "psiphon") return "Psiphon"
        val name = if (protocol == "masque") "MASQUE" else protocol
        val transportLabel = when (transport) {
            "h2" -> "HTTP/2"
            "h3" -> "HTTP/3"
            else -> ""
        }
        val host = peer.substringBefore('%').substringBefore(']')
        val ipLabel = when {
            ip == "v6" || peer.startsWith("[") || host.count { it == ':' } > 1 -> "IPv6"
            ip == "v4" || host.count { it == '.' } == 3 -> "IPv4"
            else -> ""
        }
        val head = listOf(name, transportLabel, ipLabel, peer).filter { it.isNotBlank() }.joinToString(" · ")
        val exit = when (exitMode) {
            PowEngineSettings.EXIT_WARP -> "WARP"
            PowEngineSettings.EXIT_CHAIN, PowEngineSettings.EXIT_PSIPHON -> "Psiphon"
            else -> if (throughPsiphon) "Psiphon" else "WARP"
        }
        return "$head · $exit"
    }
}

class PowEngineStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    init {
        // Gool became a carrier type (23 Dec 2026): a stored legacy
        // adv_gool_exit of auto/<country> meant gool was ON, so the
        // carrier migrates to gool (exit settles to WARP-only in
        // validated()); "off"/absent leaves the carrier as chosen.
        // Runs before the defaults migration below so it cannot
        // erase a live gool choice, and once only — afterwards the
        // stored value is just the gool country.
        val legacyGool = prefs.getString(KEY_GOOL_EXIT, null)?.trim()?.lowercase()
        val legacyGoolOn = legacyGool != null && legacyGool != PowEngineSettings.GOOL_OFF &&
            (legacyGool == PowEngineSettings.GOOL_AUTO ||
                legacyGool in PowEngineSettings.GOOL_COUNTRIES)
        if (!prefs.getBoolean(KEY_GOOL_CARRIER_MIGRATION, false)) {
            val edit = prefs.edit().putBoolean(KEY_GOOL_CARRIER_MIGRATION, true)
            if (legacyGoolOn &&
                prefs.getString(KEY_CARRIER_CHOICE, null) != PowCoreConfig.CHOICE_GOOL
            ) {
                edit.putString(KEY_CARRIER_CHOICE, PowCoreConfig.CHOICE_GOOL)
                    .putString(KEY_EXIT_MODE, PowEngineSettings.EXIT_WARP)
                    .putBoolean(KEY_CHAIN_PSIPHON, false)
            }
            edit.apply()
        }
        if (!prefs.getBoolean(KEY_DEFAULTS_V2_MIGRATION, false)) {
            // One-time (23 Dec 2026): apply the new defaults to existing
            // installs too — carrier auto, IP auto, STUN opener auto,
            // WARP -> Psiphon exit, balanced search, buffer 256,
            // best-speed ranking with 0.6 MB/s minimum, handshake
            // exit off, MTU 1280, automatic SNI list
            // (chess.com first) and real carrier verification on.
            // The flag is set in the same edit, so anything the user
            // changes afterwards is kept and never reset again.
            // A live legacy gool choice (migrated above) survives the
            // defaults: carrier stays gool with its country; everyone
            // else gets carrier auto + WARP -> Psiphon as directed.
            prefs.edit()
                .putBoolean(KEY_DEFAULTS_V2_MIGRATION, true)
                .putString(
                    KEY_CARRIER_CHOICE,
                    if (legacyGoolOn) PowCoreConfig.CHOICE_GOOL else PowCoreConfig.CHOICE_AUTO,
                )
                .putString(KEY_MASQUE_IP_VERSION, PowEngineSettings.MASQUE_IP_AUTO)
                .putString(KEY_MASQUE_OPENER, PowEngineSettings.OPENER_AUTO)
                .putString(
                    KEY_EXIT_MODE,
                    if (legacyGoolOn) PowEngineSettings.EXIT_WARP else PowEngineSettings.EXIT_CHAIN,
                )
                .putBoolean(KEY_CHAIN_PSIPHON, !legacyGoolOn)
                .putString(KEY_SCAN_MODE, PowCoreConfig.SCAN_BALANCED)
                .putInt(KEY_TUN_TCP_BUFFER_KB, 256)
                .putString(KEY_GATEWAY_SPEED_RANKING, PowEngineSettings.GATEWAY_SPEED_FAST)
                .putInt(KEY_GATEWAY_SPEED_MIN_KBPS, 600)
                .putString(
                    KEY_GOOL_EXIT,
                    if (legacyGoolOn) legacyGool else PowEngineSettings.GOOL_AUTO,
                )
                .putString(KEY_HANDSHAKE_EXIT, PowEngineSettings.HANDSHAKE_OFF)
                .putInt(KEY_TUN_MTU, 1280)
                .putString(KEY_MASQUE_H2_SNI, PowEngineSettings.MASQUE_SNI_AUTO)
                .apply()
        }
        if (!prefs.getBoolean(KEY_TURBO_SCAN_DEFAULT_MIGRATION, false)) {
            // One-time (23 Dec 2026, Heydar): the scan mode default
            // is turbo/fast on existing installs too. Gateway speed
            // ranking is untouched here — only the scan mode moves. The flag is set in the same edit, so
            // a later manual scan-mode choice is kept and never
            // overridden by an update again.
            prefs.edit()
                .putBoolean(KEY_TURBO_SCAN_DEFAULT_MIGRATION, true)
                .putString(KEY_SCAN_MODE, PowCoreConfig.SCAN_TURBO)
                .apply()
        }
        if (!prefs.getBoolean(KEY_FAST_RANKING_DEFAULT_MIGRATION, false)) {
            // One-time (24 Dec 2026, Heydar): the ranking default
            // is Fast on existing installs too, not only fresh
            // ones. The minimum speed value is unchanged. The flag
            // is set in the same edit, so a later manual ranking
            // choice is kept and never overridden again.
            prefs.edit()
                .putBoolean(KEY_FAST_RANKING_DEFAULT_MIGRATION, true)
                .putString(
                    KEY_GATEWAY_SPEED_RANKING,
                    PowEngineSettings.GATEWAY_SPEED_FAST,
                )
                .apply()
        }
        if (!prefs.getBoolean(KEY_DEFAULTS_20261225_MIGRATION, false)) {
            // One-time (25 Dec 2026, Heydar): defaults on existing
            // installs too — ranking Fast, STUN opener Always STUN
            // (H3 attempts only), carrier Auto, scan Fast/turbo.
            // Flag in the same edit: later manual choices persist.
            prefs.edit()
                .putBoolean(KEY_DEFAULTS_20261225_MIGRATION, true)
                .putString(
                    KEY_GATEWAY_SPEED_RANKING,
                    PowEngineSettings.GATEWAY_SPEED_FAST,
                )
                .putString(KEY_MASQUE_OPENER, PowEngineSettings.OPENER_STUN)
                .putString(KEY_CARRIER_CHOICE, PowCoreConfig.CHOICE_AUTO)
                .putString(KEY_SCAN_MODE, PowCoreConfig.SCAN_TURBO)
                .apply()
        }
        // The real-verification toggle is gone: TLS + real-data
        // verification always runs at the app layer and the chosen
        // scan mode is never overridden, so the stored key is dead.
        if (prefs.contains(KEY_CARRIER_REAL_VERIFY)) {
            prefs.edit().remove(KEY_CARRIER_REAL_VERIFY).apply()
        }
        if (!prefs.contains(KEY_MASQUE_H2_SNI)) {
            prefs.edit().putString(KEY_MASQUE_H2_SNI, PowEngineSettings.MASQUE_SNI_AUTO).apply()
        }
        if (!prefs.getBoolean(KEY_MASQUE_SNI_AUTO_MIGRATION, false)) {
            // One-time: the old default was the single chatgpt.com SNI. Move
            // exactly that stored value to "auto" (the core then tries
            // chatgpt.com first, then the other Cloudflare-fronted names).
            // A name picked by hand afterwards is left alone, because this
            // flag is already set by then.
            val edit = prefs.edit().putBoolean(KEY_MASQUE_SNI_AUTO_MIGRATION, true)
            if (prefs.getString(KEY_MASQUE_H2_SNI, null) == PowEngineSettings.MASQUE_SNI_CHATGPT) {
                edit.putString(KEY_MASQUE_H2_SNI, PowEngineSettings.MASQUE_SNI_AUTO)
            }
            edit.apply()
        }
        // Official Aether core: physically drop the stored keys of every
        // removed feature (Riseup/VPN Gate exits,
        // gateway ranking, parallel carriers, data-check/keepalive,
        // OOB/ECH key fetch, ghost/quality/flip/idle, startup speed
        // test). Values that need a replacement (exit mode, carrier
        // choice) are migrated in PowEngineSettings.validated().
        if (!prefs.getBoolean(KEY_REMOVED_FEATURES_CLEANUP, false)) {
            val edit = prefs.edit().putBoolean(KEY_REMOVED_FEATURES_CLEANUP, true)
            REMOVED_KEYS.forEach { edit.remove(it) }
            edit.apply()
        }
        if (!prefs.getBoolean(KEY_H2_QUALITY_MIGRATION, false)) {
            prefs.edit()
                .putBoolean(KEY_H2_FRAGMENT, false)
                .putBoolean(KEY_H2_QUALITY_MIGRATION, true)
                .apply()
        }
        if (!prefs.contains(KEY_LINK_RECIPE)) {
            val recipe = when (prefs.getString(KEY_OUTER, PowCoreConfig.OUTER_AUTO)) {
                "masque" -> PowCoreConfig.RECIPE_MASQUE_H3
                // Removed WireGuard/WoW outer transports land on Auto.
                "wireguard", "gool" -> PowCoreConfig.RECIPE_AUTO
                else -> PowCoreConfig.RECIPE_MASQUE_H2
            }
            prefs.edit().putString(KEY_LINK_RECIPE, recipe).apply()
        }
        if (!prefs.getBoolean(KEY_MASQUE_H2_DEFAULT_MIGRATION, false)) {
            // One-time: everyone still on Automatic moves to MASQUE HTTP/2.
            // A recipe the user picked by hand is left alone.
            val current = prefs.getString(KEY_LINK_RECIPE, PowCoreConfig.RECIPE_AUTO)
            val edit = prefs.edit().putBoolean(KEY_MASQUE_H2_DEFAULT_MIGRATION, true)
            if (current.isNullOrBlank() || current == PowCoreConfig.RECIPE_AUTO) {
                edit.putString(KEY_LINK_RECIPE, PowCoreConfig.RECIPE_MASQUE_H2)
            }
            edit.apply()
        }
        if (!prefs.getBoolean(KEY_CONNECT_FIRST_MIGRATION, false)) {
            // Previous connects recorded last-good WARP/WoW after MASQUE and
            // WireGuard were killed mid-scan. Auto then always started there.
            PowNetworkScoreboard.clearAll(prefs)
            prefs.edit()
                .remove(KEY_OUTER_PROTOCOL)
                .putBoolean(KEY_CONNECT_FIRST_MIGRATION, true)
                .apply()
            runCatching { PowCoreConfig.lastconnPath(appContext).takeIf { it.isFile }?.delete() }
            runCatching { PowCoreConfig.goolLastconnPath(appContext).takeIf { it.isFile }?.delete() }
        }
    }

    private val mutableSettings = MutableStateFlow(read())
    val settings: StateFlow<PowEngineSettings> = mutableSettings.asStateFlow()

    init {
        AppLogRepository.powLogcatMirror = mutableSettings.value.logcatMirror
    }
    private val mutableLastConnect = MutableStateFlow(readLastConnect())
    internal val lastConnect: StateFlow<PowLastConnect> = mutableLastConnect.asStateFlow()

    fun snapshot(): PowEngineSettings = mutableSettings.value

    fun save(settings: PowEngineSettings): PowEngineSettings {
        val validated = settings.validated()
        prefs.edit()
            .putString(KEY_EXIT_COUNTRY, validated.exitCountryCode)
            .putString(KEY_OUTER, validated.outerTransport)
            .putString(KEY_OBFUSCATION, validated.obfuscationProfile)
            .putBoolean(KEY_H2_FRAGMENT, validated.h2Fragmentation)
            .putString(KEY_SCAN_MODE, validated.scanMode)
            .putBoolean(KEY_OPTIMIZED_MODE, validated.optimizedMode)
            .putString(KEY_LINK_RECIPE, validated.linkRecipe)
            .putString(KEY_CARRIER_CHOICE, validated.carrierChoice)
            .putBoolean(KEY_CHAIN_PSIPHON, validated.chainPsiphon)
            .putString(KEY_EXIT_MODE, validated.exitMode)
            .putBoolean(KEY_PSIPHON_POOL, validated.psiphonTunnelPool)
            .putBoolean(KEY_QUIC_TUNED, validated.quicTuned)
            .putString(KEY_H2_FRAGMENT_MODE, validated.h2FragmentMode)
            .putBoolean(KEY_LOGCAT_MIRROR, validated.logcatMirror)
            .putString(KEY_PSIPHON_STRATEGY, validated.psiphonStrategy)
            .putBoolean(KEY_PSIPHON_FALLBACK, validated.psiphonFallback)
            .putString(KEY_H2_OBFUSCATION, validated.h2Obfuscation)
            .putInt(KEY_TUN_MTU, validated.tunMtu)
            .putBoolean(KEY_SOCKET_PROTECT, validated.socketProtectEnabled)
            .putString(KEY_H2_FINGERPRINT, validated.h2Fingerprint)
            .putString(KEY_MASQUE_IP_VERSION, validated.masqueIpVersion)
            .putString(KEY_MASQUE_H2_SNI, validated.masqueH2Sni)
            .putString(KEY_MASQUE_CARRIER_MODE, validated.masqueCarrierMode)
            .putBoolean(KEY_CHAIN_EXIT_BEHIND_WARP, validated.chainExitBehindWarp)
            .putInt(KEY_TUN_TCP_BUFFER_KB, validated.tunTcpBufferKb)
            .putString(KEY_GATEWAY_SPEED_RANKING, validated.gatewaySpeedRankingMode)
            .putInt(KEY_GATEWAY_SPEED_MIN_KBPS, validated.gatewaySpeedMinKbps)
            .putString(KEY_MASQUE_OPENER, validated.masqueOpenerMode)
            .putString(KEY_GOOL_EXIT, validated.goolExitMode)
            .putString(KEY_HANDSHAKE_EXIT, validated.handshakeExitMode)
            .putString(KEY_WEAK_LINK, validated.weakLinkMode)
            .apply()
        AppLogRepository.powLogcatMirror = validated.logcatMirror
        mutableSettings.value = validated
        return validated
    }

    // Level B: per-network scoreboard — try netKey first, fallback to global.
    // MASQUE is the only outer protocol of the official core; a remembered
    // WireGuard/WoW value from an old build is ignored, never dialled.
    fun rememberedOuterProtocol(): String? {
        val netKey = PowNetworkScoreboard.networkKey(appContext)
        PowNetworkScoreboard.loadOuter(prefs, netKey)
            ?.takeIf { it == "masque" }
            ?.let { return it }
        return prefs.getString(KEY_OUTER_PROTOCOL, null)?.trim()?.lowercase()
            ?.takeIf { it == "masque" }
    }

    fun saveOuterProtocol(protocol: String) {
        val clean = protocol.trim().lowercase()
        if (clean != "masque") return
        prefs.edit().putString(KEY_OUTER_PROTOCOL, clean).apply()
        PowNetworkScoreboard.saveOuter(prefs, PowNetworkScoreboard.networkKey(appContext), clean)
    }

    fun rememberedStrategyIndex(shape: String, ladderSize: Int): Int {
        val netKey = PowNetworkScoreboard.networkKey(appContext)
        PowNetworkScoreboard.loadStrategy(prefs, netKey, shape, ladderSize)?.let { return it }
        val storedShape = prefs.getString(KEY_STRATEGY_SHAPE, null)
        if (storedShape != shape) {
            prefs.edit().remove(KEY_STRATEGY_INDEX).putString(KEY_STRATEGY_SHAPE, shape).apply()
            return 0
        }
        return prefs.getInt(KEY_STRATEGY_INDEX, 0).coerceIn(0, (ladderSize - 1).coerceAtLeast(0))
    }

    fun saveStrategyWinner(index: Int, shape: String) {
        prefs.edit().putInt(KEY_STRATEGY_INDEX, index).putString(KEY_STRATEGY_SHAPE, shape).apply()
        PowNetworkScoreboard.saveStrategy(prefs, PowNetworkScoreboard.networkKey(appContext), index, shape)
    }

    fun saveStrategyWinnerWithRtt(index: Int, shape: String, rttMs: Long) {
        saveStrategyWinner(index, shape)
        if (rttMs > 0) PowNetworkScoreboard.saveStrategy(prefs, PowNetworkScoreboard.networkKey(appContext), index, shape, rttMs)
    }

    fun saveStrategyRtt(strategy: String, rttMs: Long) {
        PowNetworkScoreboard.saveStrategyRtt(prefs, PowNetworkScoreboard.networkKey(appContext), strategy, rttMs)
    }

    fun strategyRtts(strategies: List<String>): Map<String, Long> =
        PowNetworkScoreboard.loadStrategyRtts(prefs, PowNetworkScoreboard.networkKey(appContext), strategies)

    fun rememberedRegion(): String? =
        PowNetworkScoreboard.loadRegion(prefs, PowNetworkScoreboard.networkKey(appContext))

    fun saveRegion(region: String) {
        PowNetworkScoreboard.saveRegion(prefs, PowNetworkScoreboard.networkKey(appContext), region)
    }

    fun availableRegions(): List<String> =
        prefs.getString(KEY_AVAILABLE_REGIONS, "")
            .orEmpty()
            .split(',')
            .map { it.trim().uppercase(Locale.US) }
            .filter(PowRegions::isCode)

    fun rememberAvailableRegions(codes: List<String>) {
        val clean = codes.map { it.trim().uppercase(Locale.US) }.filter(PowRegions::isCode).distinct().sorted()
        if (clean.isEmpty()) return
        prefs.edit().putString(KEY_AVAILABLE_REGIONS, clean.joinToString(",")).apply()
    }

    internal fun saveLastConnect(
        protocol: String,
        transport: String,
        ip: String,
        throughPsiphon: Boolean,
        exitMode: String = "",
    ) {
        // Removed carriers/exits never record again: WireGuard/WoW land
        // on MASQUE, Riseup/VPN Gate on the Psiphon chain.
        val clean = when (protocol.trim().lowercase()) {
            "wireguard", "gool" -> "masque"
            else -> protocol.trim().lowercase()
        }
        if (clean.isEmpty()) return
        val cleanExitMode = when (exitMode.trim().lowercase()) {
            "riseup", "vpngate" -> PowEngineSettings.EXIT_CHAIN
            else -> exitMode.trim().lowercase()
        }
        val paths = learnedPaths()
        val peer = if (clean == "psiphon") "" else paths.masqueLastPeer.orEmpty()
        prefs.edit()
            .putString(KEY_LAST_PROTOCOL, clean)
            .putString(KEY_LAST_TRANSPORT, transport.trim().lowercase())
            .putString(KEY_LAST_IP, ip.trim().lowercase())
            .putBoolean(KEY_LAST_PSIPHON, throughPsiphon)
            .putString(KEY_LAST_EXIT_MODE, cleanExitMode)
            .putString(KEY_LAST_PEER, peer)
            .apply()
        mutableLastConnect.value = PowLastConnect(
            clean,
            transport.trim().lowercase(),
            ip.trim().lowercase(),
            peer,
            cleanExitMode,
            throughPsiphon,
        )
    }

    internal fun learnedPaths(): PowLearnedPathSnapshot = PowPathMemory.snapshot(appContext, prefs)

    internal fun forgetLearnedPaths(): Int = PowPathMemory.forget(appContext, prefs)

    private fun read(): PowEngineSettings = PowEngineSettings(
        exitCountryCode = prefs.getString(KEY_EXIT_COUNTRY, "").orEmpty(),
        outerTransport = prefs.getString(KEY_OUTER, PowCoreConfig.OUTER_AUTO).orEmpty(),
        obfuscationProfile = prefs.getString(KEY_OBFUSCATION, "balanced").orEmpty(),
        h2Fragmentation = prefs.getBoolean(KEY_H2_FRAGMENT, false),
        scanMode = prefs.getString(KEY_SCAN_MODE, PowCoreConfig.SCAN_TURBO).orEmpty(),
        optimizedMode = prefs.getBoolean(KEY_OPTIMIZED_MODE, true),
        linkRecipe = prefs.getString(KEY_LINK_RECIPE, PowCoreConfig.RECIPE_MASQUE_H2).orEmpty(),
        carrierChoice = prefs.getString(KEY_CARRIER_CHOICE, "").orEmpty(),
        chainPsiphon = prefs.getBoolean(KEY_CHAIN_PSIPHON, true),
        // Migration: no exit_mode yet -> derive from the old chain/WARP boolean.
        exitMode = prefs.getString(KEY_EXIT_MODE, null)
            ?: if (prefs.getBoolean(KEY_CHAIN_PSIPHON, true)) PowEngineSettings.EXIT_CHAIN else PowEngineSettings.EXIT_WARP,
        psiphonTunnelPool = prefs.getBoolean(KEY_PSIPHON_POOL, false),
        quicTuned = prefs.getBoolean(KEY_QUIC_TUNED, false),
        logcatMirror = prefs.getBoolean(KEY_LOGCAT_MIRROR, true),
        psiphonStrategy = prefs.getString(KEY_PSIPHON_STRATEGY, "auto").orEmpty(),
        psiphonFallback = prefs.getBoolean(KEY_PSIPHON_FALLBACK, true),
        h2Obfuscation = prefs.getString(KEY_H2_OBFUSCATION, PowEngineSettings.H2_OBFS_UNCHANGED).orEmpty(),
        tunMtu = prefs.getInt(KEY_TUN_MTU, PowEngineSettings.TUN_MTU_DEFAULT),
        h2FragmentMode = prefs.getString(KEY_H2_FRAGMENT_MODE, PowEngineSettings.H2_FRAG_AUTO).orEmpty(),
        socketProtectEnabled = prefs.getBoolean(KEY_SOCKET_PROTECT, true),
        h2Fingerprint = prefs.getString(KEY_H2_FINGERPRINT, PowEngineSettings.H2_FP_DEFAULT).orEmpty(),
        masqueIpVersion = prefs.getString(KEY_MASQUE_IP_VERSION, PowEngineSettings.MASQUE_IP_AUTO).orEmpty(),
        masqueH2Sni = prefs.getString(KEY_MASQUE_H2_SNI, PowEngineSettings.MASQUE_SNI_AUTO).orEmpty(),
        masqueCarrierMode = prefs.getString(KEY_MASQUE_CARRIER_MODE, PowEngineSettings.CARRIER_AUTO).orEmpty(),
        chainExitBehindWarp = prefs.getBoolean(KEY_CHAIN_EXIT_BEHIND_WARP, false),
        // Missing key stays on the low default buffer.
        tunTcpBufferKb = prefs.getInt(KEY_TUN_TCP_BUFFER_KB, PowEngineSettings.TUN_TCP_BUFFER_DEFAULT_KB),
        gatewaySpeedRankingMode = prefs.getString(
            KEY_GATEWAY_SPEED_RANKING, PowEngineSettings.GATEWAY_SPEED_FAST,
        ).orEmpty(),
        gatewaySpeedMinKbps = prefs.getInt(
            KEY_GATEWAY_SPEED_MIN_KBPS, PowEngineSettings.GATEWAY_SPEED_MIN_DEFAULT_KBPS,
        ),
        masqueOpenerMode = readOpenerMode(),
        goolExitMode = prefs.getString(KEY_GOOL_EXIT, PowEngineSettings.GOOL_AUTO).orEmpty(),
        handshakeExitMode = prefs.getString(KEY_HANDSHAKE_EXIT, PowEngineSettings.HANDSHAKE_OFF).orEmpty(),
        weakLinkMode = prefs.getString(KEY_WEAK_LINK, PowEngineSettings.WEAK_LINK_AUTO).orEmpty(),
    ).validated()

    /**
     * The opener key is the revived pre-migration STUN key. It used to be
     * a Boolean (on = our own STUN opener, off by default); now it stores
     * the official core mode string. A stored true migrates to "stun";
     * false or absent lands on the new default "auto" (the core then
     * tries with and without STUN), never silently on "off".
     */
    private fun readOpenerMode(): String = when (val raw = prefs.all[KEY_MASQUE_OPENER]) {
        is String -> raw
        is Boolean -> PowEngineSettings.OPENER_STUN
        else -> PowEngineSettings.OPENER_STUN
    }

    private fun readLastConnect(): PowLastConnect {
        // Records from before the official core may name a removed
        // carrier/exit; show their migrated replacement, never the dead
        // feature (WireGuard/WoW -> MASQUE, H3-over-H2 -> H3,
        // Riseup/VPN Gate -> Psiphon chain).
        val stored = prefs.getString(KEY_LAST_PROTOCOL, null)?.trim()?.lowercase().orEmpty()
        val protocol = when (stored) {
            "wireguard", "gool" -> "masque"
            else -> stored
        }
        if (protocol.isNotEmpty()) {
            val transport = prefs.getString(KEY_LAST_TRANSPORT, "").orEmpty()
                .trim().lowercase()
            val exitMode = prefs.getString(KEY_LAST_EXIT_MODE, "").orEmpty()
                .trim().lowercase()
            return PowLastConnect(
                protocol = protocol,
                transport = if (transport == PowCoreConfig.NATIVE_H3_OVER_H2) "h3" else transport,
                ip = prefs.getString(KEY_LAST_IP, "").orEmpty(),
                peer = prefs.getString(KEY_LAST_PEER, "").orEmpty(),
                exitMode = when (exitMode) {
                    "riseup", "vpngate" -> PowEngineSettings.EXIT_CHAIN
                    else -> exitMode
                },
                throughPsiphon = prefs.getBoolean(KEY_LAST_PSIPHON, true),
            )
        }
        val outer = prefs.getString(KEY_OUTER_PROTOCOL, null)?.trim()?.lowercase().orEmpty()
        if (outer != "masque") return PowLastConnect()
        val paths = learnedPaths()
        return PowLastConnect(
            protocol = outer,
            peer = paths.masqueLastPeer.orEmpty(),
            throughPsiphon = true,
        )
    }

    companion object {
        private const val PREFS = "yosra_pow_engine_v1"
        private const val KEY_EXIT_COUNTRY = "exit_country"
        private const val KEY_OUTER = "outer_transport"
        private const val KEY_OBFUSCATION = "obfuscation_profile"
        private const val KEY_H2_FRAGMENT = "h2_fragmentation"
        private const val KEY_SCAN_MODE = "scan_mode"
        private const val KEY_OPTIMIZED_MODE = "optimized_mode"
        private const val KEY_LINK_RECIPE = "link_recipe"
        private const val KEY_CARRIER_CHOICE = "carrier_choice"
        private const val KEY_CHAIN_PSIPHON = "chain_psiphon"
        private const val KEY_EXIT_MODE = "exit_mode"
        private const val KEY_PSIPHON_POOL = "psiphon_tunnel_pool"
        private const val KEY_QUIC_TUNED = "quic_tuned"
        private const val KEY_LOGCAT_MIRROR = "adv_logcat_mirror"
        private const val KEY_PSIPHON_STRATEGY = "psiphon_connection_strategy"
        private const val KEY_PSIPHON_FALLBACK = "psiphon_fallback"
        private const val KEY_H2_OBFUSCATION = "adv_h2_obfuscation"
        private const val KEY_TUN_MTU = "adv_tun_mtu"
        private const val KEY_H2_FRAGMENT_MODE = "adv_h2_fragment_mode"
        private const val KEY_SOCKET_PROTECT = "socket_protect_enabled"
        private const val KEY_H2_FINGERPRINT = "adv_h2_fingerprint"
        private const val KEY_MASQUE_IP_VERSION = "adv_masque_ip_version"
        private const val KEY_MASQUE_H2_SNI = "adv_masque_h2_sni"
        private const val KEY_MASQUE_SNI_AUTO_MIGRATION = "masque_sni_auto_v1"
        private const val KEY_MASQUE_CARRIER_MODE = "adv_masque_carrier_mode"
        private const val KEY_CHAIN_EXIT_BEHIND_WARP = "adv_chain_exit_behind_warp"
        private const val KEY_TUN_TCP_BUFFER_KB = "adv_tun_tcp_buffer_kb"
        private const val KEY_GATEWAY_SPEED_RANKING = "adv_gateway_speed_ranking"
        private const val KEY_GATEWAY_SPEED_MIN_KBPS = "adv_gateway_speed_min_kbps"
        // Revived pre-migration STUN key, now the official opener mode.
        private const val KEY_MASQUE_OPENER = "adv_masque_stun_opener"
        private const val KEY_GOOL_EXIT = "adv_gool_exit"
        private const val KEY_HANDSHAKE_EXIT = "adv_handshake_via"
        private const val KEY_WEAK_LINK = "adv_weak_link_mode"
        private const val KEY_CARRIER_REAL_VERIFY = "adv_carrier_real_verify"
        private const val KEY_DEFAULTS_V2_MIGRATION = "defaults_v2_20261223"
        private const val KEY_TURBO_SCAN_DEFAULT_MIGRATION = "turbo_scan_default_20261223"
        private const val KEY_FAST_RANKING_DEFAULT_MIGRATION = "fast_ranking_default_20261224"
        private const val KEY_DEFAULTS_20261225_MIGRATION = "defaults_20261225"
        private const val KEY_GOOL_CARRIER_MIGRATION = "gool_carrier_v1"
        private const val KEY_LAST_PROTOCOL = "last_connect_protocol"
        private const val KEY_LAST_TRANSPORT = "last_connect_transport"
        private const val KEY_LAST_IP = "last_connect_ip"
        private const val KEY_LAST_PSIPHON = "last_connect_psiphon"
        private const val KEY_LAST_EXIT_MODE = "last_connect_exit_mode"
        private const val KEY_LAST_PEER = "last_connect_peer"
        private const val KEY_H2_QUALITY_MIGRATION = "h2_fragment_off_for_quality"
        private const val KEY_REMOVED_FEATURES_CLEANUP = "removed_features_cleanup_v1"

        /** Stored keys of removed features, deleted once by the init cleanup. */
        private val REMOVED_KEYS = listOf(
            "riseup_country", "gate_country", "gate_cache_hours",
            "direct_exit_to_eow_v1", "key_fetch",
            "adv_always_on_v1", "adv_ghost_handover",
            "adv_h2_large_windows", "adv_h2_socket_tuning", "adv_h2_speed_pick",
            "adv_startup_speed_test", "adv_masque_data_check",
            "adv_masque_validate_secs", "adv_h2_keepalive_secs",
            "adv_h2_keepalive_timeout_secs", "adv_carrier_flip",
            "adv_idle_bridge_check",
            "adv_gateway_throughput_ranking", "adv_parallel_masque_carriers",
            "adv_h2_oob_fallback", "saved_ips_only", "firewall_profile",
        )
        private const val KEY_CONNECT_FIRST_MIGRATION = "connect_first_outer_v1"
        private const val KEY_MASQUE_H2_DEFAULT_MIGRATION = "masque_h2_default_v1"
        private const val KEY_OUTER_PROTOCOL = "outer_protocol"
        private const val KEY_STRATEGY_INDEX = "psiphon_winning_strategy_chained"
        private const val KEY_STRATEGY_SHAPE = "psiphon_winning_strategy_chained_shape"
        private const val KEY_AVAILABLE_REGIONS = "psiphon_available_regions"

        @Volatile private var instance: PowEngineStore? = null

        fun get(context: Context): PowEngineStore = instance ?: synchronized(this) {
            instance ?: PowEngineStore(context.applicationContext).also { instance = it }
        }
    }
}
