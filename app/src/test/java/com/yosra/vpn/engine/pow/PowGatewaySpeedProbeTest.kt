package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure gateway-speed math and ranking decision (no network). */
class PowGatewaySpeedProbeTest {

    private fun result(kbps: Int, stalled: Boolean = false, valid: Boolean = true) =
        PowGatewaySpeedProbe.Result(kbps = kbps, bytes = 0L, stalled = stalled, valid = valid)

    @Test
    fun kbpsIsKilobytesPerSecond() {
        // 4.8 MB in the 4s window = 1200 KB/s = 1.2 MB/s threshold.
        assertEquals(1_200, PowGatewaySpeedProbe.kbps(4_800_000L, 4_000L))
        assertEquals(3_000, PowGatewaySpeedProbe.kbps(12_000_000L, 4_000L))
        assertEquals(0, PowGatewaySpeedProbe.kbps(0L, 4_000L))
        assertEquals(0, PowGatewaySpeedProbe.kbps(1_000L, 0L))
    }

    @Test
    fun fastGatewayAcceptedAndInvalidNeverRejects() {
        assertEquals(
            PowGatewaySpeedProbe.Decision.ACCEPT,
            PowGatewaySpeedProbe.decide(result(1_200), 1_200, 1, 3, null, false),
        )
        // Endpoint error: accept without ranking, even with attempts left.
        assertEquals(
            PowGatewaySpeedProbe.Decision.ACCEPT_INVALID,
            PowGatewaySpeedProbe.decide(result(0, valid = false), 1_200, 1, 3, null, false),
        )
    }

    @Test
    fun slowOrStalledRescansWhileAttemptsRemain() {
        assertEquals(
            PowGatewaySpeedProbe.Decision.RESCAN,
            PowGatewaySpeedProbe.decide(result(800), 1_200, 1, 3, null, false),
        )
        // Fast but stalled inside the window still counts as slow.
        assertEquals(
            PowGatewaySpeedProbe.Decision.RESCAN,
            PowGatewaySpeedProbe.decide(result(4_000, stalled = true), 1_200, 1, 2, null, false),
        )
    }

    @Test
    fun lastSlowAttemptPinsEarlierFastGatewayOrAccepts() {
        // Earlier gateway was fast (but stalled) and its address is known.
        assertEquals(
            PowGatewaySpeedProbe.Decision.PIN_BEST,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 3, 3, 3_500, true),
        )
        // No known fast gateway: a slow connection beats none.
        assertEquals(
            PowGatewaySpeedProbe.Decision.ACCEPT,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 3, 3, 900, true),
        )
        assertEquals(
            PowGatewaySpeedProbe.Decision.ACCEPT,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 3, 3, 3_500, false),
        )
        // Fast mode: one replacement only (attempts 1 of 2, then accept).
        assertEquals(
            PowGatewaySpeedProbe.Decision.RESCAN,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 1, 2, null, false),
        )
        assertEquals(
            PowGatewaySpeedProbe.Decision.ACCEPT,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 2, 2, 700, true),
        )
    }

    @Test
    fun settingsDefaultsAreBestModeWithThreshold() {
        val validated = PowEngineSettings().validated()
        assertEquals(PowEngineSettings.GATEWAY_SPEED_BEST, validated.gatewaySpeedRankingMode)
        assertEquals(600, validated.gatewaySpeedMinKbps)
        assertEquals(1280, validated.tunMtu)
        assertEquals(256, validated.tunTcpBufferKb)
        assertEquals(true, validated.carrierRealVerify)
        assertEquals(
            PowEngineSettings.GATEWAY_SPEED_BEST,
            PowEngineSettings(gatewaySpeedRankingMode = "nope").validated().gatewaySpeedRankingMode,
        )
        assertEquals(
            300,
            PowEngineSettings(gatewaySpeedMinKbps = 1).validated().gatewaySpeedMinKbps,
        )
        assertEquals(
            10_000,
            PowEngineSettings(gatewaySpeedMinKbps = 99_999).validated().gatewaySpeedMinKbps,
        )
    }
}
