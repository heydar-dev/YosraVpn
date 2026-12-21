package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowCarrierChoiceMigrationTest {
    @Test
    fun legacyRecipesMigrateToSeparateCarrierChoice() {
        val cases = mapOf(
            PowCoreConfig.RECIPE_AUTO to PowCoreConfig.CHOICE_AUTO,
            PowCoreConfig.RECIPE_MASQUE_H2 to PowCoreConfig.CHOICE_MASQUE_H2,
            PowCoreConfig.RECIPE_MASQUE_H3 to PowCoreConfig.CHOICE_MASQUE_H3,
            PowCoreConfig.RECIPE_MASQUE_H3_OVER_H2 to PowCoreConfig.CHOICE_MASQUE_H3_OVER_H2,
            PowCoreConfig.RECIPE_MASQUE_H3_EXPERIMENTAL to PowCoreConfig.CHOICE_MASQUE_H3_EXPERIMENTAL,
            PowCoreConfig.RECIPE_MASQUE_H2_SPLIT to PowCoreConfig.CHOICE_MASQUE_H2,
            PowCoreConfig.RECIPE_MASQUE_H2_SAVED to PowCoreConfig.CHOICE_MASQUE_H2,
            PowCoreConfig.RECIPE_WARP_V6 to PowCoreConfig.CHOICE_WIREGUARD,
            PowCoreConfig.RECIPE_WARP_ANY to PowCoreConfig.CHOICE_WIREGUARD,
            PowCoreConfig.RECIPE_WOW_V6 to PowCoreConfig.CHOICE_WOW,
            PowCoreConfig.RECIPE_WOW_ANY to PowCoreConfig.CHOICE_WOW,
        )
        for ((recipe, choice) in cases) {
            val migrated = PowEngineSettings(linkRecipe = recipe).validated()
            assertEquals(recipe, choice, migrated.carrierChoice)
            // Idempotent: validating again changes nothing.
            assertEquals(migrated, migrated.validated())
        }
    }

    @Test
    fun bundledPartsReturnToTheirOwnSettings() {
        val split = PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2_SPLIT).validated()
        assertEquals(PowEngineSettings.H2_FRAG_ON, split.h2FragmentMode)
        assertEquals("v4", split.masqueIpVersion)
        // Saved-IPs-only was removed: the old recipe becomes plain
        // MASQUE H2 (saved IPs first, then the scan continues).
        val saved = PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2_SAVED).validated()
        assertEquals(PowCoreConfig.CHOICE_MASQUE_H2, saved.carrierChoice)
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H2, saved.linkRecipe)
        assertEquals("MASQUE HTTP/2", PowCoreConfig.outerPlan(saved).summary)
        val warpV6 = PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_WARP_V6).validated()
        assertEquals("v6", warpV6.masqueIpVersion)
        assertEquals("v6", PowCoreConfig.outerPlan(warpV6).ipFor("wireguard"))
        // A hand-picked IP type is not overwritten by migration.
        val kept = PowEngineSettings(
            linkRecipe = PowCoreConfig.RECIPE_WARP_V6,
            masqueIpVersion = "both",
        ).validated()
        assertEquals("both", kept.masqueIpVersion)
    }

    @Test
    fun autoCarrierStartsH3FirstAndManualChoiceFixesOnlyCarrier() {
        // Auto carrier: H3 first, H2 fallback.
        val mciAuto = PowCoreConfig.outerPlan(
            PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_AUTO),
        )
        val irancellAuto = PowCoreConfig.outerPlan(
            PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_AUTO),
        )
        assertEquals(mciAuto.protocols, irancellAuto.protocols)
        assertEquals(mciAuto.masqueTransport, irancellAuto.masqueTransport)
        assertEquals(mciAuto.summary, irancellAuto.summary)
        assertEquals(listOf("masque"), mciAuto.protocols)
        assertEquals("h3", mciAuto.masqueTransport)
        assertEquals("both", mciAuto.ipFor("masque"))
        assertTrue(mciAuto.autoCarrier)
        assertTrue(irancellAuto.autoCarrier)
        assertEquals(listOf("h3", "h2"), PowCarrierFlip.AUTO_CARRIER_ORDER)
        assertEquals("h3", PowCarrierFlip.initialAutoCarrier())
        assertEquals("h2", PowCarrierFlip.autoFallbackCarrier("h3"))
        // H3 failure falls back to a fixed H2 attempt.
        val fallback = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_AUTO),
            flippedCarrier = PowCarrierFlip.autoFallbackCarrier(PowCarrierFlip.initialAutoCarrier()),
        )
        assertEquals(PowCoreConfig.CHOICE_MASQUE_H2, fallback.carrierChoice)
        assertEquals("h2", PowCoreConfig.outerPlan(fallback).masqueTransport)
        assertFalse(PowCoreConfig.outerPlan(fallback).autoCarrier)
        // Manual carrier choice is fixed.
        val h3OnMci = PowCoreConfig.outerPlan(
            PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_MASQUE_H3),
        )
        assertEquals("h3", h3OnMci.masqueTransport)
        val wg = PowCoreConfig.outerPlan(
            PowEngineSettings(
                carrierChoice = PowCoreConfig.CHOICE_WIREGUARD,
                masqueIpVersion = "v6",
            ),
        )
        assertEquals(listOf("wireguard"), wg.protocols)
        assertEquals("v6", wg.ipFor("wireguard"))
    }

    @Test
    fun flipOnlyInAutoCarrier() {
        assertTrue(
            PowCarrierFlip.flipAllowed(
                PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_AUTO),
            ),
        )
        for (choice in listOf(
            PowCoreConfig.CHOICE_MASQUE_H2,
            PowCoreConfig.CHOICE_MASQUE_H3,
            PowCoreConfig.CHOICE_WIREGUARD,
            PowCoreConfig.CHOICE_WOW,
        )) {
            assertFalse(
                PowCarrierFlip.flipAllowed(
                    PowEngineSettings(carrierChoice = choice, carrierFlipEnabled = true),
                ),
            )
        }
        val flipped = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_AUTO),
            flippedCarrier = "h2",
        )
        assertEquals(PowCoreConfig.CHOICE_MASQUE_H2, flipped.carrierChoice)
    }
}
