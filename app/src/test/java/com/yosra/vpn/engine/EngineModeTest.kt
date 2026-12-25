// YosraVpn engine selection.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.engine

import com.yosra.vpn.core.ConnectionState
import com.yosra.vpn.vpn.ExitIpInfoRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineModeTest {
    @Test
    fun unknownStoredValueFallsBackToXray() {
        assertEquals(EngineMode.XRAY_CF, EngineMode.fromStored(null))
        assertEquals(EngineMode.XRAY_CF, EngineMode.fromStored(""))
        assertEquals(EngineMode.XRAY_CF, EngineMode.fromStored("cloudflare"))
        assertEquals(EngineMode.XRAY_CF, EngineMode.fromStored("xray_cf"))
        assertEquals(EngineMode.TOR_WEBTUNNEL, EngineMode.fromStored("tor_webtunnel"))
        assertEquals(EngineMode.TOR_WEBTUNNEL, EngineMode.fromStored("TOR_WEBTUNNEL"))
        assertEquals(EngineMode.Yosra_POW, EngineMode.fromStored("yosra_pow"))
        assertEquals(EngineMode.Yosra_POW, EngineMode.fromStored("Yosra_POW"))
        assertEquals(EngineMode.OPENVPN, EngineMode.fromStored("openvpn"))
        assertEquals(EngineMode.WIREGUARD, EngineMode.fromStored("wireguard"))
        assertTrue(EngineMode.OPENVPN.isPersonal)
        assertTrue(EngineMode.WIREGUARD.isPersonal)
        assertFalse(EngineMode.XRAY_CF.isPersonal)
    }

    @Test
    fun engineFlagsAreExclusive() {
        assertTrue(EngineMode.XRAY_CF.isXray)
        assertFalse(EngineMode.XRAY_CF.isTor)
        assertFalse(EngineMode.XRAY_CF.isPow)
        assertTrue(EngineMode.TOR_WEBTUNNEL.isTor)
        assertFalse(EngineMode.TOR_WEBTUNNEL.isXray)
        assertFalse(EngineMode.TOR_WEBTUNNEL.isPow)
        assertTrue(EngineMode.Yosra_POW.isPow)
        assertFalse(EngineMode.Yosra_POW.isXray)
        assertFalse(EngineMode.Yosra_POW.isTor)
    }

    @Test
    fun engineCanChangeOnlyWhenIdle() {
        assertTrue(canChangeEngineMode(ConnectionState.DISCONNECTED))
        assertTrue(canChangeEngineMode(ConnectionState.ERROR))
        assertFalse(canChangeEngineMode(ConnectionState.CONNECTING))
        assertFalse(canChangeEngineMode(ConnectionState.CONNECTED))
        assertFalse(canChangeEngineMode(ConnectionState.DISCONNECTING))
    }

    @Test
    fun toggledCyclesAllEnginesAndDirectMigratesToEow() {
        assertEquals(EngineMode.TOR_WEBTUNNEL, EngineMode.XRAY_CF.toggled())
        assertEquals(EngineMode.Yosra_POW, EngineMode.TOR_WEBTUNNEL.toggled())
        assertEquals(EngineMode.OPENVPN, EngineMode.Yosra_POW.toggled())
        assertEquals(EngineMode.WIREGUARD, EngineMode.OPENVPN.toggled())
        assertEquals(EngineMode.XRAY_CF, EngineMode.WIREGUARD.toggled())
        assertEquals(EngineMode.Yosra_POW, EngineMode.fromStored("yosra_direct"))
        assertEquals(EngineMode.Yosra_POW, EngineMode.fromStored("YOSRA_DIRECT"))
        assertEquals(EngineMode.Yosra_POW, EngineMode.fromStored("act_hitch"))
    }

    @Test
    fun eowNeedsAndroid10AndXrayTorRemainBelowIt() {
        assertEquals(29, EngineMode.EOW_MIN_SDK)
        // Android 7-9 (API 24-28): EoW unavailable, Xray/Tor remain.
        for (sdk in 24..28) {
            assertFalse("sdk $sdk", EngineMode.Yosra_POW.isAvailableOn(sdk))
            assertTrue("sdk $sdk", EngineMode.XRAY_CF.isAvailableOn(sdk))
            assertTrue("sdk $sdk", EngineMode.TOR_WEBTUNNEL.isAvailableOn(sdk))
        }
        for (sdk in listOf(29, 35)) {
            assertTrue("sdk $sdk", EngineMode.Yosra_POW.isAvailableOn(sdk))
            assertTrue("sdk $sdk", EngineMode.XRAY_CF.isAvailableOn(sdk))
            assertTrue("sdk $sdk", EngineMode.TOR_WEBTUNNEL.isAvailableOn(sdk))
        }
    }

    @Test
    fun torExitLookupDoesNotReuseXrayProfileCache() {
        assertEquals(
            "${ExitIpInfoRepository.TOR_LOOKUP_ID}:auto",
            ExitIpInfoRepository.lookupId("builtin:mci", torEngine = true),
        )
        assertEquals(
            "${ExitIpInfoRepository.TOR_LOOKUP_ID}:de",
            ExitIpInfoRepository.lookupId("builtin:mci", torEngine = true, "DE"),
        )
        assertEquals("builtin:mci", ExitIpInfoRepository.lookupId("builtin:mci", torEngine = false))
        assertEquals(
            "${ExitIpInfoRepository.POW_LOOKUP_ID}:auto",
            ExitIpInfoRepository.lookupId("builtin:mci", torEngine = false, powEngine = true),
        )
    }
}
