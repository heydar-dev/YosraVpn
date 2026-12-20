// YosraVpn EoW exit
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine.exit

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import com.yosra.vpn.engine.pow.CatalogState
import com.yosra.vpn.engine.pow.CatalogStats
import com.yosra.vpn.engine.pow.CatalogStep

internal data class GateRelay(val ip: String, val port: Int, val country: String, val score: Long, val config: String, val serverName: String = "opengw.net") {
    val id get() = "$ip:$port"
}

internal object GateDirectory {
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val WEEK = 7 * 24 * 3_600_000L
    val countries = MutableStateFlow<List<String>>(emptyList())
    val updateState = MutableStateFlow(CatalogState())
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("direct_gate_directory", Context.MODE_PRIVATE)
    fun loadCountries(ctx: Context) {
        val p = prefs(ctx)
        val cached = p.getStringSet("countries", emptySet()).orEmpty()
        // Seed countries stay visible until a live directory replaces them;
        // expiring the seed left the picker empty before the first connect.
        countries.value = (cached + EowCountrySeed.codes(ctx, "vpngate", SEED_COUNTRIES)).distinct().sorted()
    }

    /** Refresh the country list straight from the live VPN Gate directory. */
    suspend fun refreshCountries(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        if (updateState.value.busy) return@withContext false
        val previousStats = updateState.value.stats
        val directory = AtomicFile(File(ctx.noBackupFilesDir, "direct-gate.csv"))
        val previousIds = runCatching {
            parse(directory.openRead().use { it.readBytes() }).map { it.id }.toSet()
        }.getOrDefault(emptySet())
        updateState.value = CatalogState(step = CatalogStep.DOWNLOAD, stats = previousStats)
        runCatching {
            val bytes = withExitHttps(URL("https://www.vpngate.net/api/iphone/"), Proxy.NO_PROXY) { conn ->
                conn.connectTimeout = 6_000
                conn.readTimeout = 10_000
                conn.instanceFollowRedirects = false
                check(conn.responseCode == 200) { "VPN Gate directory HTTP " + conn.responseCode }
                conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16_384)
                    val length = conn.contentLength
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        check(out.size() + n <= MAX_BYTES) { "VPN Gate directory too large" }
                        out.write(buf, 0, n)
                        if (length > 0) {
                            updateState.value = updateState.value.copy(
                                percent = (out.size() * 100L / length).toInt().coerceIn(0, 100),
                            )
                        }
                    }
                    out.toByteArray()
                }
            }
            updateState.value = updateState.value.copy(step = CatalogStep.VERIFY, percent = null)
            val rows = parse(bytes)
            check(rows.isNotEmpty()) { "VPN Gate directory contained no supported TCP relays" }
            val received = bytes.decodeToString().lineSequence()
                .count { it.isNotEmpty() && it[0] !in "#*" }
            updateState.value = updateState.value.copy(step = CatalogStep.SAVE)
            val file = directory.startWrite()
            try { file.write(bytes); directory.finishWrite(file) } catch (e: Exception) { directory.failWrite(file); throw e }
            val codes = rows.map { it.country }.toSet()
            val now = System.currentTimeMillis()
            prefs(ctx).edit().putLong("updated", now).putStringSet("countries", codes).apply()
            countries.value = codes.sorted()
            updateState.value = CatalogState(
                stats = CatalogStats(
                    time = now,
                    received = received,
                    valid = rows.size,
                    added = rows.count { it.id !in previousIds },
                    duplicates = (received - rows.size).coerceAtLeast(0),
                ),
            )
        }.onFailure {
            updateState.value = CatalogState(stats = previousStats, error = updateState.value.step)
        }.isSuccess
    }

    suspend fun loadReceipt(ctx: Context) = withContext(Dispatchers.IO) {
        if (updateState.value.stats != null || updateState.value.busy) return@withContext
        val updated = prefs(ctx).getLong("updated", 0)
        val directory = AtomicFile(File(ctx.noBackupFilesDir, "direct-gate.csv"))
        val rows = runCatching {
            parse(directory.openRead().use { it.readBytes() })
        }.getOrDefault(emptyList())
        if (updated > 0 && rows.isNotEmpty()) {
            updateState.value = CatalogState(
                stats = CatalogStats(updated, rows.size, rows.size, 0, 0),
            )
        }
    }

    suspend fun candidates(ctx: Context, basePort: Int, country: String, hours: Int): List<GateRelay> = withContext(Dispatchers.IO) {
        val directory = AtomicFile(File(ctx.noBackupFilesDir, "direct-gate.csv"))
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        val age = now - p.getLong("updated", 0)
        fun cached() = runCatching { directory.openRead().use { parse(it.readBytes()) } }.getOrDefault(emptyList())
        var rows = if (age in 0..hours * 3_600_000L) cached() else emptyList()
        if (rows.isEmpty()) {
            try {
                val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", basePort))
                val bytes = withExitHttps(URL("https://www.vpngate.net/api/iphone/"), proxy) { conn ->
                    conn.connectTimeout = 6_000
                    conn.readTimeout = 10_000
                    conn.instanceFollowRedirects = false
                    check(conn.responseCode == 200) { "VPN Gate directory HTTP " + conn.responseCode }
                    conn.inputStream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16_384)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            check(out.size() + n <= MAX_BYTES) { "VPN Gate directory too large" }
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                }
                rows = parse(bytes)
                check(rows.isNotEmpty()) { "VPN Gate directory contained no supported TCP relays" }
                val file = directory.startWrite()
                try { file.write(bytes); directory.finishWrite(file) } catch (e: Exception) { directory.failWrite(file); throw e }
                val codes = rows.map { it.country }.toSet()
                p.edit().putLong("updated", now).putStringSet("countries", codes).apply()
                countries.value = codes.sorted()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                rows = if (age in 0..WEEK) cached() else emptyList()
                if (rows.isEmpty()) { // bundled seed as last resort, however old
                    rows = ctx.assets.open("direct/gate-seed.csv.gz").use { src -> GZIPInputStream(src).use { parse(it.readBytes()) } }
                }
                if (rows.isEmpty()) throw IllegalStateException("VPN Gate directory unavailable: " + e.message, e)
            }
        }
        if (rows.isNotEmpty()) countries.value = rows.map { it.country }.distinct().sorted()
        val candidates = rows.filter { country.isBlank() || it.country.equals(country, true) }
        check(candidates.isNotEmpty()) { "No current VPN Gate TCP relay for $country" }
        ranked(candidates, p, now)
    }

    internal fun ranked(candidates: List<GateRelay>, p: android.content.SharedPreferences, now: Long) =
        candidates.sortedWith(compareBy<GateRelay> { p.getLong("failed/" + it.id, 0) > now - 900_000 }
            .thenByDescending { p.getLong("good/" + it.id, 0) > now - WEEK }
            .thenByDescending { p.getLong("rate/" + it.id, 0) }.thenByDescending { it.score })

    fun record(ctx: Context, provider: ExitProvider, relay: GateRelay, rate: Long?) {
        val p = if (provider == ExitProvider.RISEUP) RiseupDirectory.prefs(ctx) else prefs(ctx)
        val edit = p.edit()
        val now = System.currentTimeMillis()
        if (rate == null) edit.putLong("failed/" + relay.id, now)
        else {
            val old = p.getLong("rate/" + relay.id, rate)
            edit.putLong("good/" + relay.id, now).putLong("rate/" + relay.id, (old + rate) / 2).remove("failed/" + relay.id)
        }
        for ((key, timestamp) in p.all) {
            if ((key.startsWith("failed/") || key.startsWith("good/")) && timestamp is Long && now - timestamp > WEEK) {
                edit.remove(key)
                if (key.startsWith("good/")) edit.remove("rate/" + key.substringAfter('/'))
            }
        }
        edit.apply()
    }

    private val ipv4 = Regex("""(?:[0-9]{1,3}\.){3}[0-9]{1,3}""")
    private val whitespace = Regex("\\s+")
    private val countryCode = Regex("[A-Z]{2}")
    private val blocks = listOf("ca", "cert", "key").associateWith { name ->
        Regex("(?ms)^<$name>\\s*(-----BEGIN [A-Z ]+-----[A-Za-z0-9+/=\\s-]+-----END [A-Z ]+-----)\\s*</$name>")
    }

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    internal fun parse(data: ByteArray): List<GateRelay> {
        if (data.size > MAX_BYTES) return emptyList()
        val lines = data.toString(Charsets.UTF_8).lineSequence()
        return lines.filter { it.isNotEmpty() && it[0] !in "#*" && it.length <= 65_536 }.mapNotNull { line ->
            val head = line.split(',', limit = 8)
            if (head.size != 8) return@mapNotNull null
            val ip = head[1]
            val code = head[6]
            if (!ipv4.matches(ip) || !countryCode.matches(code)) return@mapNotNull null
            val octets = ip.split('.').map { it.toInt() }
            if (octets.any { it > 255 } || octets[0] in listOf(0, 10, 127) || octets[0] >= 224 ||
                (octets[0] == 169 && octets[1] == 254) || (octets[0] == 172 && octets[1] in 16..31) ||
                (octets[0] == 192 && octets[1] == 168) || (octets[0] == 100 && octets[1] in 64..127)) return@mapNotNull null
            val config = runCatching { kotlin.io.encoding.Base64.decode(line.substringAfterLast(',').trim()).toString(Charsets.UTF_8) }.getOrNull() ?: return@mapNotNull null
            val fields = config.lineSequence().map { it.trim() }.filter { it.startsWith("proto ") || it.startsWith("remote ") }.map { it.split(whitespace) }.toList()
            if (fields.singleOrNull { it.first() == "proto" }?.getOrNull(1) !in listOf("tcp", "tcp-client", "tcp4-client")) return@mapNotNull null
            val remote = fields.singleOrNull { it.first() == "remote" } ?: return@mapNotNull null
            val port = remote.getOrNull(2)?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return@mapNotNull null
            if (remote.getOrNull(1) != ip) return@mapNotNull null
            val profile = StringBuilder("client\ndev tun\nproto tcp-client\nremote $ip $port\nremote-cert-tls server\nverify-x509-name opengw.net name\ntls-version-min 1.2\ndata-ciphers AES-256-GCM:AES-128-GCM:AES-128-CBC\ndata-ciphers-fallback AES-128-CBC\nauth SHA1\nnobind\nauth-nocache\nconnect-retry-max 1\nconnect-timeout 7\nverb 3\n")
            for ((name, pattern) in blocks) {
                val pem = pattern.find(config)?.groupValues?.get(1) ?: return@mapNotNull null
                profile.append("<$name>\n$pem\n</$name>\n")
            }
            GateRelay(ip, port, code.lowercase(java.util.Locale.US), head[2].toLongOrNull() ?: 0, profile.toString())
        }.distinctBy { it.id }.toList()
    }

    private val SEED_COUNTRIES = listOf("in", "jp", "kr", "ro", "ru", "th", "us", "vn")
}

/** EoW exit country lists shipped inside the APK (assets/eow-countries.txt). */
internal object EowCountrySeed {
    fun codes(ctx: Context, provider: String, fallback: List<String>): List<String> = runCatching {
        ctx.assets.open("eow-countries.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }
                .firstOrNull { it.substringBefore('\t') == provider }
                ?.substringAfter('\t', "")?.split(',')?.map(String::trim)
                ?.filter { it.length == 2 }?.takeIf { it.isNotEmpty() }
        }
    }.getOrNull() ?: fallback
}
