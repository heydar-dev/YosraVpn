package com.yosra.vpn.auto

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoCountryCatalogTest {
    private val now = 1_000_000_000L
    private fun e(uri: String, cc: String, delay: Long, at: Long = now) =
        AutoCountryEntry(uri, cc, "1.2.3.4", delay, at)

    @Test
    fun countsGroupByVerifiedCountry() {
        val entries = listOf(e("a", "DE", 100), e("b", "DE", 200), e("c", "NL", 50))
        assertEquals(listOf("DE" to 2, "NL" to 1), AutoCountryCatalog.counts(entries, now))
    }

    @Test
    fun forCountryFiltersAndSortsByDelay() {
        val entries = listOf(e("a", "DE", 300), e("b", "NL", 10), e("c", "de", 100))
        assertEquals(listOf("c", "a"), AutoCountryCatalog.forCountry(entries, "DE", now).map { it.uri })
    }

    @Test
    fun staleEntriesDropAndNewReplacesOld() {
        val old = listOf(e("a", "DE", 100, now - AutoCountryCatalog.TTL_MS - 1), e("b", "NL", 100))
        val merged = AutoCountryCatalog.merge(old, listOf(e("b", "FR", 80)), now)
        assertEquals(listOf("b"), merged.map { it.uri })
        assertEquals("FR", merged.single().countryCode)
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val entries = listOf(e("vless://x@y:443?a=b#c", "DE", 123))
        assertEquals(entries, AutoCountryCatalog.decode(AutoCountryCatalog.encode(entries)))
    }

    @Test
    fun refreshQueuesNewServersAndPrunesRemoved() {
        // Previous feed a,b,c; b verified DE, c verified NL. Refresh drops c, adds d.
        val entries = listOf(e("b", "DE", 100), e("c", "NL", 100))
        val result = AutoCountryCatalog.reconcile(
            entries = entries,
            queue = listOf("a"),
            seenFeedUris = setOf("a", "b", "c"),
            feedUris = listOf("a", "b", "d"),
            now = now,
        )
        assertEquals(listOf("b"), result.entries.map { it.uri })
        assertEquals(1, result.removedCount)
        assertEquals(listOf("d"), result.newUris)
        // a was already queued and stays; d joins automatically; verified b never queues.
        assertEquals(listOf("a", "d"), result.queue)
    }

    @Test
    fun refreshWithoutChangesQueuesNothingNew() {
        val result = AutoCountryCatalog.reconcile(
            entries = listOf(e("a", "DE", 100)),
            queue = emptyList(),
            seenFeedUris = setOf("a", "b"),
            feedUris = listOf("a", "b"),
            now = now,
        )
        assertEquals(emptyList<String>(), result.newUris)
        assertEquals(emptyList<String>(), result.queue)
        assertEquals(0, result.removedCount)
    }

    @Test
    fun provisionalCountryFromLabel() {
        assertEquals("DE", AutoCountryCatalog.provisionalCountry("vless://u@1.2.3.4:443#🇩🇪 Frankfurt"))
        assertEquals("NL", AutoCountryCatalog.provisionalCountry("vless://u@1.2.3.4:443#Netherlands-01"))
        assertEquals("FR", AutoCountryCatalog.provisionalCountry("trojan://u@1.2.3.4:443#[FR] Paris"))
        assertEquals("SE", AutoCountryCatalog.provisionalCountry("vless://u@server.example.se:443#node"))
        assertEquals(null, AutoCountryCatalog.provisionalCountry("vless://u@1.2.3.4:443#fast node"))
    }

    @Test
    fun combinedCountsVerifiedReplacesProvisional() {
        val feed = listOf(
            "vless://u@1.1.1.1:443#🇩🇪 a",
            "vless://u@2.2.2.2:443#🇩🇪 b",
            "vless://u@3.3.3.3:443#🇳🇱 c",
        )
        // First config labelled DE but verified NL: verified wins, no double count.
        val rows = AutoCountryCatalog.combinedCounts(listOf(e(feed[0], "NL", 100)), feed, now)
        assertEquals(
            listOf(
                AutoCountryCatalog.CountryCount("NL", verified = 1, provisional = 1),
                AutoCountryCatalog.CountryCount("DE", verified = 0, provisional = 1),
            ),
            rows,
        )
        assertEquals(setOf(feed[1]), AutoCountryCatalog.urisForCountry(
            listOf(e(feed[0], "NL", 100)), feed, "DE", now))
        // Label-only DE config is not country-verified until probed through itself.
        assertEquals(emptySet<String>(), AutoCountryCatalog.verifiedUrisForCountry(
            listOf(e(feed[0], "NL", 100)), "DE", now))
        assertEquals(setOf(feed[0]), AutoCountryCatalog.verifiedUrisForCountry(
            listOf(e(feed[0], "NL", 100)), "NL", now))
    }

    @Test
    fun firstSyncQueuesUnverifiedBacklog() {
        val result = AutoCountryCatalog.reconcile(
            entries = listOf(e("a", "DE", 100)),
            queue = emptyList(),
            seenFeedUris = null,
            feedUris = listOf("a", "b", "c"),
            now = now,
        )
        assertEquals(true, result.firstSync)
        assertEquals(listOf("b", "c"), result.newUris)
        assertEquals(listOf("b", "c"), result.queue)
    }

    @Test
    fun bundledCountsParseFromAsset() {
        val rows = AutoCountryCatalog.parseBundledCounts("# comment\nDE\t1609\nUS\t2669\nbad\nFR\t0\n")
        assertEquals(listOf("US", "DE"), rows.map { it.code })
        assertEquals(2669, rows[0].provisional)
        assertEquals(0, rows[0].verified)
    }
}
