package com.yosra.vpn.auto

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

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

    /** One country row for the picker: verified (real exit) vs provisional (from the config name). */
    data class CountryCount(val code: String, val verified: Int, val provisional: Int) {
        val total: Int get() = verified + provisional
    }

    private val isoCodes: Set<String> by lazy { Locale.getISOCountries().toSet() }
    private val nameToCode: Map<String, String> by lazy {
        buildMap {
            for (cc in Locale.getISOCountries()) {
                put(Locale("", cc).getDisplayCountry(Locale.ENGLISH).lowercase(Locale.ROOT), cc)
                put(Locale("", cc).getDisplayCountry(Locale("fa")).lowercase(Locale.ROOT), cc)
            }
            put("usa", "US"); put("uk", "GB"); put("holland", "NL")
            put("south korea", "KR"); put("north korea", "KP"); put("russia", "RU")
            put("iran", "IR"); put("turkey", "TR"); put("uae", "AE")
        }
    }

    private val namesByLength: List<Pair<String, String>> by lazy {
        nameToCode.entries.sortedByDescending { it.key.length }.map { it.key to it.value }
    }

    /**
     * Provisional country guessed before any scan, from the config's own label: flag emoji,
     * country name (English/Persian), an explicit delimited ISO code, or a ccTLD host/SNI.
     * Null when the label says nothing; a verified exit country always replaces this guess.
     */
    fun provisionalCountry(uri: String): String? {
        val label = runCatching {
            URLDecoder.decode(uri.substringAfter('#', ""), StandardCharsets.UTF_8.name())
        }.getOrDefault(uri.substringAfter('#', ""))
        // Flag emoji: two regional-indicator surrogate pairs (U+1F1E6..U+1F1FF).
        fun regionalAt(i: Int): Int? =
            if (i + 1 < label.length && label[i].code == 0xD83C && label[i + 1].code in 0xDDE6..0xDDFF)
                label[i + 1].code - 0xDDE6 else null
        for (i in 0 until label.length - 3) {
            val a = regionalAt(i); val b = regionalAt(i + 2)
            if (a != null && b != null) {
                val cc = "" + ('A' + a) + ('A' + b)
                if (cc in isoCodes) return cc
            }
        }
        val lower = label.lowercase(Locale.ROOT)
        // Longest country name first so "United States" wins over a shorter overlap.
        namesByLength.firstOrNull { (name, _) ->
            name.length >= 3 && lower.contains(name)
        }?.let { return it.second }
        // Explicit delimited code, e.g. [DE], -NL-, |FR|, DE-1. Uppercase only, to avoid
        // matching ordinary two-letter words in labels.
        Regex("""(?<![A-Za-z])([A-Z]{2})(?![A-Za-z])""").findAll(label).forEach { m ->
            val cc = m.groupValues[1]
            if (cc in isoCodes && cc !in setOf("IP", "ID", "TV", "WS", "SS")) return cc
        }
        // ccTLD of the server host or SNI (never a bare IP: no offline geo database).
        val query = PatternihaList.queryOf(uri)
        for (host in listOf(PatternihaList.addressOf(uri).orEmpty(), query["sni"].orEmpty(), query["host"].orEmpty())) {
            val tld = host.trim().lowercase(Locale.ROOT).substringAfterLast('.', "")
            if (tld.length == 2 && tld.uppercase(Locale.ROOT) in isoCodes) return tld.uppercase(Locale.ROOT)
        }
        return null
    }

    /** Provisional country per uri for a whole feed, only where the label says something. */
    fun provisional(feedUris: List<String>): Map<String, String> =
        feedUris.distinct().mapNotNull { uri -> provisionalCountry(uri)?.let { uri to it } }.toMap()

    /**
     * Picker rows from the first moment: provisional countries from the cached feed labels,
     * with verified exit countries replacing the guess per config as scans land.
     */
    fun combinedCounts(
        entries: List<AutoCountryEntry>,
        feedUris: List<String>,
        now: Long,
    ): List<CountryCount> {
        val verifiedByUri = fresh(entries, now).associate { it.uri to it.countryCode.uppercase(Locale.ROOT) }
        val verified = HashMap<String, Int>(); val provisional = HashMap<String, Int>()
        val feed = feedUris.toHashSet()
        for (uri in feed) {
            val v = verifiedByUri[uri]
            if (v != null) verified[v] = (verified[v] ?: 0) + 1
            else provisionalCountry(uri)?.let { provisional[it] = (provisional[it] ?: 0) + 1 }
        }
        // Verified configs no longer in the cached feed still count.
        for ((uri, cc) in verifiedByUri) if (uri !in feed) verified[cc] = (verified[cc] ?: 0) + 1
        return (verified.keys + provisional.keys).map { cc ->
            CountryCount(cc, verified[cc] ?: 0, provisional[cc] ?: 0)
        }.sortedWith(compareByDescending<CountryCount> { it.total }.thenBy { it.code })
    }

    /** Uris whose real exit country was verified through the config itself. */
    fun verifiedUrisForCountry(
        entries: List<AutoCountryEntry>,
        countryCode: String,
        now: Long,
    ): Set<String> = forCountry(entries, countryCode, now).mapTo(HashSet()) { it.uri }

    /** Uris whose effective country (verified first, else provisional) matches [countryCode]. */
    fun urisForCountry(
        entries: List<AutoCountryEntry>,
        feedUris: List<String>,
        countryCode: String,
        now: Long,
    ): Set<String> {
        val verifiedByUri = fresh(entries, now).associate { it.uri to it.countryCode.uppercase(Locale.ROOT) }
        val want = countryCode.uppercase(Locale.ROOT)
        return feedUris.distinct().filter { uri ->
            (verifiedByUri[uri] ?: provisionalCountry(uri)) == want
        }.toSet() + verifiedByUri.filterValues { it == want }.keys
    }

    /** Bundled-in-APK country list (assets/xray-countries.txt): CC<TAB>count per line. */
    fun parseBundledCounts(text: String): List<CountryCount> =
        text.lineSequence().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line ->
                val p = line.split('\t', ' ', limit = 2)
                val cc = p[0].trim().uppercase(Locale.ROOT)
                val n = p.getOrNull(1)?.trim()?.toIntOrNull() ?: return@mapNotNull null
                if (cc.length == 2 && n > 0) CountryCount(cc, verified = 0, provisional = n) else null
            }.sortedWith(compareByDescending<CountryCount> { it.total }.thenBy { it.code }).toList()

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
