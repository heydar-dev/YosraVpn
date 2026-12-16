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
        assertTrue(DirectEngineSettings.DEFAULT.wireGuardOverDirect)
        assertFalse(DirectEngineSettings.DEFAULT.openRung)
    }

    @Test
    fun storedModeTakesPrecedenceOverLegacySwitch() {
        assertEquals(DirectScanMode.BALANCED, DirectScanMode.fromStored(null))
        assertEquals(DirectScanMode.DEEP, DirectScanMode.fromStored(null, legacyRangeScan = true))
        assertEquals(DirectScanMode.TURBO, DirectScanMode.fromStored("turbo", legacyRangeScan = true))
    }
}
