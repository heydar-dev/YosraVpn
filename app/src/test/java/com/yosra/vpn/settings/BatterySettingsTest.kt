// YosraVpn.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class BatterySettingsTest {
    @Test
    fun presetsIncreaseSavingsFromTheExistingDefaults() {
        assertEquals(BatterySettings(), BatteryPreset.BALANCED.settings)
        assertEquals(
            listOf(0, 67, 100),
            BatteryPreset.entries.map { it.settings.score(it == BatteryPreset.MAX_SAVER) },
        )
    }

    @Test
    fun eachSwitchChangesTheDisplayedScore() {
        val defaults = BatterySettings()
        listOf(
            defaults.copy(slowBackgroundStats = true),
            defaults.copy(slowNotification = true),
            defaults.copy(staticHomeEffects = true),
        ).forEach { assertEquals(33, it.score(null)) }
    }

    @Test
    fun scoreOnlyIncludesOptionsForTheActiveEngine() {
        val settings = BatterySettings(slowNotification = true)
        assertEquals(33, settings.score(null))
        assertEquals(25, settings.score(false))
        assertEquals(50, settings.score(true))
    }
}
