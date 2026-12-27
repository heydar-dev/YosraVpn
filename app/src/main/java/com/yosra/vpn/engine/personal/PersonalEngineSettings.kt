package com.yosra.vpn.engine.personal

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    /** User's own Proton OpenVPN credentials; on-device only, never logged. */
    val protonUsername: String = "",
    val protonPassword: String = "",
    /** Proton connection type: "auto", "tcp" or "udp". */
    val protonProtocol: String = "auto",
    /** Chosen Proton country (English catalog name); empty = automatic. */
    val protonCountry: String = "",
    /** Hostname of the server the last country/auto test picked. */
    val protonServerHostname: String = "",
    val protonFreeOnly: Boolean = true,
    /** Protocol the picked server actually answered on ("tcp"/"udp"). */
    val protonServerProtocol: String = "",
    /** Measured latency of the picked server; 0 = not measured yet. */
    val protonServerLatencyMs: Long = 0,
    /** Ranked reachable candidates "hostname|protocol;…" for speed ranking. */
    val protonCandidates: String = "",
    /** Proton speed ranking, own settings like WARP: fast/best/off. */
    val protonSpeedRanking: String = "fast",
    /** Minimum acceptable Proton speed in KB/s (600 = 0.6 MB/s). */
    val protonSpeedMinKbps: Int = 600,
    /** Servers that handshook but carried no data: "hostname|proto|epochMs;…".
     *  Never retried first; deprioritised for 30 minutes. */
    val protonNoDataServers: String = "",
    /** Persistent handshake ordering memory:
     *  "hostname|proto|ip|score|epochMs;…" score -3..3. Servers and
     *  /24 subnets that handshook before go first next time; handshake
     *  failures sink (never a permanent blacklist). */
    val protonServerScores: String = "",
    /** Servers that actually passed DATA (not just handshake):
     *  "hostname|proto|ip|country|lastVerifiedMs|totalRxBytes;…".
     *  Tried first on reconnect, before any full probe/rescan. */
    val protonDataVerifiedServers: String = "",
) {
    fun validated(): PersonalEngineSettings = copy(
        junkCount = junkCount.coerceIn(1, 128),
        junkMinSize = junkMinSize.coerceIn(1, 1280),
        junkMaxSize = junkMaxSize.coerceIn(junkMinSize.coerceIn(1, 1280), 1280),
        protonProtocol = protonProtocol.lowercase()
            .takeIf { it == "tcp" || it == "udp" } ?: "auto",
        protonSpeedRanking = protonSpeedRanking.lowercase()
            .takeIf { it == "best" || it == "off" } ?: "fast",
        protonSpeedMinKbps = protonSpeedMinKbps.coerceIn(100, 10000),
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

    /** Single source of truth: home, Proton settings and the country
     *  picker all collect this flow, so every change shows everywhere. */
    val settings: StateFlow<PersonalEngineSettings> = mutableSettings.asStateFlow()

    init {
        // Catalog v2 migration: an old stored server/candidate selection
        // (built by the pre-test, possibly on UDP port 80) must never
        // survive an upgrade. Credentials and chosen country are kept;
        // the server is re-picked by real handshakes during connection.
        if (prefs.getInt(KEY_CATALOG_VERSION, 0) < 2) {
            prefs.edit()
                .putInt(KEY_CATALOG_VERSION, 2)
                .remove(KEY_PROTON_SERVER)
                .remove(KEY_PROTON_SERVER_PROTOCOL)
                .remove(KEY_PROTON_SERVER_LATENCY)
                .remove(KEY_PROTON_CANDIDATES)
                .apply()
        }
        mutableSettings.value = read()
    }

    fun snapshot(): PersonalEngineSettings = mutableSettings.value

    private fun read(): PersonalEngineSettings = PersonalEngineSettings(
        amneziaJunkEnabled = prefs.getBoolean(KEY_JUNK_ENABLED, true),
        junkCount = prefs.getInt(KEY_JC, 4),
        junkMinSize = prefs.getInt(KEY_JMIN, 40),
        junkMaxSize = prefs.getInt(KEY_JMAX, 70),
        protonUsername = prefs.getString(KEY_PROTON_USER, "").orEmpty(),
        protonPassword = prefs.getString(KEY_PROTON_PASS, "").orEmpty(),
        protonProtocol = prefs.getString(KEY_PROTON_PROTOCOL, "auto").orEmpty(),
        protonCountry = prefs.getString(KEY_PROTON_COUNTRY, "").orEmpty(),
        protonServerHostname = prefs.getString(KEY_PROTON_SERVER, "").orEmpty(),
        protonFreeOnly = prefs.getBoolean(KEY_PROTON_FREE_ONLY, true),
        protonServerProtocol = prefs.getString(KEY_PROTON_SERVER_PROTOCOL, "").orEmpty(),
        protonServerLatencyMs = prefs.getLong(KEY_PROTON_SERVER_LATENCY, 0),
        protonCandidates = prefs.getString(KEY_PROTON_CANDIDATES, "").orEmpty(),
        protonNoDataServers = prefs.getString(KEY_PROTON_NO_DATA, "").orEmpty(),
        protonServerScores = prefs.getString(KEY_PROTON_SCORES, "").orEmpty(),
        protonDataVerifiedServers = prefs.getString(KEY_PROTON_DATA_VERIFIED, "").orEmpty(),
        protonSpeedRanking = prefs.getString(KEY_PROTON_SPEED_RANKING, "fast").orEmpty(),
        protonSpeedMinKbps = prefs.getInt(KEY_PROTON_SPEED_MIN, 600),
    ).validated()

    fun save(settings: PersonalEngineSettings) {
        val v = settings.validated()
        mutableSettings.value = v
        prefs.edit()
            .putBoolean(KEY_JUNK_ENABLED, v.amneziaJunkEnabled)
            .putInt(KEY_JC, v.junkCount)
            .putInt(KEY_JMIN, v.junkMinSize)
            .putInt(KEY_JMAX, v.junkMaxSize)
            .putString(KEY_PROTON_USER, v.protonUsername.trim())
            .putString(KEY_PROTON_PASS, v.protonPassword)
            .putString(KEY_PROTON_PROTOCOL, v.protonProtocol)
            .putString(KEY_PROTON_COUNTRY, v.protonCountry)
            .putString(KEY_PROTON_SERVER, v.protonServerHostname)
            .putBoolean(KEY_PROTON_FREE_ONLY, v.protonFreeOnly)
            .putString(KEY_PROTON_SERVER_PROTOCOL, v.protonServerProtocol)
            .putLong(KEY_PROTON_SERVER_LATENCY, v.protonServerLatencyMs)
            .putString(KEY_PROTON_CANDIDATES, v.protonCandidates)
            .putString(KEY_PROTON_NO_DATA, v.protonNoDataServers)
            .putString(KEY_PROTON_SCORES, v.protonServerScores)
            .putString(KEY_PROTON_DATA_VERIFIED, v.protonDataVerifiedServers)
            .putString(KEY_PROTON_SPEED_RANKING, v.protonSpeedRanking)
            .putInt(KEY_PROTON_SPEED_MIN, v.protonSpeedMinKbps)
            .apply()
    }

    companion object {
        private val mutableSettings = MutableStateFlow(PersonalEngineSettings())

        @Volatile private var instance: PersonalEngineStore? = null

        fun get(context: Context): PersonalEngineStore =
            instance ?: synchronized(this) {
                instance ?: PersonalEngineStore(context.applicationContext).also { instance = it }
            }

        const val PREFS = "yosra_personal_engine"
        const val KEY_JUNK_ENABLED = "amnezia_junk_enabled"
        const val KEY_JC = "amnezia_jc"
        const val KEY_JMIN = "amnezia_jmin"
        const val KEY_JMAX = "amnezia_jmax"
        const val KEY_PROTON_USER = "proton_ovpn_username"
        const val KEY_PROTON_PASS = "proton_ovpn_password"
        const val KEY_PROTON_PROTOCOL = "proton_protocol"
        const val KEY_PROTON_COUNTRY = "proton_country"
        const val KEY_PROTON_SERVER = "proton_server_hostname"
        const val KEY_PROTON_FREE_ONLY = "proton_free_only"
        const val KEY_PROTON_SERVER_PROTOCOL = "proton_server_protocol"
        const val KEY_PROTON_SERVER_LATENCY = "proton_server_latency_ms"
        const val KEY_PROTON_CANDIDATES = "proton_candidates"
        const val KEY_PROTON_NO_DATA = "proton_no_data_servers"
        const val KEY_PROTON_SCORES = "proton_server_scores"
        const val KEY_PROTON_DATA_VERIFIED = "proton_data_verified_servers"
        const val KEY_PROTON_SPEED_RANKING = "proton_speed_ranking"
        const val KEY_PROTON_SPEED_MIN = "proton_speed_min_kbps"
        const val KEY_CATALOG_VERSION = "proton_catalog_version"
    }
}
