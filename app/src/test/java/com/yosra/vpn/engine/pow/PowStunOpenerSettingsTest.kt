package com.yosra.vpn.engine.pow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowStunOpenerSettingsTest {
    @Test
    fun stunOpenerDefaultsOffAndSurvivesValidation() {
        // Fresh install / migrated prefs / old backup: off until the user
        // explicitly turns it on.
        assertFalse(PowEngineSettings().masqueStunOpener)
        assertFalse(PowEngineSettings.DEFAULT.validated().masqueStunOpener)
        assertTrue(PowEngineSettings(masqueStunOpener = true).validated().masqueStunOpener)
    }
}
