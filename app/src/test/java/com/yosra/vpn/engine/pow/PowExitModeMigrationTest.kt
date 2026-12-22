package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EoW exit choices after the official-core migration: Psiphon over WARP
 * (chain), WARP only and Psiphon direct remain. The removed Riseup /
 * VPN Gate OpenVPN exits land on the Psiphon chain; their countries were
 * chosen apart from the Psiphon country and are never transferred.
 */
class PowExitModeMigrationTest {

    @Test
    fun remainingExitModesKeepTheirMeaning() {
        val chain = PowEngineSettings(exitMode = "chain", exitCountryCode = "DE").validated()
        assertEquals("chain", chain.exitMode)
        assertTrue(chain.chainPsiphon)
        assertEquals("de", chain.exitCountryCode)
        assertEquals("de", chain.requestedExitCountry)

        val psiphon = PowEngineSettings(exitMode = "psiphon").validated()
        assertEquals("psiphon", psiphon.exitMode)
        assertTrue(psiphon.chainPsiphon)

        val warp = PowEngineSettings(exitMode = "warp").validated()
        assertEquals("warp", warp.exitMode)
        assertFalse(warp.chainPsiphon)
        // WARP-only asks for no exit country.
        assertEquals("", warp.requestedExitCountry)
    }

    @Test
    fun removedGateExitsLandOnPsiphonChain() {
        for (removed in listOf("riseup", "vpngate", " Riseup ", "VPNGATE")) {
            val migrated = PowEngineSettings(
                exitMode = removed,
                exitCountryCode = "de",
            ).validated()
            assertEquals(removed, "chain", migrated.exitMode)
            assertTrue(removed, migrated.chainPsiphon)
            // The Psiphon country the user chose apart stays exactly as
            // chosen; a removed exit's country never overwrites it.
            assertEquals(removed, "de", migrated.exitCountryCode)
            assertEquals(removed, "de", migrated.requestedExitCountry)
            assertEquals(removed, migrated, migrated.validated())
        }
    }

    @Test
    fun unknownExitModeFallsBackToChain() {
        val migrated = PowEngineSettings(exitMode = "bogus").validated()
        assertEquals("chain", migrated.exitMode)
        assertTrue(migrated.chainPsiphon)
    }

    @Test
    fun countryPickerWritesThePsiphonCountryOnly() {
        val chain = PowEngineSettings(exitMode = "chain").withRequestedExitCountry("FR")
        assertEquals("fr", chain.exitCountryCode)
        assertEquals("fr", chain.requestedExitCountry)

        val psiphon = PowEngineSettings(exitMode = "psiphon").withRequestedExitCountry("NL")
        assertEquals("nl", psiphon.exitCountryCode)
        assertEquals("nl", psiphon.requestedExitCountry)

        // WARP-only has no exit country to write.
        val warp = PowEngineSettings(exitMode = "warp", exitCountryCode = "de")
            .withRequestedExitCountry("JP")
        assertEquals("warp", warp.exitMode)
        assertEquals("", warp.requestedExitCountry)
    }
}
