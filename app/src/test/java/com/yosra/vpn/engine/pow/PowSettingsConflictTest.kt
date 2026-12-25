package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Incompatible EoW combinations normalise truthfully (Heydar 25 Dec). */
class PowSettingsConflictTest {
    @Test
    fun `gool carrier kills handshake`() {
        val s = PowEngineSettings(
            carrierChoice = PowCoreConfig.CHOICE_GOOL,
            exitMode = PowEngineSettings.EXIT_CHAIN,
            handshakeExitMode = "de",
        ).validated()
        assertEquals(PowEngineSettings.EXIT_WARP, s.exitMode)
        assertEquals(PowEngineSettings.HANDSHAKE_OFF, s.handshakeExitMode)
        assertFalse(s.handshakeActive)
    }

    @Test
    fun `handshake only on masque h3 warp only`() {
        val auto = PowEngineSettings(
            carrierChoice = PowCoreConfig.CHOICE_AUTO,
            exitMode = PowEngineSettings.EXIT_WARP,
            handshakeExitMode = "de",
        ).validated()
        assertEquals(PowEngineSettings.HANDSHAKE_OFF, auto.handshakeExitMode)

        val psiphonExit = PowEngineSettings(
            carrierChoice = PowCoreConfig.CHOICE_MASQUE_H3,
            exitMode = PowEngineSettings.EXIT_CHAIN,
            handshakeExitMode = "de",
        ).validated()
        assertEquals(PowEngineSettings.HANDSHAKE_OFF, psiphonExit.handshakeExitMode)

        val ok = PowEngineSettings(
            carrierChoice = PowCoreConfig.CHOICE_MASQUE_H3,
            exitMode = PowEngineSettings.EXIT_WARP,
            handshakeExitMode = "de",
        ).validated()
        assertEquals("de", ok.handshakeExitMode)
        assertTrue(ok.handshakeActive)
    }

}
