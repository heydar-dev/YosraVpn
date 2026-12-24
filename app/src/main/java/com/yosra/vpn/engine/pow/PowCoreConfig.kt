package com.yosra.vpn.engine.pow

import android.content.Context
import java.io.File

/**
 * Live constants for the EoW engine after the move to the official Aether
 * core. The old diverged core's JSON contract is gone; what remains is the
 * port plan, the scan-mode names, the carrier-choice values (including the
 * removed ones, only so stored settings and old backups migrate), and the
 * learned-path files the settings screen still shows and can forget.
 */
object PowCoreConfig {
    const val SOCKS_PORT = 1819

    /** Sentinel: no per-carrier attempt time cap. */
    const val NO_ATTEMPT_CAP_MS = 24L * 60 * 60 * 1000
    const val TUN_SOCKS_PORT = 1818

    /** Official Aether core SOCKS; Psiphon, WARP-only and Xray chained entry ride it. */
    const val CHAIN_SOCKS_PORT = 1820

    /** Muse-access Xray chained-exit SOCKS (TUN mode). */
    const val XRAY_EXIT_SOCKS_PORT = 1821

    // Psiphon tunnel 2 ("two tunnels at once").
    const val SIDECAR_SOCKS_PORT = 1823

    /** Temporary handshake-helper Psiphon SOCKS; never the exit Psiphon's. */
    const val HANDSHAKE_SOCKS_PORT = 1824
    const val OUTER_AUTO = "auto"
    internal const val NATIVE_H3_OVER_H2 = "h3-over-h2"
    const val SCAN_TURBO = "turbo"
    const val SCAN_BALANCED = "balanced"
    const val SCAN_THOROUGH = "thorough"

    /** MASQUE is the only carrier the official core runs for EoW. */
    val OUTER_LADDER = listOf("masque")
    val SCAN_MODES = listOf(SCAN_TURBO, SCAN_BALANCED, SCAN_THOROUGH)

    fun normalizeScanMode(raw: String?): String {
        val value = raw?.trim()?.lowercase().orEmpty()
        return when (value) {
            "fast", SCAN_TURBO -> SCAN_TURBO
            "deep", SCAN_THOROUGH -> SCAN_THOROUGH
            SCAN_BALANCED -> SCAN_BALANCED
            else -> SCAN_TURBO
        }
    }

    fun identityPath(context: Context): File = File(context.filesDir, "yosra-pow.toml")

    fun masqueCachePath(context: Context): File = File(context.filesDir, "yosra-pow-masque-cache.json")

    fun lastconnPath(context: Context): File = File(context.filesDir, "yosra-pow-lastconn.toml")

    fun goolLastconnPath(context: Context): File = File(context.filesDir, "yosra-pow-gool-lastconn.toml")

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

    fun forgetPathMemory(context: Context): Int =
        listOf(masqueCachePath(context), lastconnPath(context), goolLastconnPath(context), cleanH2File(context))
            .count { file -> file.isFile && file.delete() }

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
        else -> protocol.uppercase()
    }

    fun outerBudgetMs(
        protocol: String,
        retune: Boolean = false,
        scanMode: String = SCAN_TURBO,
        recovery: Boolean = false,
    ): Long {
        // No app-imposed per-carrier attempt cap (Heydar 25 Dec:
        // «سقف زمانی مهم نیست اصلا برش دار»). An attempt runs
        // until it succeeds or naturally fails (scan empty, gate
        // fail, core exit), then Auto tries H2. Only bounded
        // sub-checks remain: cached-gateway budget, 8s data
        // proof, balanced-pool stop, and the core's own scan
        // deadlines. This sentinel only keeps deadline arithmetic
        // finite; it never cuts a real attempt.
        return NO_ATTEMPT_CAP_MS
    }

    // Legacy recipe ids. Removed carriers stay listed only so a stored
    // setting or an old backup migrates instead of failing to parse.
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

    const val CHOICE_AUTO = "auto"
    const val CHOICE_MASQUE_H2 = RECIPE_MASQUE_H2
    const val CHOICE_MASQUE_H3 = RECIPE_MASQUE_H3
    const val CHOICE_MASQUE_H3_EXPERIMENTAL = RECIPE_MASQUE_H3_EXPERIMENTAL
    const val CHOICE_MASQUE_H3_OVER_H2 = RECIPE_MASQUE_H3_OVER_H2
    const val CHOICE_WIREGUARD = "wireguard"
    const val CHOICE_WOW = "wow"
    /** Gool carrier: foreign WARP exit (WireGuard-in-MASQUE via NAT64). */
    const val CHOICE_GOOL = "gool"
    val CARRIER_CHOICES = setOf(
        CHOICE_AUTO, CHOICE_MASQUE_H2, CHOICE_MASQUE_H3, CHOICE_GOOL,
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

    /**
     * Plan from the carrier choice. Auto is MASQUE HTTP/3 first with HTTP/2
     * fallback inside OfficialAetherCore; a manual H2/H3 pin is one attempt
     * and never flips. Removed choices have already migrated in validated().
     */
    fun outerPlan(settings: PowEngineSettings): PowOuterPlan {
        return when (settings.validated().carrierChoice) {
            CHOICE_MASQUE_H2 -> PowOuterPlan(
                listOf("masque"), "both", "h2", false, true, "MASQUE HTTP/2",
            )
            CHOICE_MASQUE_H3 -> PowOuterPlan(listOf("masque"), "v4", "h3", false, true, "MASQUE HTTP/3")
            // Gool rides MASQUE like Auto (H3 first, H2 fallback) with
            // the foreign-exit tunnel inside; see goolActive.
            CHOICE_GOOL -> PowOuterPlan(
                listOf("masque"), "both", "h3", false, false,
                "gool foreign WARP exit (MASQUE H3 first, H2 fallback)",
                autoCarrier = true,
            )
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
        "v6", "v4", "both" -> ipMode
        else -> "v4"
    }
}
