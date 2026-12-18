// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0

package com.yosra.vpn.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource

/**
 * Opens the phone maker's own autostart / battery screens when they exist.
 *
 * Some OEM skins keep a second, vendor-only switch (autostart, "protected
 * apps", background freeze) on top of the standard Android battery
 * optimisation setting, and a VPN that is frozen there drops silently.
 * Those screens have no public API and their state cannot be read back, so
 * this only *opens* the most specific screen we know of for the detected
 * maker and never claims anything was configured. Every candidate is tried
 * in order; a missing or non-exported activity just falls through to the
 * next candidate and finally to the standard Android settings screens.
 *
 * The component names below are the long-standing, publicly documented
 * settings activities of each skin (the same screens users reach by hand
 * through the phone's Settings app). They are facts about Android devices,
 * written here from scratch; nothing is copied from another app.
 */
internal enum class BatteryVendor(val labelEn: String, val labelFa: String) {
    XIAOMI("Xiaomi / Redmi / POCO", "شیائومی / ردمی / پوکو"),
    HUAWEI("Huawei / Honor", "هواوی / آنر"),
    OPPO("OPPO / realme / OnePlus", "اوپو / ریلمی / وان‌پلاس"),
    VIVO("vivo / iQOO", "ویوو / آیکو"),
    SAMSUNG("Samsung", "سامسونگ"),
    ASUS("ASUS", "ایسوس"),
    NOKIA("Nokia / HMD", "نوکیا / اچ‌ام‌دی"),
    UNKNOWN("Android", "اندروید"),
}

internal enum class VendorSettingsPurpose { AUTOSTART, BATTERY }

internal data class VendorSettingsTarget(
    val packageName: String,
    val activityClassName: String,
    val purpose: VendorSettingsPurpose,
) {
    val component: String get() = "$packageName/$activityClassName"
}

/** One step of the ordered open plan: a vendor screen or a standard one. */
internal sealed interface BatteryOpenStep {
    data class Vendor(val target: VendorSettingsTarget) : BatteryOpenStep

    /**
     * A standard Android settings action. [withPackageUri] steps carry
     * `package:<our package>` as their data URI, as those actions require.
     */
    data class Standard(val action: String, val withPackageUri: Boolean) : BatteryOpenStep
}

internal data class BatteryOpenResult(
    /** Human-readable description of what opened, or null if nothing did. */
    val opened: String?,
    val vendor: BatteryVendor,
)

internal object BatteryVendorIntents {

    // Standard action strings, spelled out so the pure plan below (and its
    // unit tests) never needs to load Android framework classes.
    const val ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS =
        "android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"
    const val ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS =
        "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS"
    const val ACTION_APPLICATION_DETAILS_SETTINGS =
        "android.settings.APPLICATION_DETAILS_SETTINGS"

    /** Maker of this device, from [Build.MANUFACTURER] / [Build.BRAND]. */
    fun detectedVendor(): BatteryVendor = detectVendor(Build.MANUFACTURER, Build.BRAND)

    /** Raw maker name for display, e.g. "Xiaomi" or "samsung". */
    fun detectedMakerLabel(): String =
        listOf(Build.MANUFACTURER, Build.BRAND)
            .firstOrNull { !it.isNullOrBlank() && !it.equals("unknown", ignoreCase = true) }
            ?.trim()
            ?: "Android"

    /**
     * Pure maker detection. Both fields are checked because skins disagree
     * about which one carries the sub-brand (a Redmi may report manufacturer
     * "Xiaomi" and brand "Redmi"; a POCO may report brand "POCO" only).
     * Order matters only where names could overlap; every rule is a plain
     * substring test on the lower-cased fields.
     */
    fun detectVendor(manufacturer: String?, brand: String?): BatteryVendor {
        val fields = listOf(manufacturer, brand).map { it.orEmpty().trim().lowercase() }
        fun anyOf(vararg needles: String): Boolean =
            fields.any { field -> needles.any { needle -> needle in field } }
        return when {
            anyOf("xiaomi", "redmi", "poco", "hyperos", "miui") -> BatteryVendor.XIAOMI
            anyOf("huawei", "honor", "hihonor") -> BatteryVendor.HUAWEI
            anyOf("oppo", "realme", "oneplus", "coloros", "oxygenos") -> BatteryVendor.OPPO
            anyOf("vivo", "iqoo", "funtouch") -> BatteryVendor.VIVO
            anyOf("samsung") -> BatteryVendor.SAMSUNG
            anyOf("asus") -> BatteryVendor.ASUS
            anyOf("nokia", "hmd", "evenwell") -> BatteryVendor.NOKIA
            else -> BatteryVendor.UNKNOWN
        }
    }

    /**
     * Known vendor screens for [vendor], most specific first: the autostart
     * list before the battery page, because autostart is the switch that
     * actually freezes background apps on these skins. Candidates that do
     * not exist on a given ROM are skipped at open time, so listing several
     * generations of a screen is safe.
     */
    fun vendorTargets(vendor: BatteryVendor): List<VendorSettingsTarget> = when (vendor) {
        BatteryVendor.XIAOMI -> listOf(
            target("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.miui.securitycenter", "com.miui.powercenter.PowerSettings", VendorSettingsPurpose.BATTERY),
            target("com.miui.securitycenter", "com.miui.powercenter.legacypowerrank.PowerRankActivity", VendorSettingsPurpose.BATTERY),
        )
        BatteryVendor.HUAWEI -> listOf(
            target("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity", VendorSettingsPurpose.BATTERY),
            target("com.hihonor.systemmanager", "com.hihonor.systemmanager.optimize.process.ProtectActivity", VendorSettingsPurpose.BATTERY),
        )
        BatteryVendor.OPPO -> listOf(
            target("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity", VendorSettingsPurpose.BATTERY),
        )
        BatteryVendor.VIVO -> listOf(
            target("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.PurviewTabActivity", VendorSettingsPurpose.BATTERY),
            target("com.iqoo.secure", "com.iqoo.secure.safeguard.PurviewTabActivity", VendorSettingsPurpose.BATTERY),
        )
        BatteryVendor.SAMSUNG -> listOf(
            target("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity", VendorSettingsPurpose.BATTERY),
            target("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity", VendorSettingsPurpose.BATTERY),
            target("com.samsung.android.sm", "com.samsung.android.sm.app.dashboard.SmartManagerDashBoardActivity", VendorSettingsPurpose.BATTERY),
        )
        BatteryVendor.ASUS -> listOf(
            target("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity", VendorSettingsPurpose.AUTOSTART),
            target("com.asus.mobilemanager", "com.asus.mobilemanager.powersaver.PowerSaverSettingsActivity", VendorSettingsPurpose.BATTERY),
            target("com.asus.mobilemanager", "com.asus.mobilemanager.MainActivity", VendorSettingsPurpose.BATTERY),
        )
        BatteryVendor.NOKIA -> listOf(
            target("com.evenwell.powersaving.g3", "com.evenwell.powersaving.g3.exception.PowerSaverExceptionActivity", VendorSettingsPurpose.BATTERY),
        )
        BatteryVendor.UNKNOWN -> emptyList()
    }

    private fun target(
        packageName: String,
        activityClassName: String,
        purpose: VendorSettingsPurpose,
    ) = VendorSettingsTarget(packageName, activityClassName, purpose)

    /**
     * The full ordered plan for [vendor]: vendor screens first, then the
     * standard Android fallbacks. The direct exemption request comes before
     * the optimisation list (one tap instead of hunting through the list),
     * and the app-details page is the last resort that always exists.
     */
    fun openPlan(vendor: BatteryVendor): List<BatteryOpenStep> =
        vendorTargets(vendor).map { BatteryOpenStep.Vendor(it) } + listOf(
            BatteryOpenStep.Standard(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, withPackageUri = true),
            BatteryOpenStep.Standard(ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, withPackageUri = false),
            BatteryOpenStep.Standard(ACTION_APPLICATION_DETAILS_SETTINGS, withPackageUri = true),
        )

    /** Packages named in the manifest `<queries>` block; keep in sync. */
    fun vendorPackages(): Set<String> =
        BatteryVendor.entries.flatMap { vendorTargets(it) }.map { it.packageName }.toSet()

    /**
     * Tries each step of the plan in order and opens the first screen that
     * exists. Vendor steps are attempted directly (package-visibility rules
     * can hide them from `resolveActivity` even when they open fine), and a
     * missing or non-exported activity simply falls through. The direct
     * exemption request is skipped when the app is already exempt, since
     * the system would show nothing useful for it then.
     *
     * Returns what opened (also logged); opening a screen is all this can
     * promise — whether the user then flips the vendor switch, and what its
     * current state is, cannot be read back.
     */
    fun open(context: Context): BatteryOpenResult {
        val vendor = detectedVendor()
        val alreadyExempt = isIgnoringBatteryOptimizations(context)
        for (step in openPlan(vendor)) {
            val intent = when (step) {
                is BatteryOpenStep.Vendor -> Intent().setComponent(
                    ComponentName(step.target.packageName, step.target.activityClassName),
                )
                is BatteryOpenStep.Standard -> {
                    if (step.action == ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS && alreadyExempt) {
                        AppLogRepository.info(
                            LogSource.APP,
                            "Battery settings: already exempt from optimisation, skipping direct request",
                        )
                        continue
                    }
                    Intent(step.action).apply {
                        if (step.withPackageUri) {
                            data = Uri.parse("package:${context.packageName}")
                        }
                    }
                }
            }
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val description = when (step) {
                is BatteryOpenStep.Vendor -> step.target.component
                is BatteryOpenStep.Standard -> step.action
            }
            // Standard actions are public; only start one the system resolves.
            if (step is BatteryOpenStep.Standard && !resolves(context, intent)) {
                AppLogRepository.info(LogSource.APP, "Battery settings: $description does not resolve, trying next")
                continue
            }
            try {
                context.startActivity(intent)
                AppLogRepository.info(
                    LogSource.APP,
                    "Battery settings: opened $description (maker=${detectedMakerLabel()}, vendor=$vendor)",
                )
                return BatteryOpenResult(opened = description, vendor = vendor)
            } catch (error: ActivityNotFoundException) {
                AppLogRepository.info(LogSource.APP, "Battery settings: $description not present, trying next")
            } catch (error: SecurityException) {
                AppLogRepository.info(LogSource.APP, "Battery settings: $description not exported, trying next")
            } catch (error: RuntimeException) {
                AppLogRepository.warning(LogSource.APP, "Battery settings: $description failed to open", error)
            }
        }
        AppLogRepository.warning(
            LogSource.APP,
            "Battery settings: no vendor or standard screen could be opened (maker=${detectedMakerLabel()}, vendor=$vendor)",
        )
        return BatteryOpenResult(opened = null, vendor = vendor)
    }

    private fun resolves(context: Context, intent: Intent): Boolean = try {
        @Suppress("DEPRECATION")
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null
    } catch (error: RuntimeException) {
        false
    }

    private fun isIgnoringBatteryOptimizations(context: Context): Boolean = try {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        power?.isIgnoringBatteryOptimizations(context.packageName) == true
    } catch (error: RuntimeException) {
        false
    }
}
