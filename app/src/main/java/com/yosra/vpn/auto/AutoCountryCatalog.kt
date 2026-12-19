package com.yosra.vpn.auto

/** One free config whose real exit country was verified by connecting through it. */
data class AutoCountryEntry(
    val uri: String,
    val countryCode: String,
    val exitIp: String,
    val delayMs: Long,
    val testedAt: Long,
)

/** Pure persistent catalog logic: verified exit country per config uri (unit-tested). */
object AutoCountryCatalog {
    const val TTL_MS = 7L * 24 * 60 * 60 * 1000
    const val MAX_ENTRIES = 4000

    fun fresh(entries: List<AutoCountryEntry>, now: Long): List<AutoCountryEntry> =
        entries.filter { now - it.testedAt in 0..TTL_MS && it.countryCode.length == 2 }

    /** Country code -> verified config count, most first. */
    fun counts(entries: List<AutoCountryEntry>, now: Long): List<Pair<String, Int>> =
        fresh(entries, now).groupingBy { it.countryCode.uppercase() }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }

    fun forCountry(entries: List<AutoCountryEntry>, countryCode: String, now: Long): List<AutoCountryEntry> =
        fresh(entries, now).filter { it.countryCode.equals(countryCode, ignoreCase = true) }
            .sortedBy(AutoCountryEntry::delayMs)

    /** New results replace older ones for the same uri; stale entries drop out. */
    fun merge(old: List<AutoCountryEntry>, new: List<AutoCountryEntry>, now: Long): List<AutoCountryEntry> {
        val byUri = LinkedHashMap<String, AutoCountryEntry>()
        fresh(old, now).forEach { byUri[it.uri] = it }
        new.forEach { if (it.countryCode.length == 2) byUri[it.uri] = it.copy(countryCode = it.countryCode.uppercase()) }
        return byUri.values.sortedByDescending(AutoCountryEntry::testedAt).take(MAX_ENTRIES)
    }

    /** Result of reconciling the catalog + scan queue against a refreshed subscription list. */
    data class ReconcileResult(
        val entries: List<AutoCountryEntry>,
        /** Unverified uris waiting for the country scan, new arrivals first-class. */
        val queue: List<String>,
        /** Uris that appeared in the feed since the previous refresh and are not verified yet. */
        val newUris: List<String>,
        /** Verified entries dropped because their config left the subscription. */
        val removedCount: Int,
        /** True on the very first sync, when there is no previous feed snapshot to diff against. */
        val firstSync: Boolean,
    )

    /**
     * After a subscription refresh: configs that left the feed leave the catalog (so country
     * counts stay true), and configs that newly appeared and are not verified yet enter the
     * country-scan queue automatically. [seenFeedUris] is the previous refresh's uri set, or
     * null on first sync (then every unverified config is queued as the initial backlog).
     * Only call with a complete feed set; a partially loaded refresh must not prune.
     */
    fun reconcile(
        entries: List<AutoCountryEntry>,
        queue: List<String>,
        seenFeedUris: Set<String>?,
        feedUris: List<String>,
        now: Long,
    ): ReconcileResult {
        val feed = feedUris.distinct()
        val feedSet = feed.toSet()
        val kept = fresh(entries, now).filter { it.uri in feedSet }
        val removed = fresh(entries, now).count { it.uri !in feedSet }
        val verified = kept.mapTo(HashSet()) { it.uri }
        val newUris = feed.filter { it !in verified && (seenFeedUris == null || it !in seenFeedUris) }
        val newQueue = (queue.filter { it in feedSet && it !in verified } + newUris).distinct()
        return ReconcileResult(kept, newQueue, newUris, removed, seenFeedUris == null)
    }

    fun encode(entries: List<AutoCountryEntry>): String =
        entries.joinToString("\n") { "${it.countryCode}\t${it.testedAt}\t${it.delayMs}\t${it.exitIp}\t${it.uri}" }

    fun decode(text: String?): List<AutoCountryEntry> = text.orEmpty().lineSequence().mapNotNull { line ->
        val p = line.split('\t', limit = 5)
        if (p.size < 5 || p[0].length != 2 || p[4].isBlank()) return@mapNotNull null
        AutoCountryEntry(
            uri = p[4],
            countryCode = p[0].uppercase(),
            exitIp = p[3],
            delayMs = p[2].toLongOrNull() ?: return@mapNotNull null,
            testedAt = p[1].toLongOrNull() ?: return@mapNotNull null,
        )
    }.toList()
}
