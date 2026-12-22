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
        // New installs default to auto; the official core is then given
        // www.chess.com first (see OfficialAetherCoreTest).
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
    fun psiphonFallbackDefaultsOnAndSurvivesValidation() {
        // Our old MASQUE data-check / H2 keepalive tuning is gone with the
        // in-house core; the Psiphon method fallback stays.
        assertTrue(PowEngineSettings().validated().psiphonFallback)
        assertFalse(PowEngineSettings(psiphonFallback = false).validated().psiphonFallback)
    }
}
