package com.yosra.vpn.update

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.yosra.vpn.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.max

internal data class AppRelease(
    val version: String,
    val tagName: String,
    val title: String,
    val notes: String,
    val apkName: String,
    val apkUrl: String,
    val releaseUrl: String,
    /** Build run parsed from the asset name (runNNN) or release notes; null when unknown. */
    val run: Int? = null,
    val sizeBytes: Long = 0L,
    /** Lowercase hex SHA-256 from the GitHub asset digest, when the API provides it. */
    val sha256: String? = null,
)

internal sealed interface UpdateCheckResult {
    data object Current : UpdateCheckResult
    data class Available(val release: AppRelease) : UpdateCheckResult
}

internal sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data class Available(val release: AppRelease) : UpdateUiState
    data class Downloading(val release: AppRelease, val progress: Int?) : UpdateUiState
    data class Ready(val release: AppRelease, val apkUri: Uri, val message: String) : UpdateUiState
    data class Error(val message: String, val release: AppRelease? = null) : UpdateUiState
}

/** FileProvider for the downloaded update APK (cache/updates/). */
class UpdateApkProvider : FileProvider()

internal class AppUpdateManager(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    /**
     * Checks the fixed GitHub release (tag stays v2.1.5 while the app version
     * is unchanged), so a newer build is detected by the run number in the
     * architecture asset name (…-runNNN-signed.apk) compared with the run
     * embedded in this build ([BuildConfig.BUILD_RUN]). A genuinely newer
     * version number also counts. When neither can be read, the installed
     * build is reported as current instead of offering a blind reinstall.
     */
    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val json = httpGetText(RELEASE_API_URL)
        val release = parseRelease(json, resolveInstalledApkVariant())
        if (isUpdateAvailable(release.version, release.run, BuildConfig.VERSION_NAME, BuildConfig.BUILD_RUN)) {
            UpdateCheckResult.Available(release)
        } else {
            UpdateCheckResult.Current
        }
    }

    /**
     * Downloads the APK into the app cache with progress, verifies the
     * SHA-256 against the GitHub asset digest when present (a mismatch
     * deletes the file and fails), and returns a FileProvider URI for the
     * system installer. No storage permission is needed for the app cache.
     */
    suspend fun downloadUpdate(
        release: AppRelease,
        onProgress: (Int?) -> Unit,
    ): Uri = withContext(Dispatchers.IO) {
        require(Uri.parse(release.apkUrl).scheme.equals("https", ignoreCase = true)) {
            "The release APK does not use HTTPS"
        }
        val dir = File(appContext.cacheDir, UPDATE_DIRECTORY)
        if (!dir.mkdirs() && !dir.isDirectory) error("Update cache unavailable")
        dir.listFiles()?.forEach { it.delete() }
        val safeName = release.apkName.replace(Regex("[^0-9A-Za-z._-]"), "_")
            .ifBlank { "YosraVpn-update.apk" }
        val target = File(dir, safeName)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val connection = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = NETWORK_TIMEOUT_MS
                readTimeout = DOWNLOAD_READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                instanceFollowRedirects = true
            }
            try {
                if (connection.responseCode !in 200..299) {
                    error("GitHub Releases returned HTTP ${connection.responseCode}")
                }
                val total = connection.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
                var received = 0L
                var lastProgress: Int? = -1
                withContext(Dispatchers.Main.immediate) { onProgress(0) }
                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            received += read
                            val progress = if (total > 0L) {
                                ((received * 100L) / total).toInt().coerceIn(0, 100)
                            } else null
                            if (progress != lastProgress) {
                                lastProgress = progress
                                withContext(Dispatchers.Main.immediate) { onProgress(progress) }
                            }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            val expected = release.sha256?.lowercase()
            if (!expected.isNullOrBlank()) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (actual != expected) {
                    target.delete()
                    error(CHECKSUM_MISMATCH_MESSAGE)
                }
            }
            withContext(Dispatchers.Main.immediate) { onProgress(100) }
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.update-apks", target)
        } catch (error: Exception) {
            if (target.exists() && error.message == CHECKSUM_MISMATCH_MESSAGE) target.delete()
            throw error
        }
    }

    /** True when Android already allows this app to request package installs. */
    fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            appContext.packageManager.canRequestPackageInstalls()

    /** System settings page where the user grants "install unknown apps" for this app. */
    fun installPermissionSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${appContext.packageName}")
        }

    fun openInstaller(apkUri: Uri) {
        require(apkUri.scheme == ContentResolver.SCHEME_CONTENT)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, APK_MIME_TYPE)
            clipData = ClipData.newRawUri("APK", apkUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // Grant read access explicitly to the resolved installer package too;
        // some OEM installers ignore the intent flag alone.
        appContext.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName?.let { pkg ->
            runCatching {
                appContext.grantUriPermission(pkg, apkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        appContext.startActivity(intent)
    }

    private fun httpGetText(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = NETWORK_TIMEOUT_MS
            readTimeout = NETWORK_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            if (connection.responseCode !in 200..299) {
                error("GitHub Releases returned HTTP ${connection.responseCode}")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun resolveInstalledApkVariant(): String {
        if (BuildConfig.TV_MODE) return APK_VARIANT_TV
        val apkPath = appContext.applicationInfo.sourceDir
        val packed = runCatching { abisPackedInApk(apkPath) }.getOrDefault(emptySet())
        if (packed.isNotEmpty()) {
            val variant = variantFromPackedAbis(packed, Build.SUPPORTED_ABIS, tvMode = false)
            preferences.edit().putString(KEY_INSTALLED_APK_VARIANT, variant).apply()
            return variant
        }
        return preferences.getString(KEY_INSTALLED_APK_VARIANT, null)
            ?: variantFromPackedAbis(emptySet(), Build.SUPPORTED_ABIS, tvMode = false)
    }

    private fun parseRelease(jsonText: String, installedVariant: String): AppRelease {
        val root = JSONObject(jsonText)
        val tagName = root.getString("tag_name")
        val version = extractVersion(tagName)
            ?: extractVersion(root.optString("name"))
            ?: error("The latest release has no readable version")
        val notes = root.optString("body")
        val assets = root.getJSONArray("assets")
        val apkAssets = buildList {
            for (index in 0 until assets.length()) {
                val asset = assets.getJSONObject(index)
                val name = asset.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                add(
                    ReleaseApkAsset(
                        name = name,
                        url = asset.getString("browser_download_url"),
                        sizeBytes = asset.optLong("size", 0L),
                        sha256 = parseAssetDigest(asset.optString("digest")),
                    ),
                )
            }
        }
        // Exact installed variant first; a universal install may take the
        // device's primary-ABI asset when no universal asset is published.
        val variantsToTry = buildList {
            add(installedVariant)
            if (installedVariant == APK_VARIANT_UNIVERSAL) {
                addAll(Build.SUPPORTED_ABIS.filter { it in KNOWN_APK_ABIS })
            }
        }
        val apk = variantsToTry.firstNotNullOfOrNull { selectReleaseApk(apkAssets, it) }
            ?: error("Release $tagName does not include a signed APK for $installedVariant")
        return AppRelease(
            version = version,
            tagName = tagName,
            title = root.optString("name").ifBlank { "YosraVpn $version" },
            notes = notes,
            apkName = apk.name,
            apkUrl = apk.url,
            releaseUrl = root.getString("html_url"),
            run = parseBuildRun(apk.name) ?: parseBuildRun(notes),
            sizeBytes = apk.sizeBytes,
            sha256 = apk.sha256,
        )
    }

    companion object {
        internal const val REPOSITORY_URL = "https://github.com/heydar-dev/YosraVpn"
        internal const val RELEASES_URL = "https://github.com/heydar-dev/YosraVpn/releases/tag/v2.1.5"
        private const val RELEASE_API_URL =
            "https://api.github.com/repos/heydar-dev/YosraVpn/releases/tags/v2.1.5"
        internal const val CHECKSUM_MISMATCH_MESSAGE =
            "Downloaded APK checksum does not match the GitHub digest"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val PREFERENCES_NAME = "app_update_state"
        private const val KEY_INSTALLED_APK_VARIANT = "installed_apk_variant"
        private const val UPDATE_DIRECTORY = "updates"
        private const val USER_AGENT = "YosraVpn-Android"
        private const val NETWORK_TIMEOUT_MS = 15_000
        private const val DOWNLOAD_READ_TIMEOUT_MS = 60_000
    }
}

/** Run number from an asset name (…-run115-signed.apk) or release notes. */
internal fun parseBuildRun(text: String): Int? =
    Regex("(?i)run\\s*[-_]?(\\d{1,6})").find(text)?.groupValues?.get(1)?.toIntOrNull()

/** GitHub asset digest looks like "sha256:<hex>"; returns the hex part only. */
internal fun parseAssetDigest(digest: String?): String? {
    val value = digest?.trim()?.lowercase().orEmpty()
    val hex = value.removePrefix("sha256:")
    return hex.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
}

/**
 * Fixed-version update rule: a newer version number always counts; with the
 * same version, a higher build run counts. An unknown current run (0, older
 * installs) treats any readable newer asset run as an update; an unreadable
 * candidate run with the same version is not offered.
 */
internal fun isUpdateAvailable(
    candidateVersion: String,
    candidateRun: Int?,
    currentVersion: String,
    currentRun: Int,
): Boolean {
    if (isVersionNewer(candidateVersion, currentVersion)) return true
    if (candidateRun == null) return false
    return candidateRun > currentRun
}

internal fun isVersionNewer(candidate: String, current: String): Boolean {
    val candidateParts = versionParts(candidate)
    val currentParts = versionParts(current)
    if (candidateParts.isEmpty() || currentParts.isEmpty()) return false
    for (index in 0 until max(candidateParts.size, currentParts.size)) {
        val candidatePart = candidateParts.getOrElse(index) { 0 }
        val currentPart = currentParts.getOrElse(index) { 0 }
        if (candidatePart != currentPart) return candidatePart > currentPart
    }
    return false
}

private fun versionParts(raw: String): List<Int> =
    extractVersion(raw)?.split('.')?.mapNotNull(String::toIntOrNull).orEmpty()

private fun extractVersion(raw: String): String? =
    Regex("\\d+(?:\\.\\d+)+").find(raw)?.value
