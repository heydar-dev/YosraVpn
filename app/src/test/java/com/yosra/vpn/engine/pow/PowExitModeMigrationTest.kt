package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowExitModeMigrationTest {
    @Test
    fun newExitModesValidateAndSyncChainPsiphon() {
        val riseup = PowEngineSettings(exitMode = "riseup", riseupCountry = "NL").validated()
        assertEquals(PowEngineSettings.EXIT_RISEUP, riseup.exitMode)
        assertEquals("nl", riseup.riseupCountry)
        assertTrue(riseup.usesGateExit)
        assertFalse(riseup.chainPsiphon)
        assertEquals("nl", riseup.requestedExitCountry)

        val gate = PowEngineSettings(exitMode = "vpngate", gateCountry = "JP", gateCacheHours = 24)
            .validated()
        assertEquals(PowEngineSettings.EXIT_VPNGATE, gate.exitMode)
        assertEquals("jp", gate.gateCountry)
        assertEquals(24, gate.gateCacheHours)
        assertTrue(gate.usesGateExit)
        assertEquals("jp", gate.requestedExitCountry)

        // Old modes keep their meaning; unknown values fall back to the chain.
        assertTrue(PowEngineSettings(exitMode = "chain").validated().chainPsiphon)
        assertTrue(PowEngineSettings(exitMode = "psiphon").validated().chainPsiphon)
        assertFalse(PowEngineSettings(exitMode = "warp").validated().chainPsiphon)
        assertEquals(
            PowEngineSettings.EXIT_CHAIN,
            PowEngineSettings(exitMode = "bogus").validated().exitMode,
        )
        // A stray cache window lands back on the default.
        assertEquals(
            PowEngineSettings.GATE_CACHE_DEFAULT_HOURS,
            PowEngineSettings(gateCacheHours = 3).validated().gateCacheHours,
        )
    }

    @Test
    fun legacyDirectExitMovesIntoEow() {
        val moved = PowEngineSettings.DEFAULT.withLegacyDirectExit("riseup", "fr", "jp", 1)
        assertEquals(PowEngineSettings.EXIT_RISEUP, moved.exitMode)
        assertEquals("fr", moved.riseupCountry)
        assertEquals("jp", moved.gateCountry)
        assertEquals(1, moved.gateCacheHours)

        val movedGate = PowEngineSettings.DEFAULT.withLegacyDirectExit("vpngate", "", "de", 6)
        assertEquals(PowEngineSettings.EXIT_VPNGATE, movedGate.exitMode)
        assertEquals("de", movedGate.gateCountry)

        // Direct automatic / Psiphon never override the EoW default chain.
        for (provider in listOf("automatic", "psiphon", null, "bogus")) {
            val kept = PowEngineSettings.DEFAULT.withLegacyDirectExit(provider, "fr", "jp", 6)
            assertEquals(provider, PowEngineSettings.EXIT_CHAIN, kept.exitMode)
            // Countries still carry over for when the user picks the exit.
            assertEquals("fr", kept.riseupCountry)
        }
    }

    @Test
    fun legacyDirectExitNeverHijacksAHandPickedEowExit() {
        val warp = PowEngineSettings(exitMode = "warp", riseupCountry = "ca")
            .withLegacyDirectExit("riseup", "fr", "jp", 24)
        assertEquals(PowEngineSettings.EXIT_WARP, warp.exitMode)
        // EoW's own country wins; the empty gate country still fills in.
        assertEquals("ca", warp.riseupCountry)
        assertEquals("jp", warp.gateCountry)
    }
}
