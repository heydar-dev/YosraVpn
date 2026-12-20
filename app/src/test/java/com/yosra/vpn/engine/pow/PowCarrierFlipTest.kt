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
    fun autoH3FirstFallbackAppliesH2RegardlessOfBlackholeSwitch() {
        val flipped = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_AUTO),
            flippedCarrier = "h2",
        )
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H2, flipped.linkRecipe)
        val disabled = PowCarrierFlip.effectiveSettings(
            PowEngineSettings(
                linkRecipe = PowCoreConfig.RECIPE_AUTO,
                carrierFlipEnabled = false,
            ),
            flippedCarrier = "h2",
        )
        // Initial H3-first fallback is inherent to Auto carrier; the switch
        // only governs flipping on blackhole during a live session.
        assertEquals(PowCoreConfig.RECIPE_MASQUE_H2, disabled.linkRecipe)
        assertTrue(PowCarrierFlip.autoCarrier(disabled))
        assertFalse(PowCarrierFlip.flipAllowed(disabled))
    }

    @Test
    fun manualPinNeverFlipsEvenWhenSwitchStoredOn() {
        for (recipe in listOf(
            PowCoreConfig.RECIPE_MASQUE_H2,
            PowCoreConfig.RECIPE_MASQUE_H3,
        )) {
            val pinned = PowEngineSettings(
                linkRecipe = recipe,
                carrierFlipEnabled = true,
            )
            assertFalse(PowCarrierFlip.flipAllowed(pinned))
            assertEquals(
                recipe,
                PowCarrierFlip.effectiveSettings(pinned, flippedCarrier = "h3").linkRecipe,
            )
            assertNull(PowCarrierFlip.carrierAfterBlackhole(pinned, "h2", 5))
        }
        assertTrue(
            PowCarrierFlip.flipAllowed(
                PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_AUTO),
            ),
        )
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
        val auto = PowEngineSettings(linkRecipe = PowCoreConfig.RECIPE_AUTO)
        assertNull(PowCarrierFlip.carrierAfterBlackhole(auto, "h2", 1))
        assertEquals("h3", PowCarrierFlip.carrierAfterBlackhole(auto, "h2", 2))
        assertEquals("h2", PowCarrierFlip.carrierAfterBlackhole(auto, "h3", 3))
        assertNull(
            PowCarrierFlip.carrierAfterBlackhole(
                PowEngineSettings(masqueCarrierMode = "h2"),
                "h2",
                5,
            ),
        )
        assertNull(
            PowCarrierFlip.carrierAfterBlackhole(
                PowEngineSettings(
                    linkRecipe = PowCoreConfig.RECIPE_AUTO,
                    carrierFlipEnabled = false,
                ),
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

class PowCarrierPriorityTest {
    @Test
    fun autoOrderIsH3ThenH2AndManualPinsUntouched() {
        assertEquals(listOf("h3", "h2"), PowCarrierFlip.AUTO_CARRIER_ORDER)
        assertEquals("h3", PowCarrierFlip.carrierOfRecipe(PowCoreConfig.RECIPE_AUTO))
        val auto = PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_AUTO)
        assertEquals("h3", PowCoreConfig.outerPlan(auto).masqueTransport)
        assertEquals(
            "h2",
            PowCoreConfig.outerPlan(
                PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_MASQUE_H2),
            ).masqueTransport,
        )
        assertEquals(
            "h3",
            PowCoreConfig.outerPlan(
                PowEngineSettings(carrierChoice = PowCoreConfig.CHOICE_MASQUE_H3),
            ).masqueTransport,
        )
        // Chained Xray entry fallback reuses the same Auto settings, so it
        // also starts H3-first.
        val chainFallback = auto.copy(chainExitBehindWarp = true).validated()
        assertEquals("h3", PowCoreConfig.outerPlan(chainFallback).masqueTransport)
        assertTrue(PowCoreConfig.outerPlan(chainFallback).autoCarrier)
    }
}
