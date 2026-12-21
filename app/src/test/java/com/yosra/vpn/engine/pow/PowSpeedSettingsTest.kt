package com.yosra.vpn.engine.pow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowSpeedSettingsTest {
    @Test
    fun rankingDefaultsOnParallelDefaultsOff() {
        assertTrue(PowEngineSettings().gatewayThroughputRanking)
        assertFalse(PowEngineSettings().parallelMasqueCarriers)
        assertFalse(PowEngineSettings(gatewayThroughputRanking = false).validated().gatewayThroughputRanking)
        assertTrue(PowEngineSettings(parallelMasqueCarriers = true).validated().parallelMasqueCarriers)
    }
}
