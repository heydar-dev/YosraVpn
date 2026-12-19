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
}
