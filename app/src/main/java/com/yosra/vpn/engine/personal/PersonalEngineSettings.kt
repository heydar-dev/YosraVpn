package com.yosra.vpn.engine.personal

import android.content.Context

/**
 * Amnezia obfuscation for personal WireGuard configs. Plain WireGuard is
 * recognised and dropped on filtered networks; junk packets before the
 * handshake (Jc/Jmin/Jmax, client-side only, the server ignores them)
 * let the same plain server config connect through the AmneziaWG engine.
 * Default on, customisable. Configs that already carry Amnezia params
 * always use their own values.
 */
data class PersonalEngineSettings(
    val amneziaJunkEnabled: Boolean = true,
    val junkCount: Int = 4,
    val junkMinSize: Int = 40,
    val junkMaxSize: Int = 70,
) {
    fun validated(): PersonalEngineSettings = copy(
        junkCount = junkCount.coerceIn(1, 128),
        junkMinSize = junkMinSize.coerceIn(1, 1280),
        junkMaxSize = junkMaxSize.coerceIn(junkMinSize.coerceIn(1, 1280), 1280),
    )

    fun junkParams(): Map<String, String> = if (!amneziaJunkEnabled) {
        emptyMap()
    } else {
        val v = validated()
        mapOf(
            "jc" to v.junkCount.toString(),
            "jmin" to v.junkMinSize.toString(),
            "jmax" to v.junkMaxSize.toString(),
        )
    }
}

class PersonalEngineStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun snapshot(): PersonalEngineSettings = PersonalEngineSettings(
        amneziaJunkEnabled = prefs.getBoolean(KEY_JUNK_ENABLED, true),
        junkCount = prefs.getInt(KEY_JC, 4),
        junkMinSize = prefs.getInt(KEY_JMIN, 40),
        junkMaxSize = prefs.getInt(KEY_JMAX, 70),
    ).validated()

    fun save(settings: PersonalEngineSettings) {
        val v = settings.validated()
        prefs.edit()
            .putBoolean(KEY_JUNK_ENABLED, v.amneziaJunkEnabled)
            .putInt(KEY_JC, v.junkCount)
            .putInt(KEY_JMIN, v.junkMinSize)
            .putInt(KEY_JMAX, v.junkMaxSize)
            .apply()
    }

    private companion object {
        const val PREFS = "yosra_personal_engine"
        const val KEY_JUNK_ENABLED = "amnezia_junk_enabled"
        const val KEY_JC = "amnezia_jc"
        const val KEY_JMIN = "amnezia_jmin"
        const val KEY_JMAX = "amnezia_jmax"
    }
}
