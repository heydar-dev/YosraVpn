package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stored carrier choices after the official-core migration. Removed values
 * are the raw strings an old install or backup carries; only Auto, MASQUE
 * H2 and MASQUE H3 remain, and only Auto falls back H3 -> H2.
 */
class PowCarrierChoiceMigrationTest {

    @Test
    fun remainingChoicesKeepTheirMeaning() {
        for (choice in listOf("auto", "masque-h2", "masque-h3")) {
            val migrated = PowEngineSettings(carrierChoice = choice).validated()
            assertEquals(choice, choice, migrated.carrierChoice)
            // Idempotent: validating again changes nothing.
            assertEquals(choice, migrated, migrated.validated())
        }
    }

    @Test
    fun removedChoicesLandOnNearestRemainingCarrier() {
        val cases = mapOf(
            // H3-over-H2 meant "reach H3": Auto tries H3 first, then H2.
            "masque-h3-over-h2" to "auto",
            // Experimental was plain H3: a manual H3 pin, never flipped.
            "masque-h3-experimental" to "masque-h3",
            // WireGuard / WoW meant "connect somehow": Auto MASQUE.
            "wireguard" to "auto",
            "wow" to "auto",
        )
        for ((stored, expected) in cases) {
            val migrated = PowEngineSettings(carrierChoice = stored).validated()
            assertEquals(stored, expected, migrated.carrierChoice)
            assertEquals(stored, migrated, migrated.validated())
        }
    }

    @Test
    fun migrationKeepsTheChosenIpFamily() {
        // The family a removed carrier implied (or the user picked) is kept;
        // migration never silently widens or narrows it.
        val wgV6 = PowEngineSettings(carrierChoice = "wireguard", masqueIpVersion = "v6")
            .validated()
        assertEquals("auto", wgV6.carrierChoice)
        assertEquals("v6", wgV6.masqueIpVersion)
        val wowBoth = PowEngineSettings(carrierChoice = "wow", masqueIpVersion = "both")
            .validated()
        assertEquals("auto", wowBoth.carrierChoice)
        assertEquals("both", wowBoth.masqueIpVersion)
        val overH2V4 = PowEngineSettings(
            carrierChoice = "masque-h3-over-h2",
            masqueIpVersion = "v4",
        ).validated()
        assertEquals("auto", overH2V4.carrierChoice)
        assertEquals("v4", overH2V4.masqueIpVersion)
    }

    @Test
    fun onlyAutoFallsBackAndManualPinsNeverFlip() {
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP3, OfficialAetherCore.Carrier.HTTP2),
            OfficialAetherCore.carrierAttempts(PowEngineSettings(carrierChoice = "auto")),
        )
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP2),
            OfficialAetherCore.carrierAttempts(PowEngineSettings(carrierChoice = "masque-h2")),
        )
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP3),
            OfficialAetherCore.carrierAttempts(PowEngineSettings(carrierChoice = "masque-h3")),
        )
        // The chained Xray entry reuses the same Auto settings, so it also
        // starts H3-first with the H2 fallback.
        val chain = PowEngineSettings(carrierChoice = "auto", chainExitBehindWarp = true)
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP3, OfficialAetherCore.Carrier.HTTP2),
            OfficialAetherCore.carrierAttempts(chain),
        )
    }

    /**
     * Old backups and installs without a carrier_choice carry only the
     * legacy bundled recipe. Dependency: this expresses the old value
     * through the linkRecipe field; if that field is deleted in the
     * settings cleanup, the same raw recipe strings must be migrated by
     * the store/backup reader and this test moved onto that API.
     */
    @Test
    fun legacyRecipesMigrateToRemainingCarriers() {
        val cases = mapOf(
            "auto" to "auto",
            "masque-h2" to "masque-h2",
            "masque-h3" to "masque-h3",
            "masque-h3-over-h2" to "auto",
            "masque-h3-experimental" to "masque-h3",
            "masque-h2-split" to "masque-h2",
            "masque-h2-saved" to "masque-h2",
            "warp-v6" to "auto",
            "warp-any" to "auto",
            "wow-v6" to "auto",
            "wow-any" to "auto",
        )
        for ((recipe, expected) in cases) {
            val migrated = PowEngineSettings(linkRecipe = recipe).validated()
            assertEquals(recipe, expected, migrated.carrierChoice)
            assertEquals(recipe, migrated, migrated.validated())
        }
    }

    @Test
    fun legacyRecipeBundledPartsReturnToTheirOwnSettings() {
        // Split hello: fragment on and IPv4 return to their own settings.
        val split = PowEngineSettings(linkRecipe = "masque-h2-split").validated()
        assertEquals("masque-h2", split.carrierChoice)
        assertEquals(PowEngineSettings.H2_FRAG_ON, split.h2FragmentMode)
        assertEquals("v4", split.masqueIpVersion)
        // Saved-IPs-only was removed earlier: plain MASQUE H2 (the official
        // core tries its saved gateway first, then scans on).
        val saved = PowEngineSettings(linkRecipe = "masque-h2-saved").validated()
        assertEquals("masque-h2", saved.carrierChoice)
        // WireGuard/WoW recipes keep the IP family they implied.
        assertEquals(
            "v6",
            PowEngineSettings(linkRecipe = "warp-v6").validated().masqueIpVersion,
        )
        assertEquals(
            "both",
            PowEngineSettings(linkRecipe = "warp-any").validated().masqueIpVersion,
        )
        assertEquals(
            "v6",
            PowEngineSettings(linkRecipe = "wow-v6").validated().masqueIpVersion,
        )
        // A hand-picked IP type is not overwritten by migration.
        val kept = PowEngineSettings(linkRecipe = "warp-v6", masqueIpVersion = "both")
            .validated()
        assertEquals("both", kept.masqueIpVersion)
        assertTrue(kept.carrierChoice == "auto")
    }
}
