package com.yosra.vpn.engine.pow

import android.content.Context
import org.json.JSONObject
import java.io.File

object PowCoreConfig {
    const val SOCKS_PORT = 1819
    const val TUN_SOCKS_PORT = 1818
    const val CHAIN_SOCKS_PORT = 1820
    // Psiphon tunnel 2 ("two tunnels at once"); 1821/1822 belong to the ghost handover.
    const val SIDECAR_SOCKS_PORT = 1823
    const val PARALLEL_CARRIER_COUNT = 3
    const val OUTER_AUTO = "auto"
    const val DISCOVERY_CACHE = "cache"
    const val DISCOVERY_FRESH = "fresh"
    internal const val NATIVE_H3_EXPERIMENTAL = "h3-experimental"
    internal const val NATIVE_H3_OVER_H2 = "h3-over-h2"
    internal const val H3_NEW_METHOD_LABEL = "H3 New Method"
    const val SCAN_TURBO = "turbo"
    const val SCAN_BALANCED = "balanced"
    const val SCAN_THOROUGH = "thorough"

    /** MASQUE first: MCI advanced filtering drops UDP (WireGuard and classic WoW) before the handshake. */
    val OUTER_LADDER = listOf("masque", "gool", "wireguard")
    val SCAN_MODES = listOf(SCAN_TURBO, SCAN_BALANCED, SCAN_THOROUGH)

    fun normalizeScanMode(raw: String?): String {
        val value = raw?.trim()?.lowercase().orEmpty()
        return when (value) {
            "fast", SCAN_TURBO -> SCAN_TURBO
            "deep", SCAN_THOROUGH -> SCAN_THOROUGH
            SCAN_BALANCED -> SCAN_BALANCED
            else -> SCAN_BALANCED
        }
    }

    fun identityPath(context: Context): File = File(context.filesDir, "yosra-pow.toml")

    /** Separate outer identity for H3-over-H2; never share inner IPs. */
    fun h3CarrierIdentityPath(context: Context): File =
        File(context.filesDir, "yosra-pow-h3-carrier.toml")

    fun masqueCachePath(context: Context): File = File(context.filesDir, "yosra-pow-masque-cache.json")

    fun lastconnPath(context: Context): File = File(context.filesDir, "yosra-pow-lastconn.toml")

    fun goolLastconnPath(context: Context): File = File(context.filesDir, "yosra-pow-gool-lastconn.toml")

    fun pathMemoryFiles(context: Context): List<File> = listOf(
        masqueCachePath(context),
        lastconnPath(context),
        goolLastconnPath(context),
        // Saved clean H2 peers are tried BEFORE any scan and each verify can
        // burn 6-8s. Leaving them after MASQUE/SIM death makes turbo retune
        // spend its whole budget on 400/timeout edges and never raise outer.
        cleanH2File(context),
    )

    fun expireStalePathMemory(context: Context, nowMs: Long = System.currentTimeMillis()): Int =
        pathMemoryFiles(context).count { PowQualityPolicy.expireFileIfStale(it, nowMs) }

    fun forgetPathMemory(context: Context): Int =
        pathMemoryFiles(context).count { file -> file.isFile && file.delete() }

    fun cleanH2File(context: Context): File = File(context.filesDir, "yosra-pow-clean-h2.json")

    fun cleanH2Peers(context: Context): List<String> {
        val file = cleanH2File(context)
        if (!file.isFile) return emptyList()
        val text = runCatching { file.readText() }.getOrDefault("")
        val body = text.substringAfter("\"peers\"").substringAfter("[").substringBefore("]")
        return body.split(',')
            .map { it.trim().trim('"') }
            .filter { it.contains('.') || it.contains(':') }
    }

    fun chainOuterJson(
        context: Context,
        protocol: String,
        settings: PowEngineSettings,
        discovery: String = DISCOVERY_CACHE,
        scanMode: String = PowCoreConfig.SCAN_BALANCED,
        deepScanContinuation: Boolean = true,
    ): String = JSONObject().apply {
        put("config_path", identityPath(context).absolutePath)
        put("protocol", protocol)
        put("listen", "127.0.0.1:$CHAIN_SOCKS_PORT")
        put("scan_mode", scanMode)
        // Every carrier mode continues into wider scan waves in the same
        // attempt; only short retune/ghost probes turn this off. Auto
        // (H3 first, H2 fallback) is marked so a manual H3 pin stays H3.
        put("deep_scan_continuation", deepScanContinuation)
        put("masque_auto_carrier", outerPlan(settings).autoCarrier)
        val plan = outerPlan(settings)
        put("ip_scan", ipScanFor(settings, plan, protocol))
        put("ip_scan_strict", ipScanStrict(settings, protocol))
        put("endpoint_cache_path", masqueCachePath(context).absolutePath)
        // Saved IPs are always tried first; if none answers the scan
        // continues to other addresses (no saved-only mode).
        put("endpoint_discovery", discovery)
        put("masque_transport", when {
            protocol != "masque" -> "h3"
            settings.validated().carrierChoice == CHOICE_MASQUE_H3_EXPERIMENTAL -> NATIVE_H3_EXPERIMENTAL
            else -> plan.masqueTransport
        })
        if (protocol == "masque" && plan.masqueTransport == NATIVE_H3_OVER_H2) {
            put("h2_carrier_config", h3CarrierIdentityPath(context).absolutePath)
        }
        if (protocol == "masque" && plan.masqueTransport == "h2") {
            put("masque_data_check", settings.validated().masqueDataCheck)
        put("masque_validate_secs", settings.validated().masqueValidateSecs)
        put("h2_keepalive_secs", settings.validated().h2KeepaliveSecs)
        put("h2_keepalive_timeout_secs", settings.validated().h2KeepaliveTimeoutSecs)
        put("pow_h2_sni", settings.validated().masqueH2Sni)
        }
        // STUN opener (default off): always sent explicitly, for every
        // protocol, so the core's switch matches the setting exactly; the
        // core only acts on it for MASQUE HTTP/3 dials.
        put("masque_stun_opener", settings.validated().masqueStunOpener)
        put("gateway_throughput_ranking", settings.validated().gatewayThroughputRanking)
        put("parallel_masque_carriers", settings.validated().parallelMasqueCarriers)
        put("parallel_carrier_count", PARALLEL_CARRIER_COUNT)
        put("obfuscation_profile", obfuscationFor(settings, protocol, plan))
        put("retry_obfuscation_profiles", true)
        put("tls_curve_preset", "chrome")
        put("wireguard_data_check", true)
        put("log_level", "info")
        put("perf_profile", "high")
        put("h2_fragmentation", h2FragmentEffective(context, settings, protocol, plan))
        put("quic_tuned", settings.quicTuned)
        put("h2_large_windows", settings.h2LargeWindows)
        // MASQUE H2 data-plane check + keepalive tuning (core env vars,
        // set from these in apply_runtime_options).
        put("h2_socket_tuning", settings.h2SocketTuning)
        put("h2_speed_pick", settings.h2SpeedPick)
        put("h2_fingerprint", settings.validated().h2Fingerprint)
        put("api_camo", settings.keyFetch)
        put("gateway", false)
    }.toString()

    /**
     * The user's IP setting applies to every carrier whose plan takes it
     * (MASQUE, WireGuard, WARP-in-WARP). WoW/WireGuard plans already put the
     * chosen family in ipMode; marking it strict lets the core log the
     * requested family and apply the documented no-IPv6-route IPv4 fallback
     * instead of instant-failing a v6-only scan.
     */
    fun ipScanFor(settings: PowEngineSettings, plan: PowOuterPlan, protocol: String): String =
        if (ipScanStrict(settings, protocol)) settings.validated().masqueIpVersion else plan.ipFor(protocol)

    fun ipScanStrict(settings: PowEngineSettings, protocol: String): Boolean =
        protocol in setOf("masque", "wireguard", "gool") &&
            settings.validated().masqueIpVersion != PowEngineSettings.MASQUE_IP_AUTO

    /** H2 fragment: On/Off are the user's; Auto = recipe default OR the adaptive DPI flag. MASQUE h2 only. */
    fun h2FragmentEffective(context: Context, settings: PowEngineSettings, protocol: String, plan: PowOuterPlan): Boolean {
        val h2 = protocol == "masque" && plan.masqueTransport == "h2"
        val adaptive = PowAdaptiveObfuscation.adaptiveOn(context)
        val effective = h2 && when (settings.h2FragmentMode) {
            PowEngineSettings.H2_FRAG_ON -> true
            PowEngineSettings.H2_FRAG_OFF -> false
            else -> plan.fragment || adaptive
        }
        if (protocol == "masque") PowLiveExit.updatePath { it.copy(h2Fragment = effective) }
        if (protocol == "masque") {
            com.yosra.vpn.logging.AppLogRepository.info(
                com.yosra.vpn.logging.LogSource.POW,
                "H2 fragment: mode=${settings.h2FragmentMode} effective=$effective" +
                    " (recipe=${plan.fragment} adaptive=$adaptive transport=${plan.masqueTransport})",
            )
        }
        return effective
    }

    /** MASQUE over HTTP/2 already hides inside TLS; the user may lighten the extra obfuscation. */
    fun obfuscationFor(settings: PowEngineSettings, protocol: String, plan: PowOuterPlan): String {
        val h2 = protocol == "masque" && plan.masqueTransport == "h2"
        val override = settings.h2Obfuscation.trim().lowercase()
        return if (h2 && override in PowEngineSettings.H2_OBFS_CHOICES && override != PowEngineSettings.H2_OBFS_UNCHANGED) {
            override
        } else {
            settings.obfuscationProfile
        }
    }

    fun outerLabel(protocol: String): String = when (protocol) {
        "masque" -> "MASQUE"
        "wireguard" -> "WireGuard"
        "gool" -> "WoW"
        else -> protocol.uppercase()
    }

    fun outerBudgetMs(
        protocol: String,
        retune: Boolean = false,
        scanMode: String = SCAN_BALANCED,
        recovery: Boolean = false,
    ): Long {
        // Recovery (hard failure) is a reconnect, not a quality retune:
        // it gets the same generous budget as a manual connect so the
        // deep scan waves (incl. port 8095) can actually run. The short
        // retune budget only covers known UDP/1701 gateways, which is
        // exactly what failed in Heydar's 21 Dec log while manual
        // reconnect found 162.159.198.2:8095 in 1s of scanning.
        if (retune && !recovery) {
            return when (protocol) {
                "masque" -> 14_000L
                "wireguard" -> 11_000L
                else -> 16_000L
            }
        }
        val scan = normalizeScanMode(scanMode)
        // Generous finite budgets: known/cached/clean failures continue
        // into wider scan waves in the same attempt for every carrier.
        // Turbo stays shortest, thorough longest. MASQUE covers quick
        // stages + wave 1 + wave 2 + tunnel startup; WireGuard covers
        // two obfuscation profiles; WoW covers outer scan + inner raise.
        val (masque, wireguard, gool) = when (scan) {
            SCAN_TURBO -> Triple(150_000L, 90_000L, 75_000L)
            SCAN_THOROUGH -> Triple(300_000L, 270_000L, 225_000L)
            else -> Triple(210_000L, 150_000L, 135_000L)
        }
        return when (protocol) {
            "masque" -> masque
            "wireguard" -> wireguard
            else -> gool
        }
    }

    fun candidates(settings: PowEngineSettings): List<String> {
        val mode = settings.outerTransport
        // Auto carrier selection is H3 first, then H2 fallback.
        val ladder = OUTER_LADDER
        return when {
            mode.isEmpty() || mode == OUTER_AUTO -> ladder
            ladder.contains(mode) || OUTER_LADDER.contains(mode) -> listOf(mode)
            else -> ladder
        }
    }



    const val RECIPE_AUTO = "auto"
    const val RECIPE_WARP_V6 = "warp-v6"
    const val RECIPE_WARP_ANY = "warp-any"
    const val RECIPE_WOW_V6 = "wow-v6"
    const val RECIPE_WOW_ANY = "wow-any"
    const val RECIPE_MASQUE_H2 = "masque-h2"
    const val RECIPE_MASQUE_H3 = "masque-h3"
    const val RECIPE_MASQUE_H3_EXPERIMENTAL = "masque-h3-experimental"
    const val RECIPE_MASQUE_H3_OVER_H2 = "masque-h3-over-h2"
    const val RECIPE_MASQUE_H2_SPLIT = "masque-h2-split"
    const val RECIPE_MASQUE_H2_SAVED = "masque-h2-saved"
    // Separate protocol/carrier choice.
    // MASQUE values reuse the old recipe ids; WireGuard/WoW are plain names.
    const val CHOICE_AUTO = "auto"
    const val CHOICE_MASQUE_H2 = RECIPE_MASQUE_H2
    const val CHOICE_MASQUE_H3 = RECIPE_MASQUE_H3
    const val CHOICE_MASQUE_H3_EXPERIMENTAL = RECIPE_MASQUE_H3_EXPERIMENTAL
    const val CHOICE_MASQUE_H3_OVER_H2 = RECIPE_MASQUE_H3_OVER_H2
    const val CHOICE_WIREGUARD = "wireguard"
    const val CHOICE_WOW = "wow"
    val CARRIER_CHOICES = setOf(
        CHOICE_AUTO, CHOICE_MASQUE_H2, CHOICE_MASQUE_H3,
        CHOICE_MASQUE_H3_EXPERIMENTAL, CHOICE_MASQUE_H3_OVER_H2,
        CHOICE_WIREGUARD, CHOICE_WOW,
    )

    val RECIPES = setOf(
        RECIPE_AUTO,
        RECIPE_WARP_V6,
        RECIPE_WARP_ANY,
        RECIPE_WOW_V6,
        RECIPE_WOW_ANY,
        RECIPE_MASQUE_H2,
        RECIPE_MASQUE_H3,
        RECIPE_MASQUE_H3_EXPERIMENTAL,
        RECIPE_MASQUE_H3_OVER_H2,
        RECIPE_MASQUE_H2_SPLIT,
        RECIPE_MASQUE_H2_SAVED,
    )

    const val KEY_AUTO = "auto"
    const val KEY_ECH = "ech"
    const val KEY_FRAGMENT = "fragment"
    const val KEY_EXTERNAL = "external"
    /** OOB desync only (Android: nottl first; no relay / ECH / split). */
    const val KEY_OOB = "oob"
    val KEY_FETCHES = setOf(KEY_AUTO, KEY_OOB, KEY_ECH, KEY_FRAGMENT, KEY_EXTERNAL)

    fun keyProtocols(recipe: String): List<String> = when (recipe) {
        RECIPE_WOW_V6, RECIPE_WOW_ANY -> listOf("wireguard", "gool")
        RECIPE_MASQUE_H2, RECIPE_MASQUE_H3, RECIPE_MASQUE_H3_EXPERIMENTAL,
        RECIPE_MASQUE_H2_SPLIT, RECIPE_MASQUE_H2_SAVED, RECIPE_MASQUE_H3_OVER_H2 -> listOf("masque")
        RECIPE_WARP_V6, RECIPE_WARP_ANY -> listOf("wireguard")
        else -> listOf("wireguard", "gool", "masque")
    }

    fun keyRequestJson(context: Context, settings: PowEngineSettings, protocol: String): String {
        val json = JSONObject(
            chainOuterJson(
                context,
                protocol,
                settings,
            ),
        )
        json.put("protocol", protocol)
        json.put("api_camo", settings.validated().keyFetch)
        return json.toString()
    }

    fun certRenewJson(context: Context, settings: PowEngineSettings): String {
        val json = JSONObject(keyRequestJson(context, settings, "masque"))
        json.put("renew_masque", true)
        return json.toString()
    }


    /**
     * Plan from the separate protocol/carrier choice. Auto: MASQUE HTTP/3
     * (the fastest mode) goes first, with the same scan and data-pass
     * check; HTTP/2 is tried only when H3 fails or carries nothing (see
     * PowConnectionCoordinator), with a flip on blackhole. A manual
     * choice fixes only the protocol/carrier; IP family, H2 fragment and
     * fragment lives in its own setting.
     */
    fun outerPlan(settings: PowEngineSettings): PowOuterPlan {
        val s = settings.validated()
        val ipChoice = s.masqueIpVersion.takeIf { it != PowEngineSettings.MASQUE_IP_AUTO }
        return when (s.carrierChoice) {
            CHOICE_WIREGUARD -> PowOuterPlan(
                listOf("wireguard"), ipChoice ?: "both", "h3", false, true, "WireGuard",
            )
            CHOICE_WOW -> PowOuterPlan(
                listOf("gool"), ipChoice ?: "both", "h3", false, true, "WARP-in-WARP",
            )
            CHOICE_MASQUE_H2 -> PowOuterPlan(
                listOf("masque"), "both", "h2", false, true, "MASQUE HTTP/2",
            )
            CHOICE_MASQUE_H3 -> PowOuterPlan(listOf("masque"), "v4", "h3", false, true, "MASQUE HTTP/3")
            CHOICE_MASQUE_H3_EXPERIMENTAL -> PowOuterPlan(
                listOf("masque"), "v4", "h3", false, true, "MASQUE HTTP/3 experimental",
            )
            CHOICE_MASQUE_H3_OVER_H2 -> PowOuterPlan(
                listOf("masque"), "v4", NATIVE_H3_OVER_H2, false, true, H3_NEW_METHOD_LABEL,
            )
            // Auto carrier: H3 first (fastest), unless a blackhole flip
            // rewrote the choice; the coordinator falls back to H2 when
            // H3 fails or carries nothing.
            else -> PowOuterPlan(
                listOf("masque"), "both", "h3", false, false,
                "MASQUE auto (H3 first, H2 fallback)",
                autoCarrier = true,
            )
        }
    }
}

class PowOuterPlan(
    val protocols: List<String>,
    val ipMode: String,
    val masqueTransport: String,
    val fragment: Boolean,
    val fixedOrder: Boolean,
    val summary: String,
    /** Auto carrier: H3 first, H2 fallback. */
    val autoCarrier: Boolean = false,
) {
    fun ipFor(protocol: String): String = when (ipMode) {
        "v6-warp" -> if (protocol == "wireguard" || protocol == "gool") "v6" else "v4"
        "v6", "v4", "both" -> ipMode
        else -> "v4"
    }
}
