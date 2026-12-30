package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowWeakLinkTest {
    @Test fun cellularAutoIsWeak() {
        val p = PowWeakLink.decide("auto", true, false, 100_000, 50_000, 4)
        assertTrue(p.weak); assertEquals(2, p.standbyTarget); assertEquals(3, p.healthStrikes)
    }
    @Test fun wifiAutoUnchanged() {
        val p = PowWeakLink.decide("auto", false, true, 100_000, 50_000, 4)
        assertFalse(p.weak); assertEquals(5, p.standbyTarget); assertEquals(15_000L, p.standbyStaggerMs)
        assertEquals(2_000_000L, p.speedSampleBytes)
    }
    @Test fun manualOverrides() {
        assertTrue(PowWeakLink.decide("on", false, true, 100_000, 50_000, 4).weak)
        assertFalse(PowWeakLink.decide("off", true, false, 100, 100, 0).weak)
    }
    @Test fun weakWifiByBandwidth() {
        assertTrue(PowWeakLink.decide("auto", false, true, 1_000, 50_000, 4).weak)
    }
}
