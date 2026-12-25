package com.yosra.vpn.profiles

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ProfileImportResult(
    val library: ProfileLibrary,
    val importedCount: Int,
    val errors: List<String>,
)


class ProfileStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun snapshot(): ProfileLibrary {
        migrateLegacyOnce()
        purgeProtonCatalogOnce()
        val profiles = readProfiles()
        val requested = prefs.getString(KEY_SELECTED, ProxyProfile.AUTO_ID) ?: ProxyProfile.AUTO_ID
        val selected = ProxyProfile.migrateSelectedId(requested).takeIf { id ->
            ProxyProfile.isProtectedBuiltIn(id) || profiles.any { it.id == id }
        } ?: ProxyProfile.AUTO_ID
        if (selected != requested) prefs.edit().putString(KEY_SELECTED, selected).apply()
        return ProfileLibrary(profiles, selected)
    }

    @Synchronized
    fun select(id: String): ProfileLibrary {
        val current = snapshot()
        val profile = current.allProfiles.firstOrNull { it.id == id }
            ?: error("Profile is no longer available")
        // Personal configs have their own per-engine selection; selecting
        // one must never become the Xray selection.
        if (profile.isPersonalConfig) return selectPersonal(id)
        prefs.edit().putString(KEY_SELECTED, id).apply()
        return current.copy(selectedId = id)
    }

    @Synchronized
    fun importText(
        text: String,
        nameOverride: String? = null,
        ovpnUsername: String = "",
        ovpnPassword: String = "",
    ): ProfileImportResult {
        if (OpenVpnConfParser.looksLikeOvpn(text)) {
            return runCatching {
                OpenVpnConfParser.parse(
                    text, nameOverride = nameOverride,
                    username = ovpnUsername, password = ovpnPassword,
                )
            }.fold(
                onSuccess = { profile ->
                    val current = snapshot().customProfiles.toMutableList()
                    current.removeAll { existing ->
                        existing.protocol == ProxyProtocol.OPENVPN &&
                            ProfileUriParser.canonicalUri(existing) == ProfileUriParser.canonicalUri(profile)
                    }
                    current.add(0, profile)
                    writeProfiles(current)
                    ProfileImportResult(snapshot(), 1, emptyList())
                },
                onFailure = { error ->
                    ProfileImportResult(snapshot(), 0, listOf(error.message ?: "Invalid OpenVPN configuration"))
                },
            )
        }
        if (WireGuardConfParser.looksLikeConf(text)) {
            return runCatching { WireGuardConfParser.parse(text, nameOverride = nameOverride) }
                .fold(
                    onSuccess = { profile ->
                        val current = snapshot().customProfiles.toMutableList()
                        current.removeAll { existing ->
                            (existing.protocol == ProxyProtocol.WIREGUARD ||
                                existing.protocol == ProxyProtocol.AMNEZIAWG) &&
                                ProfileUriParser.canonicalUri(existing) == ProfileUriParser.canonicalUri(profile)
                        }
                        current.add(0, profile)
                        writeProfiles(current)
                        ProfileImportResult(snapshot(), 1, emptyList())
                    },
                    onFailure = { error ->
                        ProfileImportResult(snapshot(), 0, listOf(error.message ?: "Invalid WireGuard configuration"))
                    },
                )
        }
        val candidates = ProfileUriParser.extractUris(text).ifEmpty {
            if (
                text.trim().startsWith("vless://", true) ||
                text.trim().startsWith("trojan://", true) ||
                text.trim().startsWith("vmess://", true)
            ) {
                listOf(text.trim())
            } else {
                emptyList()
            }
        }
        if (candidates.isEmpty()) {
            return ProfileImportResult(snapshot(), 0, listOf("No VLESS, Trojan or VMess URI found"))
        }
        val current = snapshot().customProfiles.toMutableList()
        val errors = mutableListOf<String>()
        var imported = 0
        candidates.forEachIndexed { index, raw ->
            runCatching {
                ProfileUriParser.parse(raw, nameOverride = nameOverride.takeIf { candidates.size == 1 })
            }.onSuccess { profile ->
                current.removeAll { existing ->
                    !existing.isBuiltIn && ProfileUriParser.canonicalUri(existing) == ProfileUriParser.canonicalUri(profile)
                }
                current.add(0, profile)
                imported++
            }.onFailure { error ->
                errors += "Item ${index + 1}: ${error.message ?: "invalid configuration"}"
            }
        }
        if (imported > 0) writeProfiles(current)
        return ProfileImportResult(snapshot(), imported, errors)
    }

    @Synchronized
    fun importProfiles(profiles: List<ProxyProfile>): ProfileImportResult {
        if (profiles.isEmpty()) return ProfileImportResult(snapshot(), 0, emptyList())
        val current = snapshot().customProfiles.toMutableList()
        var imported = 0
        profiles.asReversed().forEach { profile ->
            if (profile.isBuiltIn) return@forEach
            val canonical = ProfileUriParser.canonicalUri(profile)
            current.removeAll { existing ->
                existing.id == profile.id || ProfileUriParser.canonicalUri(existing) == canonical
            }
            current.add(0, profile)
            imported++
        }
        if (imported > 0) writeProfiles(current)
        return ProfileImportResult(snapshot(), imported, emptyList())
    }

    @Synchronized
    fun update(id: String, rawUri: String, name: String): ProfileLibrary {
        require(!ProxyProfile.isProtectedBuiltIn(id)) { "Built-in profile is read-only" }
        val current = snapshot().customProfiles.toMutableList()
        val index = current.indexOfFirst { it.id == id }
        require(index >= 0) { "Profile is no longer available" }
        current[index] = if (current[index].protocol in PERSONAL_PROTOCOLS) {
            current[index].copy(name = name.trim().ifBlank { current[index].name })
        } else {
            ProfileUriParser.parse(rawUri, id = id, nameOverride = name)
        }
        writeProfiles(current)
        return snapshot()
    }

    /** OpenVPN credentials edit: stored on this device only, never logged. */
    @Synchronized
    fun updateOvpnCredentials(id: String, username: String, password: String): ProfileLibrary {
        val current = snapshot().customProfiles.toMutableList()
        val index = current.indexOfFirst { it.id == id }
        require(index >= 0) { "Profile is no longer available" }
        require(current[index].protocol == ProxyProtocol.OPENVPN) { "Not an OpenVPN profile" }
        current[index] = current[index].copy(
            ovpnUsername = username.trim(),
            ovpnPassword = password,
        )
        writeProfiles(current)
        return snapshot()
    }

    @Synchronized
    fun rename(id: String, name: String): ProfileLibrary {
        require(!ProxyProfile.isProtectedBuiltIn(id)) { "Built-in profile is read-only" }
        require(name.isNotBlank()) { "Name is empty" }
        val current = snapshot().customProfiles.toMutableList()
        val index = current.indexOfFirst { it.id == id }
        require(index >= 0) { "Profile is no longer available" }
        current[index] = current[index].copy(name = name.trim())
        writeProfiles(current)
        return snapshot()
    }

    @Synchronized
    fun updateCountry(id: String, country: CountryMetadata): ProfileLibrary {
        require(!ProxyProfile.isProtectedBuiltIn(id)) { "Built-in profile is read-only" }
        if (!country.isKnown) return snapshot()
        val current = snapshot().customProfiles.toMutableList()
        val index = current.indexOfFirst { it.id == id }
        require(index >= 0) { "Profile is no longer available" }
        if (current[index].country == country) return snapshot()
        current[index] = current[index].copy(country = country)
        writeProfiles(current)
        return snapshot()
    }

    @Synchronized
    fun delete(id: String): ProfileLibrary {
        return deleteMany(setOf(id))
    }

    @Synchronized
    fun deleteMany(ids: Set<String>): ProfileLibrary {
        require(ProxyProfile.AUTO_ID !in ids) { "Built-in profile is read-only" }
        if (ids.isEmpty()) return snapshot()
        val before = snapshot()
        val remaining = before.customProfiles.filterNot { it.id in ids }
        writeProfiles(remaining)
        if (before.selectedId in ids) prefs.edit().putString(KEY_SELECTED, ProxyProfile.AUTO_ID).apply()
        return snapshot()
    }

    fun selectedProfile(): ProxyProfile = snapshot().selectedProfile

    /**
     * Per-engine personal selection: the OpenVPN tab and the WireGuard tab
     * each remember their own config, independent of the Xray selection.
     * Falls back to the global selection when it already matches, then to
     * the first config of that kind; null when none is imported yet.
     */
    @Synchronized
    fun selectedPersonalProfile(openVpn: Boolean): ProxyProfile? {
        val library = snapshot()
        val matches: (ProxyProfile) -> Boolean = if (openVpn) {
            { it.protocol == ProxyProtocol.OPENVPN }
        } else {
            { it.protocol == ProxyProtocol.WIREGUARD || it.protocol == ProxyProtocol.AMNEZIAWG }
        }
        val scopedId = prefs.getString(if (openVpn) KEY_SELECTED_OVPN else KEY_SELECTED_WG, null)
        return library.customProfiles.firstOrNull { it.id == scopedId && matches(it) }
            ?: library.customProfiles.firstOrNull { it.id == library.selectedId && matches(it) }
            ?: library.customProfiles.firstOrNull(matches)
    }

    @Synchronized
    fun selectPersonal(id: String): ProfileLibrary {
        val profile = snapshot().customProfiles.firstOrNull { it.id == id }
            ?: error("Profile is no longer available")
        val key = when (profile.protocol) {
            ProxyProtocol.OPENVPN -> KEY_SELECTED_OVPN
            ProxyProtocol.WIREGUARD, ProxyProtocol.AMNEZIAWG -> KEY_SELECTED_WG
            else -> null
        }
        if (key != null) prefs.edit().putString(key, id).apply()
        return snapshot()
    }

    @Synchronized
    fun backupProfilesJson(): String {
        snapshot()
        return prefs.getString(KEY_PROFILES, "[]") ?: "[]"
    }

    @Synchronized
    fun backupSelectedId(): String = snapshot().selectedId

    /** Returns applied keys and skipped profile rows or a bad selection. */
    @Synchronized
    fun replaceFromBackup(rawJson: String?, selectedId: String?): Pair<Int, Int> {
        var applied = 0
        var ignored = 0
        if (rawJson != null) {
            val array = runCatching { JSONArray(rawJson) }.getOrNull()
            if (array == null) {
                ignored++
            } else {
                val parsed = mutableListOf<ProxyProfile>()
                repeat(array.length()) { index ->
                    val item = array.optJSONObject(index)
                    if (item == null) {
                        ignored++
                        return@repeat
                    }
                    val storedCountry = CountryMetadata.resolve(
                        item.optString("countryCode"),
                        item.optString("countryName"),
                    )
                    val profile = runCatching {
                        (item.optJSONObject("wg")?.let { wg ->
                            profileFromWgJson(item.optString("id"), item.optString("name"), wg)
                        } ?: item.optJSONObject("ovpn")?.let { ovpn ->
                            profileFromOvpnJson(item.optString("id"), item.optString("name"), ovpn)
                        } ?: ProfileUriParser.parse(
                            item.optString("uri"),
                            id = item.optString("id"),
                            nameOverride = item.optString("name"),
                        )).let { parsedProfile ->
                            if (storedCountry.isKnown) parsedProfile.copy(country = storedCountry) else parsedProfile
                        }
                    }.getOrNull()
                    if (profile == null || profile.isBuiltIn) ignored++ else parsed += profile
                }
                writeProfiles(parsed)
                applied++
            }
        }
        if (selectedId != null) {
            val library = snapshot()
            val id = ProxyProfile.migrateSelectedId(selectedId)
            val ok = ProxyProfile.isProtectedBuiltIn(id) || library.customProfiles.any { it.id == id }
            prefs.edit().putString(KEY_SELECTED, if (ok) id else ProxyProfile.AUTO_ID).apply()
            if (ok) applied++ else ignored++
        }
        return applied to ignored
    }

    @Synchronized
    fun resetCustomProfiles() {
        writeProfiles(emptyList())
        prefs.edit().putString(KEY_SELECTED, ProxyProfile.AUTO_ID).apply()
    }

    @Synchronized
    fun restoreProfilePrefs(rawJson: String, selectedId: String) {
        prefs.edit()
            .putString(KEY_PROFILES, rawJson)
            .putString(KEY_SELECTED, selectedId)
            .apply()
    }

    @Synchronized
    fun markActive(id: String, endpoint: ProfileEndpoint) {
        prefs.edit()
            .putString(KEY_ACTIVE, id)
            .putString(KEY_ACTIVE_HOST, endpoint.host)
            .putInt(KEY_ACTIVE_PORT, endpoint.port)
            .apply()
    }

    @Synchronized
    fun clearActive() {
        prefs.edit()
            .remove(KEY_ACTIVE)
            .remove(KEY_ACTIVE_HOST)
            .remove(KEY_ACTIVE_PORT)
            .apply()
    }

    fun activeProfile(): ProxyProfile? {
        val id = prefs.getString(KEY_ACTIVE, null) ?: return null
        return snapshot().allProfiles.firstOrNull { it.id == id }
    }

    fun activeEndpoint(): ProfileEndpoint? {
        val host = prefs.getString(KEY_ACTIVE_HOST, null)?.trim().orEmpty()
        val port = prefs.getInt(KEY_ACTIVE_PORT, 0)
        return if (host.isNotBlank() && port in 1..65_535) ProfileEndpoint(host, port) else null
    }

    private fun readProfiles(): List<ProxyProfile> = runCatching {
        val array = JSONArray(prefs.getString(KEY_PROFILES, "[]") ?: "[]")
        buildList {
            repeat(array.length()) { index ->
                val item = array.optJSONObject(index) ?: return@repeat
                val id = item.optString("id")
                val uri = item.optString("uri")
                val name = item.optString("name")
                val storedCountry = CountryMetadata.resolve(
                    item.optString("countryCode"),
                    item.optString("countryName"),
                )
                runCatching {
                    (item.optJSONObject("wg")?.let { wg -> profileFromWgJson(id, name, wg) }
                        ?: item.optJSONObject("ovpn")?.let { ovpn -> profileFromOvpnJson(id, name, ovpn) }
                        ?: ProfileUriParser.parse(uri, id = id, nameOverride = name)).let { profile ->
                        if (storedCountry.isKnown) profile.copy(country = storedCountry) else profile
                    }
                }
                    .getOrNull()?.let(::add)
            }
        }
    }.getOrDefault(emptyList())

    private fun writeProfiles(profiles: List<ProxyProfile>) {
        val array = JSONArray()
        profiles.forEach { profile ->
            val persistedUri = profile.rawUri
                .takeIf { ProfileUriParser.extractUris(it).isNotEmpty() }
                ?: ProfileUriParser.canonicalUri(profile)
            val item = JSONObject()
                .put("id", profile.id)
                .put("name", profile.name)
                .put("uri", persistedUri)
            if (profile.protocol == ProxyProtocol.WIREGUARD ||
                profile.protocol == ProxyProtocol.AMNEZIAWG
            ) {
                item.put("wg", JSONObject()
                    .put("privateKey", profile.credential)
                    .put("peerPublicKey", profile.wgPeerPublicKey)
                    .put("presharedKey", profile.wgPresharedKey)
                    .put("addresses", profile.wgAddresses)
                    .put("dns", profile.wgDns)
                    .put("mtu", profile.wgMtu)
                    .put("allowedIps", profile.wgAllowedIps)
                    .put("keepalive", profile.wgKeepalive)
                    .put("host", profile.serverHost)
                    .put("port", profile.serverPort)
                    .put("amnezia", profile.wgAmneziaParams))
            }
            if (profile.protocol == ProxyProtocol.OPENVPN) {
                item.put("ovpn", JSONObject()
                    .put("config", profile.ovpnConfig)
                    .put("username", profile.ovpnUsername)
                    .put("password", profile.ovpnPassword))
            }
            if (profile.country.isKnown) {
                item.put("countryCode", profile.country.countryCode)
                item.put("countryName", profile.country.countryName)
            }
            array.put(item)
        }
        prefs.edit().putString(KEY_PROFILES, array.toString()).apply()
    }

    private fun profileFromWgJson(id: String, name: String, wg: JSONObject): ProxyProfile {
        val conf = buildString {
            appendLine("[Interface]")
            appendLine("PrivateKey = ${wg.optString("privateKey")}")
            appendLine("Address = ${wg.optString("addresses")}")
            if (wg.optString("dns").isNotBlank()) appendLine("DNS = ${wg.optString("dns")}")
            appendLine("MTU = ${wg.optInt("mtu", 1280)}")
            wg.optString("amnezia").split(';').filter { it.contains('=') }.forEach { pair ->
                val key = pair.substringBefore('=').trim()
                val value = pair.substringAfter('=').trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    appendLine("${key.replaceFirstChar { it.uppercase() }} = $value")
                }
            }
            appendLine("[Peer]")
            appendLine("PublicKey = ${wg.optString("peerPublicKey")}")
            if (wg.optString("presharedKey").isNotBlank()) {
                appendLine("PresharedKey = ${wg.optString("presharedKey")}")
            }
            val host = wg.optString("host")
            val endpointHost = if (host.contains(':')) "[$host]" else host
            appendLine("Endpoint = $endpointHost:${wg.optInt("port")}")
            appendLine("AllowedIPs = ${wg.optString("allowedIps").ifBlank { "0.0.0.0/0, ::/0" }}")
            appendLine("PersistentKeepalive = ${wg.optInt("keepalive", 25)}")
        }
        return WireGuardConfParser.parse(conf, id = id.ifBlank { "wg:${java.util.UUID.randomUUID()}" }, nameOverride = name)
    }

    private fun profileFromOvpnJson(id: String, name: String, ovpn: JSONObject): ProxyProfile =
        OpenVpnConfParser.parse(
            ovpn.optString("config"),
            id = id.ifBlank { "ovpn:${java.util.UUID.randomUUID()}" },
            nameOverride = name,
            username = ovpn.optString("username"),
            password = ovpn.optString("password"),
        )

    /**
     * Catalog v2: stored Proton catalog profiles from older builds may
     * carry a wrong remote (UDP 80, remote-random) and a stale selection.
     * Purge them once on upgrade; the catalog regenerates profiles from
     * settings at connect time. Personal imported configs are untouched.
     */
    private fun purgeProtonCatalogOnce() {
        if (prefs.getBoolean(KEY_PROTON_CATALOG_V2, false)) return
        val kept = readProfiles().filterNot { it.id.startsWith("proton:") }
        writeProfiles(kept)
        val editor = prefs.edit().putBoolean(KEY_PROTON_CATALOG_V2, true)
        if (prefs.getString(KEY_SELECTED_OVPN, null)?.startsWith("proton:") == true) {
            editor.remove(KEY_SELECTED_OVPN)
        }
        if (prefs.getString(KEY_SELECTED, null)?.startsWith("proton:") == true) {
            editor.putString(KEY_SELECTED, ProxyProfile.AUTO_ID)
        }
        if (prefs.getString(KEY_ACTIVE, null)?.startsWith("proton:") == true) {
            editor.remove(KEY_ACTIVE).remove(KEY_ACTIVE_HOST).remove(KEY_ACTIVE_PORT)
        }
        editor.apply()
    }

    private fun migrateLegacyOnce() {
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        val legacy = appContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val selectedLegacy = legacy.getLong("selected", -1L)
        val migrated = mutableListOf<ProxyProfile>()
        var migratedSelection: String? = null
        runCatching {
            val old = JSONArray(legacy.getString("profiles", "[]") ?: "[]")
            repeat(old.length()) { index ->
                val item = old.optJSONObject(index) ?: return@repeat
                val oldId = item.optLong("id", -1L)
                val oldName = item.optString("name")
                val firstUri = ProfileUriParser.extractUris(item.optString("content")).firstOrNull() ?: return@repeat
                val newId = "legacy:$oldId"
                runCatching { ProfileUriParser.parse(firstUri, id = newId, nameOverride = oldName) }
                    .onSuccess {
                        migrated += it
                        if (oldId == selectedLegacy) migratedSelection = newId
                    }
            }
        }
        if (migrated.isNotEmpty() && readProfiles().isEmpty()) writeProfiles(migrated)
        prefs.edit()
            .putBoolean(KEY_MIGRATED, true)
            .apply {
                migratedSelection?.let { putString(KEY_SELECTED, it) }
            }
            .apply()
    }

    companion object {
        private val PERSONAL_PROTOCOLS = setOf(
            ProxyProtocol.WIREGUARD, ProxyProtocol.AMNEZIAWG, ProxyProtocol.OPENVPN,
        )
        private const val PREFS = "yosra_proxy_profiles_v2"
        private const val KEY_PROFILES = "profiles"
        private const val KEY_SELECTED = "selected"
        private const val KEY_SELECTED_OVPN = "selected_openvpn"
        private const val KEY_SELECTED_WG = "selected_wireguard"
        private const val KEY_ACTIVE = "active"
        private const val KEY_ACTIVE_HOST = "active_host"
        private const val KEY_ACTIVE_PORT = "active_port"
        private const val KEY_MIGRATED = "legacy_migrated_v1"
        private const val KEY_PROTON_CATALOG_V2 = "proton_catalog_v2_purged"
        private const val LEGACY_PREFS = "yosra_local_configs"
    }
}
