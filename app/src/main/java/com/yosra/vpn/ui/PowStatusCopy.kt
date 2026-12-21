package com.yosra.vpn.ui

import com.yosra.vpn.engine.pow.PowCoreConfig
import com.yosra.vpn.engine.pow.PowPhase

internal object PowStatusCopy {
    fun h3ScanStage(persian: Boolean, text: String): String? {
        val stage = text.removePrefix("${PowCoreConfig.H3_NEW_METHOD_LABEL}: ")
        if (stage == text) return null
        if (!persian) return when {
            stage.startsWith("Selected IP ") -> "Selected IP"
            stage.startsWith("H2 carrier ") -> "H2 carrier · inner H3"
            else -> ConciseStepCopy.shortenDetail(stage, maxChars = 80)
        }
        return when {
            stage == "Scanning IP addresses" -> "در حال جست‌وجوی آی‌پی"
            stage == "Testing tunnel traffic" -> "در حال آزمایش ترافیک تونل"
            stage == "Comparing responsive IPs" -> "در حال مقایسهٔ آی‌پی‌های پاسخ‌گو"
            stage.startsWith("Selected IP ") -> "آی‌پی انتخاب شد"
            stage.startsWith("H2 carrier ") ->
                "حامل ${homeLtr("H2")} · ${homeLtr("H3")} داخلی"
            stage.startsWith("No usable IP found") -> when {
                stage.contains("stage C IP payload") ->
                    "تونل داخلی وصل شد، ولی ترافیک واقعی رد نشد"
                stage.contains("stage H2 carrier") -> "حامل ${homeLtr("H2")} وصل نشد"
                stage.contains("stage A/B inner startup") ->
                    "تونل داخلی ${homeLtr("H3")} شروع نشد"
                else -> "آی‌پی قابل استفاده پیدا نشد"
            }
            else -> null
        }
    }

    fun connectingHint(
        persian: Boolean,
        percent: Int,
        phase: PowPhase,
        detail: String,
        showRouteProgress: Boolean,
    ): String {
        val trimmed = detail.trim()
        h3ScanStage(persian, trimmed)?.let { return it }
        if (persian) return persianDetail(trimmed, phase, percent, showRouteProgress)
        if (trimmed.isNotEmpty()) return ConciseStepCopy.shortenDetail(trimmed, maxChars = 80)
        return when (phase) {
            PowPhase.OUTER -> "Connecting..."
            PowPhase.INNER -> "Starting secure tunnel..."
            PowPhase.BRIDGING -> "Almost ready..."
            else -> "Connecting Yosra EoW..."
        }
    }

    fun errorHint(persian: Boolean, detail: String): String? {
        if (detail.isBlank()) return null
        return if (persian) {
            persianDetail(detail, PowPhase.FAILED, 0, false)
        } else {
            ConciseStepCopy.shortenDetail(detail, maxChars = 96)
        }
    }

    private fun persianDetail(
        detail: String,
        phase: PowPhase,
        percent: Int,
        showRouteProgress: Boolean,
    ): String {
        val trimmed = detail.trim()
        return when {
            trimmed.startsWith("Connecting MASQUE") -> "دارم به ${homeLtr("MASQUE")} وصل میشم"
            trimmed.startsWith("Connecting WireGuard") -> "دارم به ${homeLtr("WireGuard")} وصل میشم"
            trimmed.startsWith("Connecting WoW") -> "دارم به ${homeLtr("WoW")} وصل میشم"
            trimmed.startsWith("Starting Psiphon") -> "دارم تونل امن رو روشن می‌کنم"
            trimmed.startsWith("Starting RiseupVPN exit") -> "دارم خروجی ${homeLtr("RiseupVPN")} رو روی وارپ روشن می‌کنم"
            trimmed.startsWith("Starting VPN Gate exit") -> "دارم خروجی ${homeLtr("VPN Gate")} رو روی وارپ روشن می‌کنم"
            trimmed.contains("exit verified:") -> "خروجی تأیید شد"
            trimmed.startsWith("Measuring download speed") -> "دارم سرعت دانلود رو می‌سنجم"
            trimmed.startsWith("Trying") -> "نشد، دارم راه بعدی رو امتحان می‌کنم"
            trimmed.startsWith("Routing device") -> "دارم اینترنت گوشیت رو وصل می‌کنم"
            trimmed.startsWith("Yosra EoW ready") -> "${homeLtr("Yosra EoW")} وصله، برو حالشو ببر"
            trimmed.startsWith("Starting Yosra EoW") -> "دارم ${homeLtr("Yosra EoW")} رو روشن می‌کنم"
            trimmed.startsWith("Creating device") -> "دارم ${homeLtr("VPN")} گوشیت رو می‌سازم"
            trimmed.startsWith("SIM changed") -> "سیم‌کارت عوض شد؛ دارم دوباره وصل می‌کنم…"
            trimmed.startsWith("Reconnecting after") -> "دارم دوباره وصل میشم..."
            trimmed.startsWith("Reconnecting") -> "دارم دوباره وصل میشم"
            trimmed.contains("exit failed for requested country") ->
                "خروجی در کشور انتخابی وصل نشد"
            trimmed.contains("STUN opener") -> "بازکننده ${homeLtr("STUN")} ارسال شد"
            trimmed.isNotEmpty() -> homeLtr(ConciseStepCopy.shortenDetail(trimmed, maxChars = 80))
            phase == PowPhase.OUTER -> "دارم وصل میشم..."
            phase == PowPhase.INNER -> "یه لحظه، دارم تونل رو راه میندازم..."
            percent in 1..99 -> "${homeLtr("Yosra EoW")} $percent% ..."
            showRouteProgress -> "دارم ${homeLtr("Yosra EoW")} رو روشن می‌کنم..."
            else -> "دارم ${homeLtr("Yosra EoW")} رو روشن می‌کنم..."
        }
    }
}
