package com.yosra.vpn.engine.pow

import com.yosra.vpn.engine.DEFAULT_MASQUE_SNI
import com.yosra.vpn.engine.normalizeSniHostname

data class PowEngineSettings(
    val exitCountryCode: String = "",
    val outerTransport: String = PowCoreConfig.OUTER_AUTO,
    val obfuscationProfile: String = "balanced",
    val h2Fragmentation: Boolean = true,
    val scanMode: String = PowCoreConfig.SCAN_TURBO,
    val optimizedMode: Boolean = true,
    /** Legacy bundled profile; kept in sync from [carrierChoice] for old code paths. */
    val linkRecipe: String = PowCoreConfig.RECIPE_MASQUE_H2,
    /**
     * Carrier choice for the official Aether core: auto (H3 first, H2
     * fallback), masque-h2, masque-h3 or gool (foreign WARP exit).
     * Blank = not migrated yet;
     * validated() derives it from the legacy [linkRecipe] and migrates
     * removed carriers (H3-over-H2 / WireGuard / WoW -> auto,
     * experimental -> masque-h3).
     */
    val carrierChoice: String = PowCoreConfig.CHOICE_AUTO,
    val chainPsiphon: Boolean = true,
    /**
     * EoW (Exit over WARP) exit choice: chain = Psiphon over WARP
     * (default), warp = WARP only (no exit), psiphon = Psiphon direct
     * (no WARP leg). A stored Riseup / VPN Gate choice migrates to chain.
     */
    val exitMode: String = EXIT_CHAIN,
    val psiphonTunnelPool: Boolean = false,
    val quicTuned: Boolean = false,
    // Advanced settings (تنظیمات پیشرفته)
    val logcatMirror: Boolean = true,
    /** Optional real-download comparison, only before MASQUE H2 + Psiphon connects. */
    val psiphonStrategy: String = "auto",
    /** Manual method first, then the remaining methods if it fails (auto+H2: native, then A, F). */
    val psiphonFallback: Boolean = true,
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
    /**
     * Legacy MASQUE carrier pin (auto/h2/h3). The connection method
     * (linkRecipe) is now the single H2/H3 choice; a stored pin is migrated
     * into linkRecipe by validated() and this returns to auto.
     */
    val masqueCarrierMode: String = CARRIER_AUTO,
    /**
     * Chained exit behind WARP: in Xray Auto mode, raise a WARP-only EoW
     * entry first and dial the Xray exit through it (dialerProxy), so the
     * carrier only sees the WARP leg. Off by default; applies next connect.
     */
    val chainExitBehindWarp: Boolean = false,
    /** TUN TCP buffer in KiB; low default, user-raisable for high-RTT paths. */
    val tunTcpBufferKb: Int = TUN_TCP_BUFFER_DEFAULT_KB,
    /**
     * Gateway speed ranking mode (Heydar), Fast by default since 24 Dec 2026;
     * the scan mode default is turbo/fast. [GATEWAY_SPEED_FAST]
     * connects right away after TLS verification, with NO speed
     * check before connecting, then measures the current gateway
     * and searches in the background (second core, thorough scan)
     * for a clearly faster carrier, switching at most once per
     * session. [GATEWAY_SPEED_BEST] scans once in the chosen search
     * mode: TLS verification, then the single-endpoint speed check
     * must pass the minimum, measured only on that scan's accepted
     * pool (at most 3 gateways, no replacement rescan), before
     * Psiphon/the exit starts.
     * [GATEWAY_SPEED_OFF] never measures speed. Real carrier
     * verification (TLS handshake + real data) always applies at
     * the app layer in every mode, and the chosen scan mode runs
     * exactly as chosen — fast stays fast.
     */
    val gatewaySpeedRankingMode: String = GATEWAY_SPEED_FAST,
    /** Minimum acceptable gateway speed in KB/s (600 = 0.6 MB/s, the default); field name kept short. */
    val gatewaySpeedMinKbps: Int = GATEWAY_SPEED_MIN_DEFAULT_KBPS,
    /**
     * Official core `--opener` for the MASQUE HTTP/3 dial: [OPENER_AUTO]
     * (the core tries STUN+QUIC-v2 and no-STUN in the scan),
     * [OPENER_STUN] (STUN only), [OPENER_QUIC_V2] (QUIC-v2 only, no STUN)
     * or [OPENER_OFF] (neither). Default [OPENER_STUN] (Heydar 25 Dec);
     * only affects H3 attempts. It only opens the UDP path before the
     * handshake; it does not change download speed after connecting.
     */
    val masqueOpenerMode: String = OPENER_STUN,
    /**
     * Gool exit country, used only when the carrier choice is gool
     * (official core gool: a WireGuard WARP tunnel inside the MASQUE
     * tunnel, dialled through a public NAT64 so the exit lands in
     * that NAT64's country): [GOOL_AUTO] (default, any of
     * NL/GB/FI/US) or one strict country. [GOOL_OFF] is the legacy
     * pre-carrier value: stored/backed-up "off" meant gool inactive,
     * a country/auto meant active and migrates the carrier to gool
     * once (store/backup); validated() normalises it to the country.
     * Two tunnels, so slower than WARP alone — it buys the exit
     * country, not speed. Never combines with a Psiphon exit or the
     * handshake exit: gool IS the exit.
     */
    val goolExitMode: String = GOOL_AUTO,
    /**
     * Foreign exit via handshake helper (official core --handshake-via):
     * [HANDSHAKE_OFF] (default) or one country, Germany first. A separate
     * temporary Psiphon of our own, direct on the user's network in that
     * country, carries only the MASQUE HTTP/3 handshake; the connection
     * then moves to the user's line and traffic goes direct at full
     * speed while the WARP exit stays in that country. WARP-only and
     * HTTP/3 only; inactive with a Psiphon exit or the gool carrier.
     */
    val handshakeExitMode: String = HANDSHAKE_OFF,
    /**
     * «دسترسی به میوس» (Muse access): after the Psiphon exit
     * connects, probe Muse through the exit and, only on a clear
     * country/waitlist block, restart the Psiphon exit to land on a
     * different server (bounded, WARP carrier kept, strict exit
     * country never changed). Off by default: it can add several
     * Psiphon restarts to a connect. See PowMuseAccess.
     */
    val museAccess: Boolean = false,
) {
    /** True only when gool will actually run: the gool carrier is chosen. */
    val goolActive: Boolean
        get() = carrierChoice == PowCoreConfig.CHOICE_GOOL

    /** Strict gool exit country ("NL"/"GB"/"FI"/"US"), or null for auto/off. */
    val goolCountryCode: String?
        get() = goolExitMode.takeIf { it in GOOL_COUNTRIES }?.uppercase()

    /**
     * True only when the handshake helper will actually run: WARP-only,
     * MASQUE HTTP/3 carrier and a country chosen. Never stacked on a
     * Psiphon exit or the gool carrier — those keep their own path.
     */
    val handshakeActive: Boolean
        get() = exitMode == EXIT_WARP &&
            carrierChoice == PowCoreConfig.CHOICE_MASQUE_H3 &&
            handshakeExitMode != HANDSHAKE_OFF

    /** Strict handshake country ("DE" first), or null when off. */
    val handshakeCountryCode: String?
        get() = handshakeExitMode.takeIf { it in HANDSHAKE_COUNTRIES }?.uppercase()

    /**
     * True only when the user explicitly chose IPv6 in the MASQUE IP-type
     * setting ("IPv6" or "Both"). "Auto" lets the recipe decide and "IPv4"
     * opts out, so neither counts as asking for IPv6; the IPv6/APN
     * suggestion is gated on this.
     */
    fun masqueUsesIpv6(): Boolean =
        masqueIpVersion.trim().lowercase() in setOf("v6", "both")

    /** Country asked of the Psiphon exit; "" = automatic. WARP-only asks for none. */
    val requestedExitCountry: String
        get() = if (exitMode == EXIT_WARP) "" else exitCountryCode

    /** Set the Psiphon exit country (a no-op for WARP-only, which has no exit). */
    fun withRequestedExitCountry(code: String): PowEngineSettings =
        if (exitMode == EXIT_WARP) validated() else copy(exitCountryCode = code).validated()

    fun validated(): PowEngineSettings = validatedRaw().let { raw ->
        // Setting conflicts are normalised truthfully, never silently
        // ignored at connect time (Heydar 25 Dec): handshake-via only
        // exists on MASQUE HTTP/3 + WARP-only (gool is the foreign
        // exit itself), Muse access only with a Psiphon exit, and
        // the two-tunnel pool never runs with Muse access (the
        // probe/rotation owns the single exit).
        val handshakeOk = raw.carrierChoice == PowCoreConfig.CHOICE_MASQUE_H3 &&
            raw.exitMode == EXIT_WARP
        val museOk = raw.exitMode != EXIT_WARP
        raw.copy(
            chainPsiphon = raw.exitMode == EXIT_CHAIN || raw.exitMode == EXIT_PSIPHON,
            handshakeExitMode = if (handshakeOk) raw.handshakeExitMode else HANDSHAKE_OFF,
            museAccess = raw.museAccess && museOk,
            psiphonTunnelPool = raw.psiphonTunnelPool && !raw.museAccess,
        )
    }

    private fun validatedRaw(): PowEngineSettings {
        val country = PowRegions.normalize(exitCountryCode)
        val obfuscation = obfuscationProfile.trim().lowercase().ifBlank { "balanced" }
        val recipe = linkRecipe.trim().lowercase()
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
        // Official Aether migration: removed carriers land on the nearest
        // remaining choice. H3-over-H2 meant "reach H3", so Auto (H3 first,
        // H2 fallback); experimental was plain H3; WireGuard/WoW meant
        // "connect somehow", so Auto. The IP family they implied is kept.
        choice = when (choice) {
            PowCoreConfig.CHOICE_MASQUE_H3_OVER_H2 -> PowCoreConfig.CHOICE_AUTO
            PowCoreConfig.CHOICE_MASQUE_H3_EXPERIMENTAL -> PowCoreConfig.CHOICE_MASQUE_H3
            PowCoreConfig.CHOICE_WIREGUARD, PowCoreConfig.CHOICE_WOW -> PowCoreConfig.CHOICE_AUTO
            else -> choice
        }
        // Legacy pinned carrier (pre-unification) still wins over an
        // auto/H2/H3 recipe.
        val legacyPin = carrier != CARRIER_AUTO && recipeNorm in setOf(
            PowCoreConfig.RECIPE_AUTO, PowCoreConfig.RECIPE_MASQUE_H2, PowCoreConfig.RECIPE_MASQUE_H3,
        ) && choice in setOf(
            PowCoreConfig.CHOICE_AUTO, PowCoreConfig.CHOICE_MASQUE_H2, PowCoreConfig.CHOICE_MASQUE_H3,
        ) // a gool carrier choice is never overridden by the legacy pin
        if (legacyPin) {
            choice = if (carrier == CARRIER_H3) PowCoreConfig.CHOICE_MASQUE_H3 else PowCoreConfig.CHOICE_MASQUE_H2
        }
        // Keep the legacy recipe in sync for code paths that still read
        // it. Removed carriers were migrated above, so only the three
        // official MASQUE choices can reach this point.
        val syncedRecipe = when (choice) {
            PowCoreConfig.CHOICE_AUTO -> PowCoreConfig.RECIPE_AUTO
            PowCoreConfig.CHOICE_MASQUE_H3 -> PowCoreConfig.RECIPE_MASQUE_H3
            else -> if (migratedFrag == H2_FRAG_ON) {
                PowCoreConfig.RECIPE_MASQUE_H2_SPLIT
            } else {
                PowCoreConfig.RECIPE_MASQUE_H2
            }
        }
        val syncedOuter = if (choice == PowCoreConfig.CHOICE_AUTO ||
            choice == PowCoreConfig.CHOICE_GOOL
        ) {
            PowCoreConfig.OUTER_AUTO
        } else {
            "masque"
        }
        return copy(
            psiphonStrategy = psiphonStrategy.takeIf { it in setOf("A", "F", "U", "S") } ?: "auto",
            exitCountryCode = country,
            outerTransport = syncedOuter,
            obfuscationProfile = if (obfuscation in OBFUSCATION_PROFILES) obfuscation else "balanced",
            scanMode = PowCoreConfig.normalizeScanMode(scanMode),
            linkRecipe = syncedRecipe,
            carrierChoice = choice,
            h2Obfuscation = h2Obfuscation.trim().lowercase().let { if (it in H2_OBFS_CHOICES) it else H2_OBFS_UNCHANGED },
            // Riseup/VPN Gate exits are removed with the official core;
            // a stored choice lands on Psiphon over WARP. Their countries
            // are not transferred: the Psiphon country was chosen apart.
            // Gool carrier IS the foreign WARP exit: it cannot stack a
            // Psiphon exit. The UI offers only WARP-only while gool is
            // chosen, so this only settles migrated/legacy state.
            exitMode = if (choice == PowCoreConfig.CHOICE_GOOL) {
                EXIT_WARP
            } else {
                exitMode.trim().lowercase().let {
                    if (it in EXIT_MODES) it else EXIT_CHAIN
                }
            },
            tunMtu = tunMtu.takeIf { it in TUN_MTU_MIN..TUN_MTU_MAX } ?: TUN_MTU_DEFAULT,
            h2FragmentMode = migratedFrag,
            h2Fingerprint = h2Fingerprint.trim().lowercase().let { if (it in H2_FP_CHOICES) it else H2_FP_DEFAULT },
            masqueIpVersion = migratedIp,
            masqueH2Sni = normalizeMasqueH2Sni(masqueH2Sni) ?: MASQUE_SNI_AUTO,
            tunTcpBufferKb = tunTcpBufferKb.coerceIn(TUN_TCP_BUFFER_MIN_KB, TUN_TCP_BUFFER_MAX_KB),
            gatewaySpeedRankingMode = gatewaySpeedRankingMode.trim().lowercase()
                .let { if (it in GATEWAY_SPEED_MODES) it else GATEWAY_SPEED_FAST },
            gatewaySpeedMinKbps = gatewaySpeedMinKbps.coerceIn(
                GATEWAY_SPEED_MIN_KBPS, GATEWAY_SPEED_MAX_KBPS,
            ),
            masqueOpenerMode = masqueOpenerMode.trim().lowercase()
                .let { if (it in OPENER_MODES) it else OPENER_STUN },
            // Country only now; legacy "off"/unknown lands on auto
            // country (activity is decided by the carrier choice).
            goolExitMode = goolExitMode.trim().lowercase()
                .let { if (it in GOOL_COUNTRIES || it == GOOL_AUTO) it else GOOL_AUTO },
            // Stored choice is kept; handshakeActive gates it to the
            // MASQUE HTTP/3 carrier + WARP-only, and the UI row only
            // exists on HTTP/3 (hidden on auto / HTTP/2 / gool).
            handshakeExitMode = handshakeExitMode.trim().lowercase()
                .let { if (it in HANDSHAKE_MODES) it else HANDSHAKE_OFF },
            masqueCarrierMode = CARRIER_AUTO,
        )
    }

    companion object {
        val OBFUSCATION_PROFILES = setOf("off", "light", "balanced", "aggressive")
        val DEFAULT = PowEngineSettings()
        const val H2_OBFS_UNCHANGED = "unchanged"
        val H2_OBFS_CHOICES = setOf(H2_OBFS_UNCHANGED, "light", "off")
        const val TUN_MTU_DEFAULT = 1_280
        const val TUN_MTU_MIN = 1_000
        const val TUN_MTU_MAX = 1_500
        const val EXIT_CHAIN = "chain"
        const val EXIT_WARP = "warp"
        const val EXIT_PSIPHON = "psiphon"
        val EXIT_MODES = setOf(EXIT_CHAIN, EXIT_WARP, EXIT_PSIPHON)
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
        const val MASQUE_SNI_MAX = 64
        const val TUN_TCP_BUFFER_DEFAULT_KB = 256
        val TUN_TCP_BUFFER_CHOICES_KB = listOf(256, 512, 1_024, 2_048, 4_096)
        const val TUN_TCP_BUFFER_MIN_KB = 64
        const val TUN_TCP_BUFFER_MAX_KB = 8_192
        const val GATEWAY_SPEED_FAST = "fast"
        const val GATEWAY_SPEED_BEST = "best"
        const val GATEWAY_SPEED_OFF = "off"
        val GATEWAY_SPEED_MODES = listOf(GATEWAY_SPEED_FAST, GATEWAY_SPEED_BEST, GATEWAY_SPEED_OFF)
        const val GATEWAY_SPEED_MIN_DEFAULT_KBPS = 600
        const val OPENER_AUTO = "auto"
        const val OPENER_STUN = "stun"
        const val OPENER_QUIC_V2 = "quic-v2"
        const val OPENER_OFF = "off"
        val OPENER_MODES = listOf(OPENER_AUTO, OPENER_STUN, OPENER_QUIC_V2, OPENER_OFF)
        const val GOOL_OFF = "off"
        const val GOOL_AUTO = "auto"
        /** NAT64 exit countries the official core offers, stored lowercase. */
        val GOOL_COUNTRIES = listOf("nl", "gb", "fi", "us")
        val GOOL_MODES = listOf(GOOL_OFF, GOOL_AUTO) + GOOL_COUNTRIES
        const val HANDSHAKE_OFF = "off"
        /** Handshake countries, Germany first: the helper must reach the
         * Cloudflare node this line reaches, and from Iran DE does. */
        val HANDSHAKE_COUNTRIES = listOf("de", "nl", "fr", "gb", "us", "ca", "se")
        val HANDSHAKE_MODES = listOf(HANDSHAKE_OFF) + HANDSHAKE_COUNTRIES
        const val GATEWAY_SPEED_MIN_KBPS = 300
        const val GATEWAY_SPEED_MAX_KBPS = 10_000
        const val CARRIER_AUTO = "auto"
        const val CARRIER_H2 = "h2"
        const val CARRIER_H3 = "h3"
        val CARRIER_CHOICES = listOf(CARRIER_AUTO, CARRIER_H2, CARRIER_H3)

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
