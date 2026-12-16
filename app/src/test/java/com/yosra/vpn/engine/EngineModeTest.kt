// Yosra Direct integration additions.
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
    fun toggledCyclesAllFourEngines() {
        assertEquals(EngineMode.TOR_WEBTUNNEL, EngineMode.XRAY_CF.toggled())
        assertEquals(EngineMode.Yosra_POW, EngineMode.TOR_WEBTUNNEL.toggled())
        assertEquals(EngineMode.Yosra_DIRECT, EngineMode.Yosra_POW.toggled())
        assertEquals(EngineMode.XRAY_CF, EngineMode.Yosra_DIRECT.toggled())
        assertEquals(EngineMode.Yosra_DIRECT, EngineMode.fromStored("yosra_direct"))
        assertEquals(EngineMode.Yosra_DIRECT, EngineMode.fromStored("act_hitch"))
        assertTrue(EngineMode.Yosra_DIRECT.isDirect)
        assertFalse(EngineMode.Yosra_DIRECT.isXray)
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
