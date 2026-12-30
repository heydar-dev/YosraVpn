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
            PowGatewaySpeedProbe.decide(result(1_200), 1_200, 1, 3, poolHasNext = true),
        )
        // Invalid measurement: never accepted unmeasured (Psiphon
        // must not start on it); next pool candidate while attempts
        // remain, clear reject at the cap.
        assertEquals(
            PowGatewaySpeedProbe.Decision.NEXT_FROM_POOL,
            PowGatewaySpeedProbe.decide(result(0, valid = false), 1_200, 1, 3, poolHasNext = true),
        )
        assertEquals(
            PowGatewaySpeedProbe.Decision.REJECT,
            PowGatewaySpeedProbe.decide(result(0, valid = false), 1_200, 3, 3, poolHasNext = true),
        )
    }

    @Test
    fun slowOrStalledTakesNextPoolCandidateNeverRescans() {
        assertEquals(
            PowGatewaySpeedProbe.Decision.NEXT_FROM_POOL,
            PowGatewaySpeedProbe.decide(result(800), 1_200, 1, 3, poolHasNext = true),
        )
        // Fast but stalled inside the window still counts as slow.
        assertEquals(
            PowGatewaySpeedProbe.Decision.NEXT_FROM_POOL,
            PowGatewaySpeedProbe.decide(result(4_000, stalled = true), 1_200, 1, 2, poolHasNext = true),
        )
        // Pool exhausted: reject clearly instead of rescanning for
        // a replacement, even with attempts left.
        assertEquals(
            PowGatewaySpeedProbe.Decision.REJECT,
            PowGatewaySpeedProbe.decide(result(800), 1_200, 1, 3, poolHasNext = false),
        )
        // Attempt cap hit (3 measured, or 2 silent): reject even
        // when the thorough pool still holds candidates.
        assertEquals(
            PowGatewaySpeedProbe.Decision.REJECT,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 3, 3, poolHasNext = true),
        )
        assertEquals(
            PowGatewaySpeedProbe.Decision.REJECT,
            PowGatewaySpeedProbe.decide(result(700), 1_200, 2, 2, poolHasNext = true),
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
    fun speedUnknown403AcceptedNotLooped() {
        val unknown = PowGatewaySpeedProbe.Result(
            kbps = 0, bytes = 0L, stalled = false, valid = false,
            httpStatus = 403, speedUnknown = true,
        )
        assertEquals(
            PowGatewaySpeedProbe.Decision.ACCEPT,
            PowGatewaySpeedProbe.decide(unknown, 600, 1, 6, poolHasNext = true),
        )
        assertFalse(PowGatewaySpeedProbe.shouldSwitchFast(result(100), unknown, 600))
    }

    @Test
    fun settingsDefaultsAreFastRankingTurboScanWithThreshold() {
        val validated = PowEngineSettings().validated()
        assertEquals(PowEngineSettings.GATEWAY_SPEED_FAST, validated.gatewaySpeedRankingMode)
        assertEquals(PowCoreConfig.SCAN_TURBO, validated.scanMode)
        assertEquals(600, validated.gatewaySpeedMinKbps)
        assertEquals(1280, validated.tunMtu)
        assertEquals(256, validated.tunTcpBufferKb)
        assertEquals(
            PowEngineSettings.GATEWAY_SPEED_FAST,
            PowEngineSettings(gatewaySpeedRankingMode = "nope").validated().gatewaySpeedRankingMode,
        )
        // Best ranking and Off stay selectable; balanced/thorough
        // scan stay selectable.
        assertEquals(
            PowEngineSettings.GATEWAY_SPEED_BEST,
            PowEngineSettings(
                gatewaySpeedRankingMode = PowEngineSettings.GATEWAY_SPEED_BEST,
            ).validated().gatewaySpeedRankingMode,
        )
        assertEquals(
            PowCoreConfig.SCAN_BALANCED,
            PowEngineSettings(scanMode = PowCoreConfig.SCAN_BALANCED).validated().scanMode,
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
