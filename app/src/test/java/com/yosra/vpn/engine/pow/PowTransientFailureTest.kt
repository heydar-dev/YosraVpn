package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowTransientFailureTest {
    @Test fun networkDownIsTransient() {
        assertTrue(PowTransientFailure.isTransient("timeout", true))
        assertTrue(PowTransientFailure.isTransient("dead", true))
    }
    @Test fun provenDeadWhenNetworkUp() {
        assertFalse(PowTransientFailure.isTransient("timeout", false))
        assertFalse(PowTransientFailure.isTransient("zero-data", false))
    }
    @Test fun backoffGrows() {
        assertEquals(5_000L, PowTransientFailure.backoffMs(0))
        assertEquals(30_000L, PowTransientFailure.backoffMs(9))
    }
}
