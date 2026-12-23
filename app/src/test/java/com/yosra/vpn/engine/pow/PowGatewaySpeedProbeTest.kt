package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun fastGatewayAcceptedAndInvalidNeverAccepted() {
        assertEquals(
            PowGatewaySpeedProbe.Decision.ACCEPT,
            PowGatewaySpeedProbe.decide(result(1_200), 1_200, 1, 3, null, false),
        )
        // Invalid measurement: gateway is rejected/rescanned, never
        // accepted unmeasured (Psiphon must not start on it).
        assertEquals(
            PowGatewaySpeedProbe.Decision.RESCAN,
            PowGatewaySpeedProbe.decide(result(0, valid = false), 1_200, 1, 3, null, false),
        )
        assertEquals(
            PowGatewaySpeedProbe.Decision.REJECT,
            PowGatewaySpeedProbe.decide(result(0, valid = false), 1_200, 3, 3, null, false),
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
    fun lastSlowAttemptPinsEarlierFastGatewayOrRejects() {
        // Earlier gateway measured at/above the minimum and its
        // address is known: pin it (re-measured after the pin).
        assertEquals(
            PowGatewaySpeedProbe.Decision.PIN_BEST,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 3, 3, 3_500, true),
        )
        // No passing gateway: fail clearly, never accept slow.
        assertEquals(
            PowGatewaySpeedProbe.Decision.REJECT,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 3, 3, 900, true),
        )
        assertEquals(
            PowGatewaySpeedProbe.Decision.REJECT,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 3, 3, 3_500, false),
        )
        // Fast mode: at most 2 attempts, then reject.
        assertEquals(
            PowGatewaySpeedProbe.Decision.RESCAN,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 1, 2, null, false),
        )
        assertEquals(
            PowGatewaySpeedProbe.Decision.REJECT,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 2, 2, 700, true),
        )
    }

    @Test
    fun fastSwitchNeedsMeasuredClearlyFasterCandidate() {
        // Current below the minimum: any passing candidate wins.
        assertTrue(
            PowGatewaySpeedProbe.shouldSwitchFast(result(400), result(700), 600),
        )
        // Current unmeasurable or stalled: any passing candidate wins.
        assertTrue(
            PowGatewaySpeedProbe.shouldSwitchFast(
                result(0, valid = false), result(700), 600,
            ),
        )
        assertTrue(
            PowGatewaySpeedProbe.shouldSwitchFast(
                result(2_000, stalled = true), result(700), 600,
            ),
        )
        // Current healthy: noise-level gains never trade the gateway;
        // at least 25% faster is required.
        assertFalse(
            PowGatewaySpeedProbe.shouldSwitchFast(result(2_000), result(2_400), 600),
        )
        assertTrue(
            PowGatewaySpeedProbe.shouldSwitchFast(result(2_000), result(2_500), 600),
        )
        // Candidate below the minimum, invalid or stalled never wins,
        // however bad the current gateway is.
        assertFalse(
            PowGatewaySpeedProbe.shouldSwitchFast(result(100), result(500), 600),
        )
        assertFalse(
            PowGatewaySpeedProbe.shouldSwitchFast(
                result(100), result(0, valid = false), 600,
            ),
        )
        assertFalse(
            PowGatewaySpeedProbe.shouldSwitchFast(
                result(100), result(3_000, stalled = true), 600,
            ),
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
