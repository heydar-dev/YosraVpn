package com.yosra.vpn.profiles

import java.util.UUID

/** Parses a personal OpenVPN `.ovpn` (e.g. Proton free) into a [ProxyProfile].
 *  The full config text and credentials stay on the device: never logged,
 *  never shown in steps, never exported in the canonical URI. */
object OpenVpnConfParser {

    fun looksLikeOvpn(text: String): Boolean {
        val lines = text.lineSequence().map { it.trim().lowercase() }.toList()
        val hasRemote = lines.any { it.startsWith("remote ") }
        val hasClient = lines.any { it == "client" || it.startsWith("dev ") || it.startsWith("dev-type ") }
        return hasRemote && hasClient
    }

    fun parse(
        text: String,
        id: String = "ovpn:${UUID.randomUUID()}",
        nameOverride: String? = null,
        username: String = "",
        password: String = "",
    ): ProxyProfile {
        require(text.isNotBlank()) { "OpenVPN config is empty" }
        require(text.length <= 512_000) { "OpenVPN config is too large" }
        var remoteHost = ""
        var remotePort = 1194
        var proto = "udp"
        var hasCa = false
        var authUserPass = false
        var inInline = false
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("<") && line.endsWith(">") && !line.startsWith("</")) {
                if (line.equals("<ca>", true)) hasCa = true
                if (line.equals("<auth-user-pass>", true)) authUserPass = true
                inInline = true
                return@forEach
            }
            if (line.startsWith("</")) {
                inInline = false
                return@forEach
            }
            if (inInline || line.isEmpty() || line.startsWith("#") || line.startsWith(";")) return@forEach
            val parts = line.split(Regex("\\s+"))
            when (parts[0].lowercase()) {
                "remote" -> if (remoteHost.isEmpty() && parts.size >= 2) {
                    remoteHost = parts[1]
                    remotePort = parts.getOrNull(2)?.toIntOrNull() ?: remotePort
                    parts.getOrNull(3)?.let { proto = normalizeProto(it) }
                }
                "proto" -> parts.getOrNull(1)?.let { proto = normalizeProto(it) }
                "port" -> parts.getOrNull(1)?.toIntOrNull()?.let { remotePort = it }
                "ca" -> hasCa = true
                "auth-user-pass" -> authUserPass = true
            }
        }
        require(remoteHost.isNotBlank()) { "OpenVPN config has no remote server" }
        require(remotePort in 1..65535) { "OpenVPN remote port is invalid" }
        require(hasCa) { "OpenVPN config has no CA certificate" }
        val name = nameOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: "OpenVPN · $remoteHost"
        return ProxyProfile(
            id = id,
            name = name,
            protocol = ProxyProtocol.OPENVPN,
            credential = "",
            serverHost = remoteHost,
            serverPort = remotePort,
            network = proto,
            security = "tls",
            sni = "",
            host = remoteHost,
            path = "",
            alpn = "",
            fingerprint = "",
            ovpnConfig = text,
            ovpnUsername = username,
            ovpnPassword = password,
        ).also {
            require(!authUserPass || username.isNotBlank() || hasInlineCredentials(text)) {
                "OpenVPN username and password are required"
            }
        }
    }

    fun hasInlineCredentials(text: String): Boolean {
        var inBlock = false
        var lines = 0
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.equals("<auth-user-pass>", true) -> inBlock = true
                line.equals("</auth-user-pass>", true) -> return lines >= 2
                inBlock && line.isNotEmpty() -> lines++
            }
        }
        return false
    }

    fun needsCredentials(text: String): Boolean =
        text.lineSequence().any {
            val line = it.trim().lowercase()
            line == "auth-user-pass" || line.startsWith("auth-user-pass ")
        } && !hasInlineCredentials(text)

    /** Config text handed to the engine: credentials inlined, never logged. */
    fun engineConfig(profile: ProxyProfile): String {
        val tuned = tuneConfig(profile.ovpnConfig)
        if (profile.ovpnUsername.isBlank()) return tuned
        val block = "<auth-user-pass>\n${profile.ovpnUsername}\n${profile.ovpnPassword}\n</auth-user-pass>"
        return if (hasInlineCredentials(tuned)) {
            tuned.replace(
                Regex("(?is)<auth-user-pass>.*?</auth-user-pass>"), block,
            )
        } else {
            tuned.lineSequence().joinToString("\n") { line ->
                if (line.trim().lowercase().startsWith("auth-user-pass")) block else line
            }
        }
    }

    /**
     * Anti-stall tuning appended only when the config does not set it:
     * mssfix keeps TCP segments inside the clamped 1280 TUN MTU on
     * cellular paths, ping/ping-restart keep the NAT mapping alive and
     * restart a dead session instead of silently stalling.
     */
    private fun tuneConfig(text: String): String {
        val directives = text.lineSequence()
            .map { it.trim().lowercase().substringBefore(' ') }
            .toSet()
        val extra = buildList {
            if ("mssfix" !in directives) add("mssfix 1240")
            if ("ping" !in directives && "keepalive" !in directives) {
                add("ping 10")
                add("ping-restart 60")
            }
            if ("persist-tun" !in directives) add("persist-tun")
            if ("persist-key" !in directives) add("persist-key")
        }
        return if (extra.isEmpty()) text else text.trimEnd() + "\n" + extra.joinToString("\n") + "\n"
    }

    private fun normalizeProto(raw: String): String = when {
        raw.startsWith("tcp", true) -> "tcp"
        else -> "udp"
    }
}
