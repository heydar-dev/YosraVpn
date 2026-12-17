package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowMasqueSniSettingsTest {
    @Test
    fun normalizesPlainHostnames() {
        assertEquals("chatgpt.com", PowEngineSettings.normalizeMasqueH2Sni(" ChatGPT.COM. "))
        // New installs default to auto (chatgpt.com first, then the other
        // Cloudflare-fronted names in the core).
        assertEquals("auto", PowEngineSettings().validated().masqueH2Sni)
        assertEquals("auto", PowEngineSettings(masqueH2Sni = "auto").validated().masqueH2Sni)
        assertEquals("auto", PowEngineSettings.normalizeMasqueH2Sni(" AUTO. "))
        // A hand-picked single name stays single.
        assertEquals(
            "chatgpt.com",
            PowEngineSettings(masqueH2Sni = "chatgpt.com").validated().masqueH2Sni,
        )
    }

    @Test
    fun rejectsPatternsAndIpAddresses() {
        val invalid = listOf("https://chatgpt.com", "*.cloudflare.com", "www\\.cloudflare.com", "192.0.2.1", "")
        for (name in invalid) {
            assertNull(name, PowEngineSettings.normalizeMasqueH2Sni(name))
            assertEquals("auto", PowEngineSettings(masqueH2Sni = name).validated().masqueH2Sni)
        }
    }

    @Test
    fun normalizesCommaSeparatedListWithDedupeAndCap() {
        assertEquals(
            "chatgpt.com,cdnjs.cloudflare.com",
            PowEngineSettings.normalizeMasqueH2Sni(" ChatGPT.com, cdnjs.cloudflare.com. ,chatgpt.com "),
        )
        assertEquals(
            "a.example.com,b.example.com",
            PowEngineSettings(masqueH2Sni = "a.example.com, b.example.com").validated().masqueH2Sni,
        )
        val many = (1..10).joinToString(",") { "h$it.example.com" }
        val capped = PowEngineSettings.normalizeMasqueH2Sni(many)!!.split(",")
        assertEquals(PowEngineSettings.MASQUE_SNI_MAX, capped.size)
        assertEquals("h1.example.com", capped.first())
        assertEquals("h8.example.com", capped.last())
    }

    @Test
    fun listWithAnyInvalidEntryIsRejectedWhole() {
        for (name in listOf("auto,chatgpt.com", "chatgpt.com,*.example.com", "chatgpt.com,192.0.2.1")) {
            assertNull(name, PowEngineSettings.normalizeMasqueH2Sni(name))
            assertEquals("auto", PowEngineSettings(masqueH2Sni = name).validated().masqueH2Sni)
        }
    }

    @Test
    fun newTuningSettingsDefaultToCoreValuesAndSnapToChoices() {
        val defaults = PowEngineSettings().validated()
        assertTrue(defaults.masqueDataCheck)
        assertTrue(defaults.psiphonFallback)
        assertEquals(10, defaults.masqueValidateSecs)
        assertEquals(15, defaults.h2KeepaliveSecs)
        assertEquals(20, defaults.h2KeepaliveTimeoutSecs)

        // Out-of-range stored values snap to the nearest picker choice.
        val snapped = PowEngineSettings(
            masqueValidateSecs = 1,
            h2KeepaliveSecs = 999,
            h2KeepaliveTimeoutSecs = 0,
        ).validated()
        assertEquals(5, snapped.masqueValidateSecs)
        assertEquals(30, snapped.h2KeepaliveSecs)
        assertEquals(5, snapped.h2KeepaliveTimeoutSecs)

        val kept = PowEngineSettings(
            masqueDataCheck = false,
            masqueValidateSecs = 20,
            h2KeepaliveSecs = 5,
            h2KeepaliveTimeoutSecs = 10,
            psiphonFallback = false,
        ).validated()
        assertFalse(kept.masqueDataCheck)
        assertEquals(20, kept.masqueValidateSecs)
        assertEquals(5, kept.h2KeepaliveSecs)
        assertEquals(10, kept.h2KeepaliveTimeoutSecs)
        assertFalse(kept.psiphonFallback)
    }
}
