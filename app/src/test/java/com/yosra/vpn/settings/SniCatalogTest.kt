package com.yosra.vpn.settings

import com.yosra.vpn.engine.pow.PowEngineSettings
import com.yosra.vpn.engine.normalizeSniHostname
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SniCatalogTest {
    @Test
    fun allInitialNamesAreValidAndUnique() {
        assertEquals(80, SniCatalog.initial.size)
        assertEquals(80, SniCatalog.initial.toSet().size)
        assertEquals("www.chess.com", SniCatalog.initial.first())
        assertTrue(SniCatalog.initial.all { normalizeSniHostname(it) == it })
    }

    @Test
    fun manualPasteNormalizesNamesAndOmitsDuplicatesAndInvalidLines() {
        val pasted = " CHATGPT.COM.\r\n First.Example.\r\nfirst.example\nsecond\\.example\nhttps://third.example\n1.2.3.4\nauto"
        assertEquals(setOf("first.example", "second.example"), SniCatalog.parseManual(pasted))
    }

    @Test
    fun eowDefaultsToAutomaticSniAndPreservesSavedHostnames() {
        assertEquals(PowEngineSettings.MASQUE_SNI_AUTO, PowEngineSettings.DEFAULT.validated().masqueH2Sni)
        assertEquals("openlibrary.org", PowEngineSettings(masqueH2Sni = " OpenLibrary.ORG. ").validated().masqueH2Sni)
    }
}
