// YosraVpn exit lookup.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.vpn

import android.content.Context
import com.yosra.vpn.engine.EngineModeStore
import com.yosra.vpn.engine.pow.PowCoreConfig
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.engine.pow.PowLiveExit
import com.yosra.vpn.engine.tor.TorEngineStore
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import com.yosra.vpn.mci.MciConfig
import com.yosra.vpn.settings.AdvancedSettingsStore
import com.yosra.vpn.settings.CONNECTION_MODE_PROXY
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class ExitIpInfo(
    val ipAddress: String,
    val isp: String,
    val city: String,
    val region: String,
    val country: String,
    val countryCode: String,
    val provider: String,
    val fetchedAtMs: Long,
)

data class ExitIpInfoState(
    val profileId: String? = null,
    val info: ExitIpInfo? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

class ExitIpInfoRepository private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val settingsStore = AdvancedSettingsStore(appContext)
    private val engineModeStore = EngineModeStore.get(appContext)
    private val torEngineStore = TorEngineStore.get(appContext)
    private val powEngineStore = PowEngineStore.get(appContext)
    private val refreshMutex = Mutex()
    private val mutableState = MutableStateFlow(ExitIpInfoState())

    val state: StateFlow<ExitIpInfoState> = mutableState.asStateFlow()

    suspend fun refresh(profileId: String, force: Boolean = false) {
        refreshMutex.withLock {
            val engine = engineModeStore.snapshot()
            val powWarpOnly = engine.isPow && PowLiveExit.warpOnly
            val exitCountry = when {
                engine.isTor -> torEngineStore.snapshot().exitCountryCode
                powWarpOnly -> ""
                engine.isPow -> powEngineStore.snapshot().exitCountryCode
                else -> ""
            }
            val lookupId = lookupId(
                profileId = profileId,
                torEngine = engine.isTor,
                exitCountryCode = exitCountry,
                powEngine = engine.isPow,
                powWarpOnly = powWarpOnly,
            )
            // Personal OpenVPN/WireGuard engines run on the TUN directly:
            // there is no local SOCKS to look through, and this app's own
            // traffic bypasses the tunnel, so a direct lookup would report
            // the real (un-tunnelled) exit. Skip it; the server country
            // from the config is shown instead. No ECONNREFUSED warning.
            val personalProfile = com.yosra.vpn.profiles.ProfileStore(appContext)
                .snapshot().customProfiles.firstOrNull { it.id == profileId }
                ?.protocol in setOf(
                    com.yosra.vpn.profiles.ProxyProtocol.OPENVPN,
                    com.yosra.vpn.profiles.ProxyProtocol.WIREGUARD,
                    com.yosra.vpn.profiles.ProxyProtocol.AMNEZIAWG,
                )
            if (engine.isPersonal || personalProfile) {
                mutableState.value = ExitIpInfoState(profileId = lookupId, info = null)
                AppLogRepository.info(
                    LogSource.APP,
                    "Exit IP lookup skipped for personal engine (no local SOCKS; server country shown)",
                )
                return
            }
            val now = System.currentTimeMillis()
            val memoryInfo = mutableState.value
                .takeIf { it.profileId == lookupId }
                ?.info
            val cachedInfo = memoryInfo ?: readCache(lookupId)
            if (!force && cachedInfo != null && now - cachedInfo.fetchedAtMs <= CACHE_TTL_MS) {
                mutableState.value = ExitIpInfoState(profileId = lookupId, info = cachedInfo)
                return
            }

            mutableState.value = ExitIpInfoState(
                profileId = lookupId,
                info = cachedInfo,
                isLoading = true,
            )
            val socks = when {
                engine.isTor -> {
                    val tor = torEngineStore.snapshot()
                    MciConfig.LOCAL_SOCKS_ADDRESS to tor.socksPort
                }
                engine.isPow -> {
                    val settings = settingsStore.snapshot().validated()
                    val port = if (settings.connectionMode == CONNECTION_MODE_PROXY) {
                        settings.socksPort
                    } else {
                        PowLiveExit.tunSocksPort()
                    }
                    MciConfig.LOCAL_SOCKS_ADDRESS to port
                }
                else -> {
                    val settings = settingsStore.snapshot().validated()
                    settings.socksAddress to settings.socksPort
                }
            }
            // PoW SOCKS may walk both address families (bounded DNS + TCP
            // per family) before answering; the old 15 s cap could abort it
            // mid-fallback and report a working tunnel as failed.
            val timeoutMs = when {
                engine.isPow -> POW_LOOKUP_TIMEOUT_MS
                engine.isTor -> TOR_LOOKUP_TIMEOUT_MS
                else -> LOOKUP_TIMEOUT_MS
            }
            val via = when {
                engine.isTor -> "Tor SOCKS"
                powWarpOnly -> "Yosra EoW WARP SOCKS"
                engine.isPow -> "Yosra PoW SOCKS"
                else -> "Xray SOCKS"
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    lookupThroughSocks(socks.first, socks.second, timeoutMs)
                }
                val wanted = exitCountry.trim().lowercase()
                val got = result.countryCode.trim().lowercase()
                val mismatch = (engine.isTor || engine.isPow) && wanted.isNotEmpty() && got.isNotEmpty() && got != wanted
                if (!mismatch) {
                    writeCache(lookupId, result)
                }
                mutableState.value = ExitIpInfoState(profileId = lookupId, info = result)
                AppLogRepository.info(
                    LogSource.APP,
                    "Exit IP info refreshed via $via: ip=${result.ipAddress} country=${result.countryCode} " +
                        "provider=${result.provider}" + if (mismatch) " (waiting for ExitNodes {$wanted})" else "",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val detail = error.message.orEmpty().replace(Regex("\\s+"), " ").trim().take(120)
                val message = if (detail.isBlank()) error.javaClass.simpleName else detail
                mutableState.value = ExitIpInfoState(
                    profileId = lookupId,
                    info = cachedInfo,
                    errorMessage = message,
                )
                AppLogRepository.warning(LogSource.APP, "Exit IP lookup through $via failed", error)
            }
        }
    }

    private fun lookupThroughSocks(socksAddress: String, socksPort: Int, timeoutMs: Int): ExitIpInfo {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(socksAddress, socksPort))
        // ipwho.is/ipapi.co both answer HTTP 403 to some WARP egress
        // addresses; the Cloudflare trace endpoint still reports the exit
        // IP + country then, so a 403 is not a failed tunnel.
        val providers: List<Pair<String, (String) -> ExitIpInfo>> = listOf(
            "https://ipwho.is/" to ::parseIpWhoIs,
            "https://ipapi.co/json/" to ::parseIpApi,
            "https://www.cloudflare.com/cdn-cgi/trace" to ::parseCloudflareTrace,
        )
        var lastError: Throwable? = null
        // One retry round for a fast SOCKS transport failure (general
        // failure / malformed reply while the carrier was still settling
        // or recovering). A slow failure already spent the budget walking
        // families/providers, so it is reported as-is.
        for (round in 0..1) {
            if (round > 0) Thread.sleep(SOCKS_RETRY_DELAY_MS)
            val roundStartedMs = System.currentTimeMillis()
            for ((url, parse) in providers) {
                val result = runCatchingNonCancellation { parse(fetchJson(url, proxy, timeoutMs)) }
                if (result.isSuccess) return result.getOrThrow()
                val error = result.exceptionOrNull() ?: continue
                lastError?.let { error.addSuppressed(it) }
                lastError = error
            }
            val elapsedMs = System.currentTimeMillis() - roundStartedMs
            if (!isSocksTransportFailure(lastError) || elapsedMs > timeoutMs) break
        }
        throw lastError ?: IllegalStateException("Exit lookup failed")
    }

    private fun isSocksTransportFailure(error: Throwable?): Boolean {
        var current = error
        while (current != null) {
            val message = current.message.orEmpty()
            if (message.contains("SOCKS", ignoreCase = true) ||
                message.contains("Malformed reply", ignoreCase = true)
            ) {
                return true
            }
            current = current.cause
        }
        return error?.suppressed?.any { isSocksTransportFailure(it) } == true
    }

    private fun parseCloudflareTrace(payload: String): ExitIpInfo {
        val fields = payload.lineSequence()
            .mapNotNull { line ->
                val at = line.indexOf('=')
                if (at <= 0) null else line.substring(0, at).trim() to line.substring(at + 1).trim()
            }
            .toMap()
        return requireUsable(
            ExitIpInfo(
                ipAddress = fields["ip"].orEmpty(),
                isp = "",
                city = "",
                region = "",
                country = fields["loc"].orEmpty().uppercase(),
                countryCode = fields["loc"].orEmpty().uppercase(),
                provider = "cloudflare-trace",
                fetchedAtMs = System.currentTimeMillis(),
            ),
        )
    }
    private fun fetchJson(url: String, proxy: Proxy, timeoutMs: Int): String {
        val connection = URL(url).openConnection(proxy) as HttpsURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("User-Agent", "YosraVpn/0.1")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val payload = stream?.buffered()?.use { input ->
                val output = ByteArrayOutputStream(2_048)
                val buffer = ByteArray(2_048)
                while (output.size() < MAX_RESPONSE_BYTES) {
                    val read = input.read(buffer, 0, minOf(buffer.size, MAX_RESPONSE_BYTES - output.size()))
                    if (read < 0) break
                    if (read > 0) output.write(buffer, 0, read)
                }
                output.toString(Charsets.UTF_8.name())
            }.orEmpty()
            check(code in 200..299) { "HTTP $code" }
            check(payload.isNotBlank()) { "Empty response" }
            payload
        } finally {
            connection.disconnect()
        }
    }

    private fun parseIpWhoIs(payload: String): ExitIpInfo {
        val json = JSONObject(payload)
        check(json.optBoolean("success", false)) { json.optString("message", "Lookup failed") }
        val connection = json.optJSONObject("connection")
        return requireUsable(
            ExitIpInfo(
                ipAddress = json.optString("ip"),
                isp = connection?.optString("isp").orEmpty()
                    .ifBlank { connection?.optString("org").orEmpty() },
                city = json.optString("city"),
                region = json.optString("region"),
                country = json.optString("country"),
                countryCode = json.optString("country_code").uppercase(),
                provider = "ipwho.is",
                fetchedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    private fun parseIpApi(payload: String): ExitIpInfo {
        val json = JSONObject(payload)
        check(!json.optBoolean("error", false)) { json.optString("reason", "Lookup failed") }
        return requireUsable(
            ExitIpInfo(
                ipAddress = json.optString("ip"),
                isp = json.optString("org"),
                city = json.optString("city"),
                region = json.optString("region"),
                country = json.optString("country_name"),
                countryCode = json.optString("country_code").uppercase(),
                provider = "ipapi.co",
                fetchedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    private fun requireUsable(info: ExitIpInfo): ExitIpInfo {
        check(info.ipAddress.isNotBlank()) { "Missing public IP" }
        return info
    }

    private fun readCache(profileId: String): ExitIpInfo? {
        val raw = prefs.getString(cacheKey(profileId), null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            ExitIpInfo(
                ipAddress = json.optString("ip"),
                isp = json.optString("isp"),
                city = json.optString("city"),
                region = json.optString("region"),
                country = json.optString("country"),
                countryCode = json.optString("countryCode"),
                provider = json.optString("provider"),
                fetchedAtMs = json.optLong("fetchedAtMs"),
            ).takeIf { it.ipAddress.isNotBlank() && it.fetchedAtMs > 0L }
        }.getOrNull()
    }

    private fun writeCache(profileId: String, info: ExitIpInfo) {
        prefs.edit().putString(
            cacheKey(profileId),
            JSONObject()
                .put("ip", info.ipAddress)
                .put("isp", info.isp)
                .put("city", info.city)
                .put("region", info.region)
                .put("country", info.country)
                .put("countryCode", info.countryCode)
                .put("provider", info.provider)
                .put("fetchedAtMs", info.fetchedAtMs)
                .toString(),
        ).apply()
    }

    private fun cacheKey(profileId: String): String = "$CACHE_PREFIX${profileId.hashCode().toUInt().toString(16)}"

    companion object {
        private const val PREFS = "exit_ip_info_cache_v1"
        private const val CACHE_PREFIX = "profile:"
        private const val LOOKUP_TIMEOUT_MS = 5_000
        private const val TOR_LOOKUP_TIMEOUT_MS = 15_000
        private const val POW_LOOKUP_TIMEOUT_MS = 20_000
        private const val SOCKS_RETRY_DELAY_MS = 1_500L
        private const val MAX_RESPONSE_BYTES = 128 * 1_024
        private const val CACHE_TTL_MS = 10L * 60L * 1_000L
        const val TOR_LOOKUP_ID = "engine:tor_webtunnel"
        const val POW_LOOKUP_ID = "engine:yosra_pow"

        fun lookupId(
            profileId: String,
            torEngine: Boolean,
            exitCountryCode: String = "",
            powEngine: Boolean = false,
            powWarpOnly: Boolean = false,
        ): String = when {
            torEngine -> {
                val country = exitCountryCode.trim().lowercase().ifBlank { "auto" }
                "$TOR_LOOKUP_ID:$country"
            }
            powEngine && powWarpOnly -> "$POW_LOOKUP_ID:warp"
            powEngine -> {
                val country = exitCountryCode.trim().lowercase().ifBlank { "auto" }
                "$POW_LOOKUP_ID:$country"
            }
            else -> profileId
        }

        @Volatile private var instance: ExitIpInfoRepository? = null

        fun get(context: Context): ExitIpInfoRepository = instance ?: synchronized(this) {
            instance ?: ExitIpInfoRepository(context.applicationContext).also { instance = it }
        }

        private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> = try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }
}
