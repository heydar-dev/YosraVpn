package com.yosra.vpn.auto

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Disk state for Auto: per-network ranking and DPI type, ECH keys, and the last good list. */
class AutoConfigStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val filesDir = appContext.filesDir
    private fun listFile(feedId: String) = File(filesDir, "auto/$feedId-configs.txt")

    @Synchronized
    fun ranking(networkKey: String): List<AutoRankedEntry> = AutoRanking.decode(prefs.getString("rank:${AutoConfigFeed.ID}:$networkKey", null))

    @Synchronized
    fun saveRanking(networkKey: String, entries: List<AutoRankedEntry>) {
        prefs.edit().putString("rank:${AutoConfigFeed.ID}:$networkKey", AutoRanking.encode(entries)).apply()
    }

    @Synchronized
    fun update(networkKey: String, change: (List<AutoRankedEntry>) -> List<AutoRankedEntry>) {
        saveRanking(networkKey, change(ranking(networkKey)))
    }

    fun dpi(networkKey: String, now: Long = System.currentTimeMillis()): DpiType? {
        val raw = prefs.getString("dpi:$networkKey", null) ?: return null
        val at = raw.substringAfter('|', "").toLongOrNull() ?: return null
        if (now - at !in 0..DPI_TTL_MS) return null
        return runCatching { DpiType.valueOf(raw.substringBefore('|')) }.getOrNull()?.takeIf { it != DpiType.UNKNOWN }
    }

    fun speedTestedAt(networkKey: String): Long = prefs.getLong("speed_at:${AutoConfigFeed.ID}:$networkKey", 0L)

    fun markSpeedTested(networkKey: String, now: Long) {
        prefs.edit().putLong("speed_at:${AutoConfigFeed.ID}:$networkKey", now).apply()
    }

    fun saveDpi(networkKey: String, dpi: DpiType, now: Long = System.currentTimeMillis()) {
        prefs.edit().putString("dpi:$networkKey", "${dpi.name}|$now").apply()
    }

    fun echKey(domain: String): Pair<String, Long>? {
        val raw = prefs.getString("ech:${domain.lowercase()}", null) ?: return null
        val key = raw.substringBefore('|')
        val at = raw.substringAfter('|', "").toLongOrNull() ?: return null
        return if (EchDns.isBase64List(key)) key to at else null
    }

    fun putEchKey(domain: String, key: String, now: Long) {
        prefs.edit().putString("ech:${domain.lowercase()}", "$key|$now").apply()
    }

    fun cachedList(feedId: String = AutoConfigFeed.ID): String? =
        listFile(feedId).takeIf(File::isFile)?.readText(Charsets.UTF_8)?.takeIf(String::isNotBlank)

    fun listFetchedAt(feedId: String = AutoConfigFeed.ID): Long = prefs.getLong("list_fetched_at:$feedId", 0L)

    fun listEtag(url: String, feedId: String = AutoConfigFeed.ID): String? = prefs.getString("etag:$feedId:$url", null)

    fun saveList(text: String, url: String, etag: String?, now: Long, feedId: String = AutoConfigFeed.ID) {
        val file = listFile(feedId)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
        prefs.edit().putLong("list_fetched_at:$feedId", now).putString("list_source:$feedId", url)
            .apply { if (etag != null) putString("etag:$feedId:$url", etag) else remove("etag:$feedId:$url") }
            .apply()
    }

    fun touchList(now: Long, feedId: String = AutoConfigFeed.ID) {
        prefs.edit().putLong("list_fetched_at:$feedId", now).apply()
    }

    // Verified exit-country catalog (real country per config, probed through the config).
    private fun catalogFile() = File(filesDir, "auto/country-catalog.tsv")

    @Synchronized
    fun countryCatalog(): List<AutoCountryEntry> =
        AutoCountryCatalog.decode(catalogFile().takeIf(File::isFile)?.readText(Charsets.UTF_8))

    @Synchronized
    fun saveCountryCatalog(entries: List<AutoCountryEntry>) {
        val file = catalogFile(); file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(AutoCountryCatalog.encode(entries), Charsets.UTF_8)
        if (!tmp.renameTo(file)) { file.writeText(AutoCountryCatalog.encode(entries), Charsets.UTF_8); tmp.delete() }
    }

    @Synchronized
    fun mergeCountryCatalog(new: List<AutoCountryEntry>, now: Long = System.currentTimeMillis()) {
        if (new.isEmpty()) return
        saveCountryCatalog(AutoCountryCatalog.merge(countryCatalog(), new, now))
        // Verified configs leave the country-scan queue.
        val verified = new.mapTo(HashSet()) { it.uri }
        saveCountryScanQueue(countryScanQueue().filter { it !in verified })
    }

    // Country-scan queue + previous feed snapshot, so subscription refreshes can diff:
    // new servers queue themselves for country classification, removed ones leave the catalog.
    private fun queueFile() = File(filesDir, "auto/country-scan-queue.txt")
    private fun seenFeedFile() = File(filesDir, "auto/country-seen-feed.txt")

    private fun readUriLines(file: File): List<String>? =
        file.takeIf(File::isFile)?.readLines(Charsets.UTF_8)?.map(String::trim)?.filter(String::isNotEmpty)

    private fun writeUriLines(file: File, uris: List<String>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(uris.joinToString("\n"), Charsets.UTF_8)
        if (!tmp.renameTo(file)) { file.writeText(uris.joinToString("\n"), Charsets.UTF_8); tmp.delete() }
    }

    @Synchronized
    fun countryScanQueue(): List<String> = readUriLines(queueFile()).orEmpty()

    @Synchronized
    fun saveCountryScanQueue(queue: List<String>) = writeUriLines(queueFile(), queue.distinct())

    /**
     * Reconcile catalog + queue against a freshly refreshed, complete feed set and persist
     * the feed snapshot for the next diff. Returns what changed for logging/steps.
     */
    @Synchronized
    fun reconcileCountryCatalog(
        feedUris: List<String>,
        now: Long = System.currentTimeMillis(),
    ): AutoCountryCatalog.ReconcileResult {
        val result = AutoCountryCatalog.reconcile(
            entries = countryCatalog(),
            queue = countryScanQueue(),
            seenFeedUris = readUriLines(seenFeedFile())?.toSet(),
            feedUris = feedUris,
            now = now,
        )
        saveCountryCatalog(result.entries)
        saveCountryScanQueue(result.queue)
        writeUriLines(seenFeedFile(), feedUris.distinct())
        return result
    }

    /** Every config uri in the cached subscription lists (primary + extra feeds). */
    fun cachedFeedUris(): List<String> {
        val feeds = listOf(AutoConfigFeed.ID) + AutoConfigFeed.EXTRA_FEEDS.map { it.id }
        return feeds.flatMap { feedId ->
            cachedList(feedId)?.let { PatternihaList.parse(it) }.orEmpty()
        }.map(AutoCandidate::uri).distinct()
    }

    /** Country list shipped inside the APK, shown before any feed download or scan. */
    fun bundledCountryCounts(): List<AutoCountryCatalog.CountryCount> {
        bundledCountsCache?.let { return it }
        val counts = runCatching {
            appContext.assets.open("xray-countries.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.map(AutoCountryCatalog::parseBundledCounts).getOrDefault(emptyList())
        if (counts.isNotEmpty()) bundledCountsCache = counts
        return counts
    }

    private fun countryCountsSignature(now: Long): String {
        val feeds = listOf(AutoConfigFeed.ID) + AutoConfigFeed.EXTRA_FEEDS.map { it.id }
        return buildString {
            // Verified entries expire after seven days; an hourly bucket is
            // plenty for a picker and stops the cache living forever.
            append(now / 3_600_000L)
            for (feedId in feeds) {
                val file = listFile(feedId)
                append('|').append(feedId).append(':')
                    .append(if (file.isFile) file.length() else -1L).append(':')
                    .append(if (file.isFile) file.lastModified() else -1L)
            }
            val catalog = catalogFile()
            append("|catalog:")
                .append(if (catalog.isFile) catalog.length() else -1L).append(':')
                .append(if (catalog.isFile) catalog.lastModified() else -1L)
        }
    }

    /**
     * Picker rows: bundled APK list on first run, then provisional label countries from the
     * cached feeds, with verified exit countries replacing the guess per config.
     *
     * This parses every cached feed (tens of thousands of configs), so callers
     * must keep it off the UI thread. The result is cached process-wide and
     * keyed by the feed/catalog files, so reopening the picker is instant
     * until a subscription or the verified catalog actually changes.
     */
    @Synchronized
    fun countryCounts(now: Long = System.currentTimeMillis()): List<AutoCountryCatalog.CountryCount> {
        val signature = countryCountsSignature(now)
        countsCache?.takeIf { it.first == signature }?.let { return it.second }
        val feed = cachedFeedUris()
        val catalog = countryCatalog()
        val counts = if (feed.isEmpty() && catalog.isEmpty()) {
            bundledCountryCounts()
        } else {
            AutoCountryCatalog.combinedCounts(catalog, feed, now)
        }
        countsCache = signature to counts
        return counts
    }

    /** Selected exit country for Xray Auto; blank = automatic (best config anywhere). */
    fun selectedCountry(): String {
        val value = prefs.getString("selected_country", "").orEmpty().uppercase()
        selectedCountryState.value = value
        return value
    }

    fun setSelectedCountry(countryCode: String) {
        val value = countryCode.trim().uppercase()
        prefs.edit().putString("selected_country", value).apply()
        selectedCountryState.value = value
    }

    /** Extra public config feeds on/off (default on); primary Freeport list is unaffected. */
    fun extraSourcesEnabled(): Boolean = prefs.getBoolean("extra_sources_enabled", true)

    fun setExtraSourcesEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("extra_sources_enabled", enabled).apply()
    }

    companion object {
        private const val PREFS = "yosra_auto_xray_v1"
        const val DPI_TTL_MS = 24L * 60 * 60 * 1000

        private val selectedCountryState = MutableStateFlow<String?>(null)

        /** Observable selected country so the home row updates the moment it changes. */
        val selectedCountryFlow: StateFlow<String?> = selectedCountryState

        @Volatile private var bundledCountsCache: List<AutoCountryCatalog.CountryCount>? = null
        @Volatile private var countsCache: Pair<String, List<AutoCountryCatalog.CountryCount>>? = null
    }
}