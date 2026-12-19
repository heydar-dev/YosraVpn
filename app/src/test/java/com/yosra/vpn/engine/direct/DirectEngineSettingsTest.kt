// YosraVpn Direct Core
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectEngineSettingsTest {
    @Test
    fun defaultsUseDirectWithBalancedSearchAndAutomaticDns() {
        assertEquals(DirectScanMode.BALANCED, DirectEngineSettings.DEFAULT.scanMode)
        assertTrue(DirectEngineSettings.DEFAULT.autoSelectDns)
        // Direct is a plain SNI/ClientHello connection: no WireGuard/MASQUE
        // carrier and no country exit by default.
        assertFalse(DirectEngineSettings.DEFAULT.wireGuardOverDirect)
        assertFalse(DirectEngineSettings.DEFAULT.openRung)
        assertEquals(DirectExitProvider.AUTOMATIC, DirectEngineSettings.DEFAULT.exitProvider)
        assertEquals("", DirectEngineSettings.DEFAULT.requestedCountry)
    }

    @Test
    fun legacyCarrierAndExitChoicesAreNeutralisedButCountriesSurviveForEowMigration() {
        val legacy = DirectEngineSettings.DEFAULT.copy(
            wireGuardOverDirect = true,
            openRung = true,
            exitProvider = DirectExitProvider.RISEUP,
            exitCountryCode = " FI ",
            riseupCountry = "FR",
            gateCountry = "JP",
            openRungCountry = "DE",
        ).validated()
        assertFalse(legacy.wireGuardOverDirect)
        assertFalse(legacy.openRung)
        assertEquals(DirectExitProvider.AUTOMATIC, legacy.exitProvider)
        assertEquals("", legacy.requestedCountry)
        // The country fields themselves stay (normalised) so the one-time
        // EoW migration can still read the old Direct exit choice.
        assertEquals("fi", legacy.exitCountryCode)
        assertEquals("fr", legacy.riseupCountry)
        assertEquals("jp", legacy.gateCountry)
        assertEquals("de", legacy.openRungCountry)
        // Old stored provider ids still parse for backups/migration.
        assertEquals(DirectExitProvider.RISEUP, DirectExitProvider.stored("riseup"))
        assertEquals(DirectExitProvider.VPN_GATE, DirectExitProvider.stored("vpngate"))
        assertEquals(DirectExitProvider.PSIPHON, DirectExitProvider.stored(null, legacyCountry = "de"))
        assertEquals(DirectExitProvider.AUTOMATIC, DirectExitProvider.stored("bogus"))
    }

    @Test
    fun storedModeTakesPrecedenceOverLegacySwitch() {
        assertEquals(DirectScanMode.BALANCED, DirectScanMode.fromStored(null))
        assertEquals(DirectScanMode.DEEP, DirectScanMode.fromStored(null, legacyRangeScan = true))
        assertEquals(DirectScanMode.TURBO, DirectScanMode.fromStored("turbo", legacyRangeScan = true))
    }
}
