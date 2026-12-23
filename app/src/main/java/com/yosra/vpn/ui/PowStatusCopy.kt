package com.yosra.vpn.ui

import com.yosra.vpn.engine.pow.PowPhase

internal object PowStatusCopy {
    fun connectingHint(
        persian: Boolean,
        percent: Int,
        phase: PowPhase,
        detail: String,
        showRouteProgress: Boolean,
    ): String {
        val trimmed = detail.trim()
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
            trimmed.startsWith("Starting Psiphon") -> "دارم تونل امن رو روشن می‌کنم"
            trimmed.contains("exit verified:") -> "خروجی تأیید شد"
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
            trimmed.startsWith("Gateway scan") -> "دارم گیت‌وی‌ها رو اسکن می‌کنم..."
            trimmed.startsWith("Carrier TLS") -> "دارم هندشیک حامل رو بررسی می‌کنم..."
            trimmed.startsWith("Gateway speed") || trimmed.startsWith("Checking gateway speed") ->
                "دارم سرعت گیت‌وی رو می‌سنجم..."
            trimmed.startsWith("Fast ranking") -> "وصل شدم؛ دارم دنبال حامل سریع‌تر می‌گردم..."
            trimmed.startsWith("WARP") || trimmed.startsWith("MASQUE") ->
                "دارم به ${homeLtr("WARP")} وصل میشم..."
            trimmed.isNotEmpty() -> "دارم وصل میشم..."
            phase == PowPhase.OUTER -> "دارم وصل میشم..."
            phase == PowPhase.INNER -> "یه لحظه، دارم تونل رو راه میندازم..."
            percent in 1..99 -> "${homeLtr("Yosra EoW")} $percent% ..."
            showRouteProgress -> "دارم ${homeLtr("Yosra EoW")} رو روشن می‌کنم..."
            else -> "دارم ${homeLtr("Yosra EoW")} رو روشن می‌کنم..."
        }
    }
}
