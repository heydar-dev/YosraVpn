package com.yosra.vpn.settings

import com.yosra.vpn.engine.pow.PowEngineSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Old settings backups after the official-core migration.
 *
 * Dependency: the restore merge itself is private and Context-bound, so
 * this pins the two pure layers an old backup passes through — document
 * migration keeps the file readable, and the values its removed EoW keys
 * carry migrate in PowEngineSettings.validated(), which the restore
 * merge funnels into. A key-level restore test needs the backup cleanup
 * to expose the merge as an internal pure function.
 */
class SettingsBackupMigrationTest {

    private fun typed(type: String, value: Any): JSONObject =
        JSONObject().put("type", type).put("value", value)

    private fun oldBackup(): JSONObject {
        val pow = "yosra_pow_engine_v1/"
        val settings = JSONObject()
            // Removed exits/carriers and removed-feature switches, exactly
            // as a pre-migration backup carries them.
            .put("${pow}exit_mode", typed("string", "riseup"))
            .put("${pow}riseup_country", typed("string", "nl"))
            .put("${pow}gate_country", typed("string", "jp"))
            .put("${pow}gate_cache_hours", typed("int", 24))
            .put("${pow}carrier_choice", typed("string", "wireguard"))
            .put("${pow}link_recipe", typed("string", "warp-v6"))
            .put("${pow}key_fetch", typed("string", "oob"))
            .put("${pow}adv_masque_stun_opener", typed("bool", true))
            .put("${pow}adv_gateway_throughput_ranking", typed("bool", true))
            .put("${pow}adv_parallel_masque_carriers", typed("bool", true))
            .put("${pow}adv_carrier_flip", typed("bool", true))
            .put("${pow}adv_idle_bridge_check", typed("bool", true))
            .put("${pow}adv_masque_data_check", typed("bool", false))
            .put("${pow}adv_masque_validate_secs", typed("int", 20))
            .put("${pow}adv_h2_keepalive_secs", typed("int", 5))
            .put("${pow}adv_h2_keepalive_timeout_secs", typed("int", 10))
            // Surviving choices in the same backup.
            .put("${pow}exit_country", typed("string", "de"))
            .put("${pow}scan_mode", typed("string", "turbo"))
            .put("${pow}adv_masque_h2_sni", typed("string", "auto"))
        return JSONObject()
            .put("format", SettingsBackup.FORMAT)
            .put("schemaVersion", 1)
            .put("appVersionName", "2.1.5")
            .put("createdAt", "2026-12-20T00:00:00+03:30")
            .put("settings", settings)
    }

    @Test
    fun oldBackupDocumentStaysReadable() {
        val migrated = SettingsBackup.migrate(oldBackup())
        assertEquals(SettingsBackup.FORMAT, migrated.optString("format"))
        assertTrue(migrated.optJSONObject("settings") != null)
        val preview = SettingsBackup.preview(migrated)
        assertEquals("2.1.5", preview.versionName)
        assertEquals("2026-12-20T00:00:00+03:30", preview.createdAt)
    }

    @Test
    fun removedBackupValuesMigrateToRemainingChoices() {
        // The values above, as the restore merge hands them to validation:
        // Riseup exit -> Psiphon chain, WireGuard carrier -> Auto MASQUE,
        // and the Psiphon country chosen apart is preserved.
        val restored = PowEngineSettings(
            exitMode = "riseup",
            exitCountryCode = "de",
            carrierChoice = "wireguard",
            scanMode = "turbo",
            masqueH2Sni = "auto",
        ).validated()
        assertEquals("chain", restored.exitMode)
        assertTrue(restored.chainPsiphon)
        assertEquals("de", restored.exitCountryCode)
        assertEquals("auto", restored.carrierChoice)
        assertEquals("turbo", restored.scanMode)
        assertEquals("auto", restored.masqueH2Sni)
        assertEquals(restored, restored.validated())

        // VPN Gate + H3-over-H2 in an old backup land the same way.
        val gate = PowEngineSettings(
            exitMode = "vpngate",
            carrierChoice = "masque-h3-over-h2",
        ).validated()
        assertEquals("chain", gate.exitMode)
        assertEquals("auto", gate.carrierChoice)
    }
}
