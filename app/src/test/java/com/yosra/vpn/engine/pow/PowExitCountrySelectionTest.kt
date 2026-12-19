package com.yosra.vpn.engine.pow

import com.yosra.vpn.engine.direct.GateRelay
import com.yosra.vpn.engine.direct.filterGateRelays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PowExitCountrySelectionTest {
    @Test
    fun countryPickerWritesTheChosenExitsCountryOnly() {
        val riseup = PowEngineSettings(
            exitMode = PowEngineSettings.EXIT_RISEUP,
            exitCountryCode = "de",
            gateCountry = "jp",
        ).withRequestedExitCountry("NL")
        assertEquals("nl", riseup.riseupCountry)
        assertEquals("nl", riseup.requestedExitCountry)
        // The other exits' countries are untouched.
        assertEquals("de", riseup.exitCountryCode)
        assertEquals("jp", riseup.gateCountry)

        val gate = PowEngineSettings(exitMode = PowEngineSettings.EXIT_VPNGATE)
            .withRequestedExitCountry("JP")
        assertEquals("jp", gate.gateCountry)
        assertEquals("", gate.riseupCountry)
        assertEquals("", gate.exitCountryCode)

        val psiphon = PowEngineSettings(exitMode = PowEngineSettings.EXIT_CHAIN)
            .withRequestedExitCountry("FR")
        assertEquals("fr", psiphon.exitCountryCode)
        assertEquals("fr", psiphon.requestedExitCountry)
    }

    @Test
    fun gateRelaysAreStrictlyFilteredToRequestedCountry() {
        val rows = listOf(
            GateRelay("1.2.3.4", 443, "nl", 1, ""),
            GateRelay("5.6.7.8", 443, "us", 9, ""),
            GateRelay("9.10.11.12", 1194, "NL", 2, ""),
        )
        assertEquals(
            listOf("1.2.3.4", "9.10.11.12"),
            filterGateRelays(rows, "nl", "RiseupVPN").map { it.ip },
        )
        // Automatic keeps every relay.
        assertEquals(3, filterGateRelays(rows, "", "VPN Gate").size)
        // No relay in the requested country: clear failure, no silent fallback.
        assertThrows(IllegalStateException::class.java) {
            filterGateRelays(rows, "de", "RiseupVPN")
        }
    }
}
