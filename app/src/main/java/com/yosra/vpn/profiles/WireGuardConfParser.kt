package com.yosra.vpn.profiles

import java.util.Base64
import java.util.UUID

/** Parses a personal WireGuard `.conf` (e.g. Proton free) into a [ProxyProfile].
 *  The private key stays on the device: it is never logged or shown in steps. */
object WireGuardConfParser {

    fun looksLikeConf(text: String): Boolean =
        text.lineSequence().any { it.trim().equals("[Interface]", ignoreCase = true) } &&
            text.lineSequence().any { it.trim().equals("[Peer]", ignoreCase = true) }

    fun parse(text: String, id: String = "wg:${UUID.randomUUID()}", nameOverride: String? = null): ProxyProfile {
        var section = ""
        val iface = linkedMapOf<String, String>()
        val peer = linkedMapOf<String, String>()
        var peerCount = 0
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.substringBefore('#').substringBefore(';').trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.trim('[', ']').trim().lowercase()
                if (section == "peer") peerCount++
                return@forEach
            }
            val eq = line.indexOf('=')
            require(eq > 0) { "Invalid WireGuard line: ${line.take(40)}" }
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            when (section) {
                "interface" -> iface[key] = value
                "peer" -> if (peerCount <= 1) peer[key] = value
            }
        }
        require(iface.isNotEmpty()) { "Missing [Interface] section" }
        require(peer.isNotEmpty()) { "Missing [Peer] section" }
        require(peerCount == 1) { "Only one [Peer] is supported" }

        val privateKey = iface["privatekey"].orEmpty()
        requireKey(privateKey, "PrivateKey")
        val publicKey = peer["publickey"].orEmpty()
        requireKey(publicKey, "PublicKey")
        val preshared = peer["presharedkey"].orEmpty()
        if (preshared.isNotBlank()) requireKey(preshared, "PresharedKey")

        val addresses = splitList(iface["address"].orEmpty())
        require(addresses.isNotEmpty()) { "Interface Address is missing" }
        addresses.forEach { requireCidr(it, "Address") }

        val endpoint = peer["endpoint"].orEmpty()
        val (host, port) = parseEndpoint(endpoint)

        val allowedIps = splitList(peer["allowedips"].orEmpty()).ifEmpty { listOf("0.0.0.0/0", "::/0") }
        allowedIps.forEach { requireCidr(it, "AllowedIPs") }

        val dns = splitList(iface["dns"].orEmpty())
        val mtu = iface["mtu"]?.toIntOrNull()?.also {
            require(it in 576..9000) { "MTU out of range" }
        } ?: 1280
        val keepalive = peer["persistentkeepalive"]?.toIntOrNull()?.also {
            require(it in 0..3600) { "PersistentKeepalive out of range" }
        } ?: 25

        // AmneziaWG obfuscation params live in [Interface] (AWG 1.5/2.0).
        val amneziaKeys = listOf(
            "jc", "jmin", "jmax", "s1", "s2", "h1", "h2", "h3", "h4",
            "i1", "i2", "i3", "i4", "i5", "j1", "j2", "j3", "itime",
        )
        val amnezia = amneziaKeys.mapNotNull { key ->
            iface[key]?.trim()?.takeIf { it.isNotEmpty() }?.let { value ->
                if (key.startsWith("i") && key != "itime" || key.startsWith("j") && key.length == 2 && key != "jc") {
                    // I1-I5 / J1-J3 are packet-shape strings, kept verbatim.
                    require(value.length <= 1024) { "Amnezia $key is too long" }
                } else {
                    val number = value.toLongOrNull()
                    require(number != null && number in 0..4_294_967_295L) {
                        "Amnezia $key must be a number"
                    }
                }
                "$key=$value"
            }
        }
        val isAmnezia = amnezia.isNotEmpty()
        val name = nameOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (isAmnezia) "AmneziaWG · $host" else "WireGuard · $host"
        return ProxyProfile(
            id = id,
            name = name,
            protocol = if (isAmnezia) ProxyProtocol.AMNEZIAWG else ProxyProtocol.WIREGUARD,
            credential = privateKey,
            serverHost = host,
            serverPort = port,
            network = "udp",
            security = "none",
            sni = "",
            host = host,
            path = "",
            alpn = "",
            fingerprint = "",
            wgPeerPublicKey = publicKey,
            wgPresharedKey = preshared,
            wgAddresses = addresses.joinToString(","),
            wgDns = dns.joinToString(","),
            wgMtu = mtu,
            wgAllowedIps = allowedIps.joinToString(","),
            wgKeepalive = keepalive,
            wgAmneziaParams = amnezia.joinToString(";"),
        )
    }

    private fun splitList(value: String): List<String> =
        value.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun requireKey(value: String, label: String) {
        require(value.isNotBlank()) { "$label is missing" }
        val decoded = runCatching { Base64.getDecoder().decode(value) }.getOrNull()
        require(decoded != null && decoded.size == 32) { "$label is not a valid WireGuard key" }
    }

    private fun requireCidr(value: String, label: String) {
        val parts = value.split('/')
        require(parts.size == 2) { "$label entry is not CIDR: $value" }
        val prefix = parts[1].toIntOrNull()
        val max = if (':' in parts[0]) 128 else 32
        require(prefix != null && prefix in 0..max && parts[0].isNotBlank()) {
            "$label entry is invalid: $value"
        }
    }

    private fun parseEndpoint(endpoint: String): Pair<String, Int> {
        require(endpoint.isNotBlank()) { "Peer Endpoint is missing" }
        val host: String
        val portText: String
        if (endpoint.startsWith("[")) {
            val close = endpoint.indexOf(']')
            require(close > 1 && endpoint.getOrNull(close + 1) == ':') { "Endpoint is invalid" }
            host = endpoint.substring(1, close)
            portText = endpoint.substring(close + 2)
        } else {
            val colon = endpoint.lastIndexOf(':')
            require(colon > 0) { "Endpoint must be host:port" }
            host = endpoint.substring(0, colon)
            portText = endpoint.substring(colon + 1)
        }
        val port = portText.toIntOrNull()
        require(host.isNotBlank() && port != null && port in 1..65535) { "Endpoint is invalid" }
        return host to port
    }
}
