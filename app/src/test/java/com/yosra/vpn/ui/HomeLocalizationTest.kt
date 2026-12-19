package com.yosra.vpn.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLocalizationTest {
    @Test
    fun persianPrefixForcesRtlAndKeepsEnglishIslands() {
        val mixed = localizePersian("پرش TLS در WARP")
        assertTrue(mixed.startsWith("\u200F"))
        assertTrue(mixed.contains("\u2068TLS\u2069"))
        assertTrue(mixed.contains("\u2068WARP\u2069"))
        val tlsAt = mixed.indexOf("\u2068TLS\u2069")
        val warpAt = mixed.indexOf("\u2068WARP\u2069")
        val porshAt = mixed.indexOf("پرش")
        assertTrue(porshAt in 1 until tlsAt)
        assertTrue(tlsAt < mixed.indexOf("در"))
        assertTrue(mixed.indexOf("در") < warpAt)
    }

    @Test
    fun adjacentEnglishStaysOneIsland() {
        val mixed = localizePersian("پرش WARP TLS")
        assertTrue(mixed.contains("\u2068WARP TLS\u2069"))
        assertFalse(mixed.contains("\u2068WARP\u2069"))
    }

    @Test
    fun sentencePeriodIsNotSwallowedByEnglish() {
        val mixed = localizePersian("از اتصال بعدی Yosra EoW اعمال می‌شود.")
        assertTrue(mixed.contains("\u2068Yosra EoW\u2069"))
        assertTrue(mixed.endsWith("."))
        assertFalse(mixed.contains("\u2068Yosra EoW.\u2069"))
    }

    @Test
    fun isolateDoesNotInventQuotes() {
        val mixed = localizePersian("تکه کردن پرش MASQUE")
        assertFalse(mixed.contains("`"))
        assertFalse(mixed.contains("\""))
        assertEquals(mixed.indexOf("تکه"), 1)
    }

    @Test
    fun pairedBracketsStayOutsideAutomaticallyIsolatedTerms() {
        assertEquals("\u200Fموتور تونل (\u2068TUN\u2069)", localizePersian("موتور تونل (TUN)"))
        assertEquals("\u200Fمسیر [\u2068HTTP/2\u2069]", localizePersian("مسیر [HTTP/2]"))
        assertEquals("\u200Fحالت (\u2068TCP\u2069 (\u2068TLS\u2069))", localizePersian("حالت (TCP (TLS))"))
    }

    @Test
    fun ipPortAndVersionStayOneIsland() {
        // Splitting at '.' or ':' let RTL reorder the pieces of an address.
        assertTrue(localizePersian("آدرس 162.159.198.1:1701 جواب نداد")
            .contains("\u2068162.159.198.1:1701\u2069"))
        assertTrue(localizePersian("نسخه 2.1.5 آماده است").contains("\u20682.1.5\u2069"))
        assertTrue(localizePersian("سرعت 12.4 MB/s بود").contains("\u206812.4 MB/s\u2069"))
        assertTrue(localizePersian("دامنه example.com باز نشد").contains("\u2068example.com\u2069"))
        assertTrue(localizePersian("از GitHub / jsDelivr گرفته شد")
            .contains("\u2068GitHub / jsDelivr\u2069"))
        assertTrue(localizePersian("کد +98 است").contains("\u2068+98\u2069"))
    }

    @Test
    fun homeLtrLocalizesPersianSentenceInsteadOfForcingLtr() {
        val mixed = homeLtr("خروجی RiseupVPN تأیید شد")
        assertFalse(mixed.startsWith("\u2068"))
        assertTrue(mixed.contains("\u2068RiseupVPN\u2069"))
        assertEquals("\u2068127.0.0.1:1820\u2069", homeLtr("127.0.0.1:1820"))
    }

    @Test
    fun preservesPersianSuffixAndExplicitTechnicalGroup() {
        assertEquals("\u200F\u2068HEV\u2069 (پایدار)", localizePersian("HEV (پایدار)"))
        assertEquals("\u200Fحالت \u2068TUN (VPN)\u2069", localizePersian("حالت ${homeLtr("TUN (VPN)")}"))
    }
}
