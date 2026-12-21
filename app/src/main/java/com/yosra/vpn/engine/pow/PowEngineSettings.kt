package com.yosra.vpn.engine.pow

import com.yosra.vpn.engine.DEFAULT_MASQUE_SNI
import com.yosra.vpn.engine.normalizeSniHostname

data class PowEngineSettings(
    val exitCountryCode: String = "",
    val outerTransport: String = PowCoreConfig.OUTER_AUTO,
    val obfuscationProfile: String = "balanced",
    val h2Fragmentation: Boolean = true,
    val scanMode: String = PowCoreConfig.SCAN_BALANCED,
    val optimizedMode: Boolean = true,
    /** Legacy bundled profile; kept in sync from [carrierChoice] for old code paths. */
    val linkRecipe: String = PowCoreConfig.RECIPE_MASQUE_H2,
    /**
     * Separate protocol/carrier choice:
     * auto (H3 first, H2 fallback), masque-h2, masque-h3, masque-h3-over-h2,
     * masque-h3-experimental, wireguard, wow. Blank = not migrated yet;
     * validated() derives it from the legacy [linkRecipe].
     */
    val carrierChoice: String = "",
    val chainPsiphon: Boolean = true,
    /**
     * EoW (Exit over WARP) exit choice: chain = Psiphon over WARP (default),
     * riseup = RiseupVPN over WARP, vpngate = VPN Gate over WARP,
     * warp = WARP only (no exit), psiphon = Psiphon direct (no WARP leg).
     */
    val exitMode: String = EXIT_CHAIN,
    /** RiseupVPN exit country ("" = automatic); kept apart from the Psiphon country. */
    val riseupCountry: String = "",
    /** VPN Gate exit country ("" = automatic); kept apart from the Psiphon country. */
    val gateCountry: String = "",
    /** Hours a fetched VPN Gate relay list stays fresh (1 / 6 / 24). */
    val gateCacheHours: Int = GATE_CACHE_DEFAULT_HOURS,
    val keyFetch: String = PowCoreConfig.KEY_AUTO,
    val psiphonTunnelPool: Boolean = false,
    val quicTuned: Boolean = false,
    // Advanced settings (تنظیمات پیشرفته)
    val ghostHandover: Boolean = true,
    val logcatMirror: Boolean = true,
    val h2LargeWindows: Boolean = true,
    val h2SocketTuning: Boolean = true,
    val h2SpeedPick: Boolean = true,
    /** Optional real-download comparison, only before MASQUE H2 + Psiphon connects. */
    val psiphonStrategy: String = "auto",
    /** Manual method first, then the remaining methods if it fails (auto+H2: native, then A, F). */
    val psiphonFallback: Boolean = true,
    val startupSpeedTest: Boolean = false,
    val h2Obfuscation: String = H2_OBFS_UNCHANGED,
    val tunMtu: Int = TUN_MTU_DEFAULT,
    val h2FragmentMode: String = H2_FRAG_AUTO,
    /** When true, sockets call VpnService.protect (bypass tunnel). Off for emulator testing. */
    val socketProtectEnabled: Boolean = true,
    /** MASQUE HTTP/2 TLS ClientHello shape; "default" = the hello the core always sent. */
    val h2Fingerprint: String = H2_FP_DEFAULT,
    /** MASQUE IP family: "auto" = the recipe decides (old behaviour), else v4 / v6 / both. */
    val masqueIpVersion: String = MASQUE_IP_AUTO,
    /** "auto", one hostname, or a comma-separated hostname list (max [MASQUE_SNI_MAX]). */
    val masqueH2Sni: String = MASQUE_SNI_AUTO,
    /** Prove the MASQUE H2 data plane carries traffic before accepting a peer. */
    val masqueDataCheck: Boolean = true,
    /** Seconds the data-plane check may take (core default 10). */
    val masqueValidateSecs: Int = MASQUE_VALIDATE_DEFAULT_SECS,
    /** HTTP/2 PING keepalive interval in seconds (core default 15). */
    val h2KeepaliveSecs: Int = H2_KEEPALIVE_DEFAULT_SECS,
    /** Seconds to wait for the keepalive PONG before dropping the session (core default 20). */
    val h2KeepaliveTimeoutSecs: Int = H2_KEEPALIVE_TIMEOUT_DEFAULT_SECS,
    /**
     * Legacy MASQUE carrier pin (auto/h2/h3). The connection method
     * (linkRecipe) is now the single H2/H3 choice; a stored pin is migrated
     * into linkRecipe by validated() and this returns to auto.
     */
    val masqueCarrierMode: String = CARRIER_AUTO,
    /** In auto mode, flip H2<->H3 after repeated blackhole deaths. */
    val carrierFlipEnabled: Boolean = true,
    /** Prove the local tunnel with a real round trip while traffic is idle. */
    val idleBridgeCheck: Boolean = true,
    /**
     * Chained exit behind WARP: in Xray Auto mode, raise a WARP-only EoW
     * entry first and dial the Xray exit through it (dialerProxy), so the
     * carrier only sees the WARP leg. Off by default; applies next connect.
     */
    val chainExitBehindWarp: Boolean = false,
    /**
     * STUN opener: before the MASQUE HTTP/3 handshake, send two
     * ICE-check-shaped STUN binding requests from the QUIC socket to the
     * gateway, so the flow opens like WebRTC. Off by default; applies to
     * H3 scan probes, the real H3 connection, migration and idle resend.
     */
    val masqueStunOpener: Boolean = false,
    /** TUN TCP buffer in KiB; low default, user-raisable for high-RTT paths. */
    val tunTcpBufferKb: Int = TUN_TCP_BUFFER_DEFAULT_KB,
    /** Rank 2-3 healthy MASQUE gateways by a short download sample (existing startup probe, extended). On by default. */
    val gatewayThroughputRanking: Boolean = true,
    /** 3 independent MASQUE carriers, flows hashed across them. Off by default (battery/data). */
    val parallelMasqueCarriers: Boolean = false,
) {
    /**
     * True only when the user explicitly chose IPv6 in the MASQUE IP-type
     * setting ("IPv6" or "Both"). "Auto" lets the recipe decide and "IPv4"
     * opts out, so neither counts as asking for IPv6; the IPv6/APN
     * suggestion is gated on this.
     */
    fun masqueUsesIpv6(): Boolean =
        masqueIpVersion.trim().lowercase() in setOf("v6", "both")

    /** True when the chosen exit is an OpenVPN exit (Riseup / VPN Gate) riding the WARP carrier. */
    val usesGateExit: Boolean get() = exitMode == EXIT_RISEUP || exitMode == EXIT_VPNGATE

    /** Country asked of the chosen exit; "" = automatic. WARP-only asks for none. */
    val requestedExitCountry: String get() = when (exitMode) {
        EXIT_RISEUP -> riseupCountry
        EXIT_VPNGATE -> gateCountry
        EXIT_CHAIN, EXIT_PSIPHON -> exitCountryCode
        else -> ""
    }

    /** Set the country of the currently chosen exit (never another exit's). */
    fun withRequestedExitCountry(code: String): PowEngineSettings = when (exitMode) {
        EXIT_RISEUP -> copy(riseupCountry = code)
        EXIT_VPNGATE -> copy(gateCountry = code)
        EXIT_CHAIN, EXIT_PSIPHON -> copy(exitCountryCode = code)
        else -> this
    }.validated()

    fun validated(): PowEngineSettings = validatedRaw().let {
        it.copy(chainPsiphon = it.exitMode == EXIT_CHAIN || it.exitMode == EXIT_PSIPHON)
    }

    /**
     * One-time transfer of the old Direct exit choice into EoW: the
     * Riseup / VPN Gate countries and cache window are copied when EoW has
     * none of its own yet, and the exit itself only moves when EoW is still
     * on its default (Psiphon chain), so a hand-picked EoW exit is never
     * hijacked. Direct's Psiphon / automatic choices do not move: EoW
     * already defaults to Psiphon, and automatic there meant "no exit".
     */
    fun withLegacyGateExit(
        providerId: String?,
        legacyRiseupCountry: String,
        legacyGateCountry: String,
        legacyGateCacheHours: Int,
    ): PowEngineSettings {
        val movedMode = when (providerId?.trim()?.lowercase()) {
            EXIT_RISEUP -> EXIT_RISEUP
            EXIT_VPNGATE -> EXIT_VPNGATE
            else -> null
        }
        return copy(
            exitMode = if (movedMode != null && exitMode == EXIT_CHAIN) movedMode else exitMode,
            riseupCountry = riseupCountry.ifBlank { legacyRiseupCountry },
            gateCountry = gateCountry.ifBlank { legacyGateCountry },
            gateCacheHours = if (gateCacheHours == GATE_CACHE_DEFAULT_HOURS) {
                legacyGateCacheHours
            } else {
                gateCacheHours
            },
        ).validated()
    }

    private fun validatedRaw(): PowEngineSettings {
        val country = PowRegions.normalize(exitCountryCode)
        val obfuscation = obfuscationProfile.trim().lowercase().ifBlank { "balanced" }
        val recipe = linkRecipe.trim().lowercase()
        val fetch = keyFetch.trim().lowercase()
        val carrier = masqueCarrierMode.trim().lowercase().let { if (it in CARRIER_CHOICES) it else CARRIER_AUTO }
        val recipeNorm = if (recipe in PowCoreConfig.RECIPES) recipe else PowCoreConfig.RECIPE_AUTO
        // Separate carrier choice: migrate the legacy bundled recipe once.
        // Its other parts return to their own settings: IP family to
        // masqueIpVersion (only if still auto), split hello to
        // h2FragmentMode=on (only if still auto). The old saved-IPs-only
        // recipe simply becomes plain MASQUE H2: saved IPs are always
        // tried first and the scan then continues to other addresses.
        val rawChoice = carrierChoice.trim().lowercase()
        val migrating = rawChoice !in PowCoreConfig.CARRIER_CHOICES
        var migratedIp = masqueIpVersion.trim().lowercase()
            .let { if (it in MASQUE_IP_CHOICES) it else MASQUE_IP_AUTO }
        var migratedFrag = h2FragmentMode.trim().lowercase()
            .let { if (it in H2_FRAG_CHOICES) it else H2_FRAG_AUTO }
        var choice = if (!migrating) rawChoice else when (recipeNorm) {
            PowCoreConfig.RECIPE_AUTO -> PowCoreConfig.CHOICE_AUTO
            PowCoreConfig.RECIPE_MASQUE_H2 -> PowCoreConfig.CHOICE_MASQUE_H2
            PowCoreConfig.RECIPE_MASQUE_H3 -> PowCoreConfig.CHOICE_MASQUE_H3
            PowCoreConfig.RECIPE_MASQUE_H3_EXPERIMENTAL -> PowCoreConfig.CHOICE_MASQUE_H3_EXPERIMENTAL
            PowCoreConfig.RECIPE_MASQUE_H3_OVER_H2 -> PowCoreConfig.CHOICE_MASQUE_H3_OVER_H2
            PowCoreConfig.RECIPE_MASQUE_H2_SPLIT -> {
                if (migratedFrag == H2_FRAG_AUTO) migratedFrag = H2_FRAG_ON
                if (migratedIp == MASQUE_IP_AUTO) migratedIp = "v4"
                PowCoreConfig.CHOICE_MASQUE_H2
            }
            PowCoreConfig.RECIPE_MASQUE_H2_SAVED -> PowCoreConfig.CHOICE_MASQUE_H2
            PowCoreConfig.RECIPE_WARP_V6 -> {
                if (migratedIp == MASQUE_IP_AUTO) migratedIp = "v6"
                PowCoreConfig.CHOICE_WIREGUARD
            }
            PowCoreConfig.RECIPE_WARP_ANY -> {
                if (migratedIp == MASQUE_IP_AUTO) migratedIp = "both"
                PowCoreConfig.CHOICE_WIREGUARD
            }
            PowCoreConfig.RECIPE_WOW_V6 -> {
                if (migratedIp == MASQUE_IP_AUTO) migratedIp = "v6"
                PowCoreConfig.CHOICE_WOW
            }
            else -> {
                if (migratedIp == MASQUE_IP_AUTO) migratedIp = "both"
                PowCoreConfig.CHOICE_WOW
            }
        }
        // Legacy pinned carrier (pre-unification) still wins over an
        // auto/H2/H3 recipe, and flipping turns off (pin meant no flip).
        val legacyPin = carrier != CARRIER_AUTO && recipeNorm in setOf(
            PowCoreConfig.RECIPE_AUTO, PowCoreConfig.RECIPE_MASQUE_H2, PowCoreConfig.RECIPE_MASQUE_H3,
        ) && choice in setOf(
            PowCoreConfig.CHOICE_AUTO, PowCoreConfig.CHOICE_MASQUE_H2, PowCoreConfig.CHOICE_MASQUE_H3,
        )
        if (legacyPin) {
            choice = if (carrier == CARRIER_H3) PowCoreConfig.CHOICE_MASQUE_H3 else PowCoreConfig.CHOICE_MASQUE_H2
        }
        // Keep the legacy recipe in sync for code paths that still read it.
        val syncedRecipe = when (choice) {
            PowCoreConfig.CHOICE_AUTO -> PowCoreConfig.RECIPE_AUTO
            PowCoreConfig.CHOICE_MASQUE_H3 -> PowCoreConfig.RECIPE_MASQUE_H3
            PowCoreConfig.CHOICE_MASQUE_H3_EXPERIMENTAL -> PowCoreConfig.RECIPE_MASQUE_H3_EXPERIMENTAL
            PowCoreConfig.CHOICE_MASQUE_H3_OVER_H2 -> PowCoreConfig.RECIPE_MASQUE_H3_OVER_H2
            PowCoreConfig.CHOICE_WIREGUARD ->
                if (migratedIp == "v6") PowCoreConfig.RECIPE_WARP_V6 else PowCoreConfig.RECIPE_WARP_ANY
            PowCoreConfig.CHOICE_WOW ->
                if (migratedIp == "v6") PowCoreConfig.RECIPE_WOW_V6 else PowCoreConfig.RECIPE_WOW_ANY
            else -> if (migratedFrag == H2_FRAG_ON) {
                PowCoreConfig.RECIPE_MASQUE_H2_SPLIT
            } else {
                PowCoreConfig.RECIPE_MASQUE_H2
            }
        }
        val syncedOuter = when (choice) {
            PowCoreConfig.CHOICE_AUTO -> PowCoreConfig.OUTER_AUTO
            PowCoreConfig.CHOICE_WIREGUARD -> "wireguard"
            PowCoreConfig.CHOICE_WOW -> "gool"
            else -> "masque"
        }
        return copy(
            psiphonStrategy = psiphonStrategy.takeIf { it in setOf("A", "F", "U", "S") } ?: "auto",
            exitCountryCode = country,
            outerTransport = syncedOuter,
            obfuscationProfile = if (obfuscation in OBFUSCATION_PROFILES) obfuscation else "balanced",
            scanMode = PowCoreConfig.normalizeScanMode(scanMode),
            linkRecipe = syncedRecipe,
            carrierChoice = choice,
            keyFetch = if (fetch in PowCoreConfig.KEY_FETCHES) fetch else PowCoreConfig.KEY_AUTO,
            h2Obfuscation = h2Obfuscation.trim().lowercase().let { if (it in H2_OBFS_CHOICES) it else H2_OBFS_UNCHANGED },
            exitMode = exitMode.trim().lowercase().let { if (it in EXIT_MODES) it else EXIT_CHAIN },
            riseupCountry = PowRegions.normalize(riseupCountry),
            gateCountry = PowRegions.normalize(gateCountry),
            gateCacheHours = gateCacheHours.takeIf { it in GATE_CACHE_CHOICES } ?: GATE_CACHE_DEFAULT_HOURS,
            tunMtu = tunMtu.takeIf { it in TUN_MTU_MIN..TUN_MTU_MAX } ?: TUN_MTU_DEFAULT,
            h2FragmentMode = migratedFrag,
            h2Fingerprint = h2Fingerprint.trim().lowercase().let { if (it in H2_FP_CHOICES) it else H2_FP_DEFAULT },
            masqueIpVersion = migratedIp,
            masqueH2Sni = normalizeMasqueH2Sni(masqueH2Sni) ?: MASQUE_SNI_AUTO,
            masqueValidateSecs = snapToChoice(masqueValidateSecs, MASQUE_VALIDATE_CHOICES),
            h2KeepaliveSecs = snapToChoice(h2KeepaliveSecs, H2_KEEPALIVE_CHOICES),
            // Any interval/timeout combination is allowed; the choice list
            // already keeps the timeout at 5s or more (>= the 3s floor).
            h2KeepaliveTimeoutSecs = snapToChoice(h2KeepaliveTimeoutSecs, H2_KEEPALIVE_TIMEOUT_CHOICES),
            tunTcpBufferKb = tunTcpBufferKb.coerceIn(TUN_TCP_BUFFER_MIN_KB, TUN_TCP_BUFFER_MAX_KB),
            masqueCarrierMode = CARRIER_AUTO,
            carrierFlipEnabled = if (legacyPin) false else carrierFlipEnabled,
            // Always on — toggles removed from UI; ignore any old off prefs.
            ghostHandover = true,
            h2LargeWindows = true,
            h2SocketTuning = true,
            h2SpeedPick = true,
        )
    }

    companion object {
        val OBFUSCATION_PROFILES = setOf("off", "light", "balanced", "aggressive")
        val DEFAULT = PowEngineSettings()
        const val H2_OBFS_UNCHANGED = "unchanged"
        val H2_OBFS_CHOICES = setOf(H2_OBFS_UNCHANGED, "light", "off")
        const val TUN_MTU_DEFAULT = 1_400
        const val TUN_MTU_MIN = 1_000
        const val TUN_MTU_MAX = 1_500
        const val EXIT_CHAIN = "chain"
        const val EXIT_RISEUP = "riseup"
        const val EXIT_VPNGATE = "vpngate"
        const val EXIT_WARP = "warp"
        const val EXIT_PSIPHON = "psiphon"
        val EXIT_MODES = setOf(EXIT_CHAIN, EXIT_RISEUP, EXIT_VPNGATE, EXIT_WARP, EXIT_PSIPHON)
        const val GATE_CACHE_DEFAULT_HOURS = 6
        val GATE_CACHE_CHOICES = listOf(1, GATE_CACHE_DEFAULT_HOURS, 24)
        const val H2_FRAG_AUTO = "auto"
        const val H2_FRAG_ON = "on"
        const val H2_FRAG_OFF = "off"
        val H2_FRAG_CHOICES = setOf(H2_FRAG_AUTO, H2_FRAG_ON, H2_FRAG_OFF)
        val TUN_MTU_CHOICES = setOf(1280, 1350, TUN_MTU_DEFAULT)
        const val H2_FP_DEFAULT = "default"
        val H2_FP_CHOICES = listOf(H2_FP_DEFAULT, "chrome", "firefox", "safari", "android", "random")
        const val MASQUE_IP_AUTO = "auto"
        val MASQUE_IP_CHOICES = listOf(MASQUE_IP_AUTO, "v4", "v6", "both")
        const val MASQUE_SNI_AUTO = "auto"
        const val MASQUE_SNI_CHATGPT = DEFAULT_MASQUE_SNI
        const val MASQUE_SNI_WARP = "consumer-masque.cloudflareclient.com"
        const val MASQUE_SNI_MAX = 8
        const val MASQUE_VALIDATE_DEFAULT_SECS = 10
        val MASQUE_VALIDATE_CHOICES = listOf(5, MASQUE_VALIDATE_DEFAULT_SECS, 20)
        const val H2_KEEPALIVE_DEFAULT_SECS = 15
        val H2_KEEPALIVE_CHOICES = listOf(5, 10, H2_KEEPALIVE_DEFAULT_SECS, 30)
        const val H2_KEEPALIVE_TIMEOUT_DEFAULT_SECS = 20
        val H2_KEEPALIVE_TIMEOUT_CHOICES = listOf(5, 10, H2_KEEPALIVE_TIMEOUT_DEFAULT_SECS)
        const val TUN_TCP_BUFFER_DEFAULT_KB = 256
        val TUN_TCP_BUFFER_CHOICES_KB = listOf(256, 512, 1_024, 2_048, 4_096)
        const val TUN_TCP_BUFFER_MIN_KB = 64
        const val TUN_TCP_BUFFER_MAX_KB = 8_192
        const val CARRIER_AUTO = "auto"
        const val CARRIER_H2 = "h2"
        const val CARRIER_H3 = "h3"
        val CARRIER_CHOICES = listOf(CARRIER_AUTO, CARRIER_H2, CARRIER_H3)

        /** Nearest allowed choice, so a stray stored value lands on a picker entry. */
        fun snapToChoice(value: Int, choices: List<Int>): Int =
            choices.minByOrNull { kotlin.math.abs(it - value) } ?: value

        /**
         * "auto" alone, or a comma/space separated hostname list: each name
         * normalized, duplicates dropped (first wins), capped at
         * [MASQUE_SNI_MAX]. Any invalid entry (including "auto" mixed into a
         * list) rejects the whole value so a typo is not silently dropped.
         */
        fun normalizeMasqueH2Sni(raw: String): String? {
            val tokens = raw.split(Regex("[,\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return null
            if (tokens.size == 1 &&
                tokens[0].removeSuffix(".").equals(MASQUE_SNI_AUTO, ignoreCase = true)
            ) {
                return MASQUE_SNI_AUTO
            }
            val names = tokens.map { normalizeSniHostname(it) ?: return null }
            return names.distinct().take(MASQUE_SNI_MAX).joinToString(",")
        }
    }
}
