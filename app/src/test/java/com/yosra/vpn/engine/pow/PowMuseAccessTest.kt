package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowMuseAccessTest {
    @Test
    fun `clear waitlist marker is blocked`() {
        assertEquals(
            PowMuseAccess.Verdict.BLOCKED,
            PowMuseAccess.classify(
                200,
                "You're on the waitlist. Muse isn't available in your country or region yet",
                "US",
            ),
        )
        assertEquals(
            PowMuseAccess.Verdict.BLOCKED,
            PowMuseAccess.classify(200, "هنوز دسترسی ندارید", "US"),
        )
    }

    @Test
    fun `unsupported measured exit country is blocked`() {
        assertEquals(
            PowMuseAccess.Verdict.BLOCKED,
            PowMuseAccess.classify(200, "<html>muse</html>", "IR"),
        )
        assertEquals(
            PowMuseAccess.Verdict.BLOCKED,
            PowMuseAccess.classify(200, "<html>muse</html>", "TR"),
        )
    }

    @Test
    fun `homepage 200 alone is never acceptance`() {
        // Run-121 device evidence: muse.ai 200, lock screen inside.
        assertEquals(
            PowMuseAccess.Verdict.NETWORK_ERROR,
            PowMuseAccess.classify(200, "<html>muse</html>", "US"),
        )
        assertEquals(
            PowMuseAccess.Verdict.NETWORK_ERROR,
            PowMuseAccess.classify(200, "<html>muse</html>", ""),
        )
    }

    @Test
    fun `clean reputation in launch country is accepted`() {
        assertEquals(
            PowMuseAccess.Verdict.ACCEPTED,
            PowMuseAccess.classify(200, "<html>muse</html>", "US", false, false),
        )
        assertEquals(
            PowMuseAccess.Verdict.ACCEPTED,
            PowMuseAccess.classifyReputation("DE", false, false),
        )
    }

    @Test
    fun `flagged proxy or hosting reputation rotates`() {
        assertEquals(
            PowMuseAccess.Verdict.BLOCKED,
            PowMuseAccess.classify(200, "<html>muse</html>", "US", true, false),
        )
        assertEquals(
            PowMuseAccess.Verdict.BLOCKED,
            PowMuseAccess.classify(200, "<html>muse</html>", "US", false, true),
        )
        assertEquals(
            PowMuseAccess.Verdict.BLOCKED,
            PowMuseAccess.classifyReputation("GB", true, true),
        )
    }

    @Test
    fun `xray rotation bound is finite`() {
        assertEquals(10, PowMuseAccess.MAX_XRAY_ATTEMPTS)
        assertFalse(
            PowMuseAccess.shouldRotate(
                PowMuseAccess.Verdict.BLOCKED,
                PowMuseAccess.MAX_XRAY_ATTEMPTS,
                PowMuseAccess.MAX_XRAY_ATTEMPTS,
            ),
        )
    }

    @Test
    fun `plain errors are network errors, not blocks`() {
        assertEquals(
            PowMuseAccess.Verdict.NETWORK_ERROR,
            PowMuseAccess.classify(403, "Forbidden", "US"),
        )
        assertEquals(
            PowMuseAccess.Verdict.NETWORK_ERROR,
            PowMuseAccess.classify(503, "Service Unavailable", "US"),
        )
        assertEquals(
            PowMuseAccess.Verdict.NETWORK_ERROR,
            PowMuseAccess.classify(0, "", ""),
        )
    }

    @Test
    fun `rotation is bounded and only on clear block`() {
        assertTrue(PowMuseAccess.shouldRotate(PowMuseAccess.Verdict.BLOCKED, 1))
        assertTrue(
            PowMuseAccess.shouldRotate(
                PowMuseAccess.Verdict.BLOCKED, PowMuseAccess.MAX_ATTEMPTS - 1,
            ),
        )
        assertFalse(
            PowMuseAccess.shouldRotate(
                PowMuseAccess.Verdict.BLOCKED, PowMuseAccess.MAX_ATTEMPTS,
            ),
        )
        assertFalse(PowMuseAccess.shouldRotate(PowMuseAccess.Verdict.ACCEPTED, 1))
        assertFalse(PowMuseAccess.shouldRotate(PowMuseAccess.Verdict.NETWORK_ERROR, 1))
    }

    @Test
    fun `strict country never changes during rotation`() {
        for (attempt in 1..PowMuseAccess.MAX_ATTEMPTS) {
            assertEquals("us", PowMuseAccess.rotationCountry("US", attempt))
            assertEquals("de", PowMuseAccess.rotationCountry("de", attempt))
            assertEquals("", PowMuseAccess.rotationCountry("", attempt))
        }
    }

    @Test
    fun `supported country set matches launch reporting`() {
        assertTrue(PowMuseAccess.isSupportedCountry("US"))
        assertTrue(PowMuseAccess.isSupportedCountry("gb"))
        assertTrue(PowMuseAccess.isSupportedCountry("DE"))
        assertFalse(PowMuseAccess.isSupportedCountry("IR"))
        assertFalse(PowMuseAccess.isSupportedCountry("RU"))
        assertFalse(PowMuseAccess.isSupportedCountry(""))
    }
}
