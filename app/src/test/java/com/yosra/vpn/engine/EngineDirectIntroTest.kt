// YosraVpn Direct Core
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineDirectIntroTest {
    @Test
    fun firstOpenAfterUpdateUsesDirect() {
        for (stored in EngineMode.entries) {
            assertEquals(EngineMode.Yosra_DIRECT, EngineDirectIntro.resolve(stored, introApplied = false))
        }
    }

    @Test
    fun laterOpensKeepUserChoice() {
        for (stored in EngineMode.entries) {
            assertEquals(stored, EngineDirectIntro.resolve(stored, introApplied = true))
        }
    }
}
