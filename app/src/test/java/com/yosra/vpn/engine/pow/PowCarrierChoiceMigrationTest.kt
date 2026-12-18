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
        val saved = PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2_SAVED).validated()
        assertTrue(saved.savedIpsOnly)
        assertTrue(PowCoreConfig.outerPlan(saved, mci = false).savedIpsOnly)
        val warpV6 = PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_WARP_V6).validated()
        assertEquals("v6", warpV6.masqueIpVersion)
        assertEquals("v6", PowCoreConfig.outerPlan(warpV6, mci = false).ipFor("wireguard"))
        // A hand-picked IP type is not overwritten by migration.
        val kept = PowEngineSettings(
            linkRecipe = PowCoreConfig.RECIPE_WARP_V6,
            masqueIpVersion = "both",
        ).validated()
        assertEquals("both", kept.masqueIpVersion)
    }

    @Test
    fun autoCarrierIsIndependentOfOperatorAndManualChoiceFixesOnlyCarrier() {
        // Auto carrier must not depend on the operator profile: identical
        // equal-test plan on Hamrah Aval and Irancell.
        val mciAuto = PowCoreConfig.outerPlan(
            PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_AUTO), mci = true,
        )
        val irancellAuto = PowCoreConfig.outerPlan(
            PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_AUTO), mci = false,
        )
        assertEquals(mciAuto.protocols, irancellAuto.protocols)
        assertEquals(mciAuto.masqueTransport, irancellAuto.masqueTransport)
        assertEquals(mciAuto.summary, irancellAuto.summary)
        assertEquals(listOf("masque"), mciAuto.protocols)
        assertEquals("h2", mciAuto.masqueTransport)
        assertEquals("both", mciAuto.ipFor("masque"))
        assertTrue(mciAuto.autoCarrier)
        assertTrue(irancellAuto.autoCarrier)
        // Manual carrier wins on either operator profile.
        val h3OnMci = PowCoreConfig.outerPlan(
            PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_MASQUE_H3), mci = true,
        )
        assertEquals("h3", h3OnMci.masqueTransport)
        val wg = PowCoreConfig.outerPlan(
            PowEngineSettings(
                carrierChoice = PowCoreConfig.CHOICE_WIREGUARD,
                masqueIpVersion = "v6",
            ),
            mci = true,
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
            flippedCarrier = "h3",
        )
        assertEquals(PowCoreConfig.CHOICE_MASQUE_H3, flipped.carrierChoice)
    }
}
