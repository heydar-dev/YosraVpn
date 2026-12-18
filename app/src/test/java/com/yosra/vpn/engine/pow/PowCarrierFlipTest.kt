package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowCarrierFlipTest {
    @Test
    fun legacyPinnedCarrierMigratesIntoRecipeAndDisablesFlip() {
        val h3 = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(masqueCarrierMode = "h3"),
            flippedCarrier = null,
        )
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H3, h3.linkRecipe)
        assertEquals("auto", h3.masqueCarrierMode)
        assertFalse(h3.carrierFlipEnabled)
        val h2 = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(
                linkRecipe = PowCoreConfig.RECIPE_MASQUE_H3,
                masqueCarrierMode = "h2",
            ),
            flippedCarrier = "h3",
        )
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H2, h2.linkRecipe)
    }

    @Test
    fun autoAppliesFlippedCarrierOnlyWhenFlipEnabled() {
        val flipped = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(),
            flippedCarrier = "h3",
        )
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H3, flipped.linkRecipe)
        val disabled = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(carrierFlipEnabled = false),
            flippedCarrier = "h3",
        )
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H2, disabled.linkRecipe)
    }

    @Test
    fun nonMasqueAndSpecialisedRecipesUntouched() {
        val warp = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(
                linkRecipe = PowCoreConfig.RECIPE_WARP_ANY,
                masqueCarrierMode = "h3",
            ),
            flippedCarrier = "h3",
        )
        assertEquals(PowCoreConfig.RECIPE_WARP_ANY, warp.linkRecipe)
        val split = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(
                linkRecipe = PowCoreConfig.RECIPE_MASQUE_H2_SPLIT,
                masqueCarrierMode = "h3",
            ),
            flippedCarrier = null,
        )
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H2_SPLIT, split.linkRecipe)
    }

    @Test
    fun flipNeedsRepeatedBlackholesAndAutoMode() {
        assertNull(PowCarrierFlip.carrierAfterBlackhole(PowEngineSettings(), "h2", 1))
        assertEquals("h3", PowCarrierFlip.carrierAfterBlackhole(PowEngineSettings(), "h2", 2))
        assertEquals("h2", PowCarrierFlip.carrierAfterBlackhole(PowEngineSettings(), "h3", 3))
        assertNull(
            PowCarrierFlip.carrierAfterBlackhole(
                PowEngineSettings(masqueCarrierMode = "h2"),
                "h2",
                5,
            ),
        )
        assertNull(
            PowCarrierFlip.carrierAfterBlackhole(
                PowEngineSettings(carrierFlipEnabled = false),
                "h2",
                5,
            ),
        )
    }

    @Test
    fun carrierModeNormalizesAndDefaults() {
        assertEquals("auto", PowEngineSettings().validated().masqueCarrierMode)
        assertEquals("auto", PowEngineSettings(masqueCarrierMode = "junk").validated().masqueCarrierMode)
        val migrated = PowEngineSettings(masqueCarrierMode = " H3 ").validated()
        assertEquals("auto", migrated.masqueCarrierMode)
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H3, migrated.linkRecipe)
        assertFalse(migrated.carrierFlipEnabled)
        assertTrue(PowEngineSettings().validated().carrierFlipEnabled)
        assertTrue(PowEngineSettings().validated().idleBridgeCheck)
        assertFalse(PowCarrierFlip.flipAllowed(PowEngineSettings(masqueCarrierMode = "h3")))
    }
}
