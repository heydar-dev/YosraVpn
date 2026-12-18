// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0

package com.yosra.vpn.settings

import android.content.Context
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * A one-time maintainer announcement, shown once (after the VPN connects)
 * and never again once dismissed.
 *
 * By default the built-in [AnnouncementLogic.DEFAULT] text is used, so the
 * feature works with no server at all. If the maintainer configures a
 * source URL in preferences, a small JSON document is fetched from it
 * instead:
 *
 * ```json
 * {"id":"2026-12-note","title_fa":"...","title_en":"...","body_fa":"...","body_en":"..."}
 * ```
 *
 * Publishing a new `id` shows the announcement again; reusing an old `id`
 * does not. There is deliberately no link field: an announcement is plain
 * text, so a compromised or mistyped source cannot send users anywhere.
 * Any fetch or parse failure is silent — no announcement, no error UI.
 */
internal data class Announcement(
    val id: String,
    val titleFa: String,
    val titleEn: String,
    val bodyFa: String,
    val bodyEn: String,
)

internal data class AnnouncementSettings(
    val enabled: Boolean = true,
    /** Ids the user has already dismissed; those never show again. */
    val dismissedIds: Set<String> = emptySet(),
    /** Empty means "use the built-in announcement"; set by the maintainer. */
    val sourceUrl: String = "",
)

internal object AnnouncementLogic {

    /** Built-in announcement used while no source URL is configured. */
    val DEFAULT = Announcement(
        id = "welcome-v1",
        titleFa = "به یسرا وی‌پی‌ان خوش آمدید",
        titleEn = "Welcome to YosraVpn",
        bodyFa = "اتصال برقرار شد. اطلاعیه‌های مهم نگهدارندهٔ برنامه همین‌جا و فقط یک‌بار نشان داده می‌شوند؛ " +
            "اگر نخواستید، می‌توانید نمایش آن‌ها را خاموش کنید.",
        bodyEn = "You are connected. Important notes from the app maintainer appear here, " +
            "once each. You can turn these announcements off if you prefer.",
    )

    private const val MAX_ID_LENGTH = 64
    private const val MAX_TITLE_LENGTH = 120
    private const val MAX_BODY_LENGTH = 1_000

    /**
     * Parses one announcement JSON document, or returns null when it is not
     * usable. An `id` and at least one language's title and body are
     * required; a missing language falls back to the other one so a
     * single-language announcement still shows for everyone.
     */
    fun parse(json: String?): Announcement? {
        val text = json?.trim().orEmpty()
        if (text.isEmpty()) return null
        val root = try {
            JSONObject(text)
        } catch (error: Exception) {
            return null
        }
        val id = root.optString("id").trim()
        if (id.isEmpty() || id.length > MAX_ID_LENGTH) return null
        val titleFa = root.optString("title_fa").trim().take(MAX_TITLE_LENGTH)
        val titleEn = root.optString("title_en").trim().take(MAX_TITLE_LENGTH)
        val bodyFa = root.optString("body_fa").trim().take(MAX_BODY_LENGTH)
        val bodyEn = root.optString("body_en").trim().take(MAX_BODY_LENGTH)
        if (titleFa.isEmpty() && titleEn.isEmpty()) return null
        if (bodyFa.isEmpty() && bodyEn.isEmpty()) return null
        return Announcement(
            id = id,
            titleFa = titleFa.ifEmpty { titleEn },
            titleEn = titleEn.ifEmpty { titleFa },
            bodyFa = bodyFa.ifEmpty { bodyEn },
            bodyEn = bodyEn.ifEmpty { bodyFa },
        )
    }

    /**
     * The whole show/don't-show rule in one place: announcements must be
     * enabled, the VPN must be connected (so a remote source is fetched
     * through the tunnel and the note lands at a calm moment), and this
     * exact announcement must not have been dismissed before.
     */
    fun shouldShow(
        announcement: Announcement?,
        dismissedIds: Set<String>,
        enabled: Boolean,
        connected: Boolean,
    ): Boolean =
        announcement != null && enabled && connected && announcement.id !in dismissedIds

    /** Dismissed ids after dismissing [id], capped so prefs stay small. */
    fun afterDismiss(dismissedIds: Set<String>, id: String): Set<String> {
        val trimmed = id.trim()
        if (trimmed.isEmpty()) return dismissedIds
        val next = dismissedIds + trimmed
        return if (next.size <= MAX_DISMISSED_IDS) next else next.drop(next.size - MAX_DISMISSED_IDS).toSet()
    }

    private const val MAX_DISMISSED_IDS = 50
}

internal class AnnouncementStore private constructor(context: Context) {
    private val prefs =
        context.applicationContext.getSharedPreferences("announcement_settings", Context.MODE_PRIVATE)
    private val mutableSettings = MutableStateFlow(
        AnnouncementSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            dismissedIds = prefs.getStringSet(KEY_DISMISSED_IDS, emptySet()).orEmpty().toSet(),
            sourceUrl = prefs.getString(KEY_SOURCE_URL, "").orEmpty(),
        ),
    )
    val settings = mutableSettings.asStateFlow()

    fun snapshot(): AnnouncementSettings = settings.value

    @Synchronized
    fun dismiss(id: String) {
        val next = mutableSettings.value.copy(
            dismissedIds = AnnouncementLogic.afterDismiss(mutableSettings.value.dismissedIds, id),
        )
        prefs.edit().putStringSet(KEY_DISMISSED_IDS, next.dismissedIds).apply()
        mutableSettings.value = next
    }

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        mutableSettings.value = mutableSettings.value.copy(enabled = enabled)
    }

    /** Maintainer configuration; empty restores the built-in announcement. */
    @Synchronized
    fun setSourceUrl(url: String) {
        val trimmed = url.trim()
        prefs.edit().putString(KEY_SOURCE_URL, trimmed).apply()
        mutableSettings.value = mutableSettings.value.copy(sourceUrl = trimmed)
    }

    /**
     * The announcement to consider showing: the built-in one while no
     * source URL is configured, otherwise the fetched document. A failed
     * fetch returns null (silence) rather than falling back to the built-in
     * text, so configuring a source fully replaces the default.
     */
    suspend fun loadAnnouncement(): Announcement? {
        val url = snapshot().sourceUrl.trim()
        if (url.isEmpty()) return AnnouncementLogic.DEFAULT
        return fetchAnnouncement(url)
    }

    private suspend fun fetchAnnouncement(url: String): Announcement? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val parsed = URL(url)
            // HTTPS only: the app forbids cleartext traffic, and an
            // announcement source must not be spoofable on the wire.
            if (!parsed.protocol.equals("https", ignoreCase = true)) {
                AppLogRepository.warning(LogSource.APP, "Announcement source is not HTTPS; ignoring it")
                return@withContext null
            }
            val active = (parsed.openConnection() as HttpURLConnection).apply {
                connectTimeout = FETCH_TIMEOUT_MS
                readTimeout = FETCH_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "YosraVpn")
                useCaches = false
            }
            connection = active
            if (active.responseCode != HttpURLConnection.HTTP_OK) {
                AppLogRepository.info(
                    LogSource.APP,
                    "Announcement fetch returned HTTP ${active.responseCode}; staying silent",
                )
                return@withContext null
            }
            val body = active.inputStream.use { stream ->
                val buffer = ByteArray(MAX_RESPONSE_BYTES + 1)
                var total = 0
                while (total < buffer.size) {
                    val read = stream.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
                if (total > MAX_RESPONSE_BYTES) null else String(buffer, 0, total, Charsets.UTF_8)
            }
            if (body == null) null else AnnouncementLogic.parse(body)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Silent by design; the class name is enough for the live log and
            // the URL itself (which may carry a token) is never logged.
            AppLogRepository.info(
                LogSource.APP,
                "Announcement fetch failed (${error.javaClass.simpleName}); staying silent",
            )
            null
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        private const val KEY_ENABLED = "enabled"
        private const val KEY_DISMISSED_IDS = "dismissed_ids"
        private const val KEY_SOURCE_URL = "source_url"
        private const val FETCH_TIMEOUT_MS = 4_000
        private const val MAX_RESPONSE_BYTES = 64 * 1024

        @Volatile private var instance: AnnouncementStore? = null

        fun get(context: Context): AnnouncementStore =
            instance ?: synchronized(this) {
                instance ?: AnnouncementStore(context).also { instance = it }
            }
    }
}
