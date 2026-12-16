package com.yosra.vpn.engine.tor

/**
 * Generic Tor bridge model covering every pluggable transport YosraVpn knows
 * how to parse, rank and (when its plugin binary is bundled) launch.
 *
 * webtunnel is served by the bundled libwebtunnel.so; obfs4, snowflake and
 * meek_lite are served by lyrebird (liblyrebird.so) and conjure by its own
 * client (libconjure.so). Both are built in CI from pinned official sources
 * (scripts/build-pluggable-transports.sh); when a binary is absent its
 * bridges stay in the catalog and are skipped at launch.
 */
enum class TorTransport(val id: String, val pluginBinary: String) {
    WEBTUNNEL("webtunnel", "libwebtunnel.so"),
    OBFS4("obfs4", "liblyrebird.so"),
    SNOWFLAKE("snowflake", "liblyrebird.so"),
    MEEK_LITE("meek_lite", "liblyrebird.so"),
    CONJURE("conjure", "libconjure.so"),
    ;

    companion object {
        fun fromId(id: String): TorTransport? = when (id.lowercase()) {
            "webtunnel" -> WEBTUNNEL
            "obfs4" -> OBFS4
            "snowflake" -> SNOWFLAKE
            // Tor Browser / Moat also spell it "meek" in some lists.
            "meek_lite", "meek" -> MEEK_LITE
            "conjure" -> CONJURE
            else -> null
        }

        /** Transports requested from Moat / accepted from every bridge source. */
        val ALL_IDS: List<String> = entries.map { it.id }
    }
}

data class TorBridge(
    val raw: String,
    val transport: TorTransport,
    val address: String,
    val port: Int,
    val fingerprint: String = "",
    /** url= parameter when present (webtunnel / meek_lite), else "". */
    val url: String = "",
) {
    val endpoint: String get() = "$address:$port"

    /** Stable identity for scoring/dedupe: transport + url host or endpoint. */
    val identity: String
        get() = transport.id + "|" + when {
            url.isNotBlank() -> runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: url.lowercase()
            fingerprint.isNotBlank() -> fingerprint.uppercase()
            else -> endpoint.lowercase()
        }

    /** Short label for logs / UI. */
    val label: String
        get() = transport.id + ":" + when {
            url.isNotBlank() -> runCatching { java.net.URI(url).host }.getOrNull() ?: endpoint
            else -> endpoint
        }

    fun torrcLine(): String =
        if (transport == TorTransport.WEBTUNNEL) {
            "Bridge ${WebTunnelBridgeParser.ipv4PlaceholderLine(raw.removePrefix("Bridge ").trim())}"
        } else {
            "Bridge ${raw.removePrefix("Bridge ").trim()}"
        }

    /** The WebTunnel view of this bridge, or null for other transports. */
    fun webTunnelOrNull(): WebTunnelBridge? =
        if (transport == TorTransport.WEBTUNNEL) {
            WebTunnelBridge(raw = raw, address = address, port = port, url = url)
        } else {
            null
        }
}

object TorBridgeParser {
    fun parseAll(raw: String): List<TorBridge> =
        raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull(::parseLine)
            .toList()

    fun parseLine(raw: String): TorBridge? {
        val line = raw.trim().removePrefix("Bridge ").trim()
        if (line.isEmpty() || line.startsWith("#")) return null
        val parts = line.split(Regex("\\s+"))
        if (parts.size < 2) return null
        val transport = TorTransport.fromId(parts[0]) ?: return null
        if (transport == TorTransport.WEBTUNNEL) {
            // Keep the stricter existing WebTunnel validation (url= required).
            return WebTunnelBridgeParser.parseLine(line)?.toTorBridge()
        }
        val endpoint = parts[1]
        val host = endpoint.substringBeforeLast(':').trim().trim('[', ']')
        val port = endpoint.substringAfterLast(':').toIntOrNull() ?: return null
        if (host.isBlank() || port !in 1..65_535) return null
        val fingerprint = parts.drop(2).firstOrNull { token ->
            token.length == 40 && token.all { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' }
        }?.uppercase().orEmpty()
        val url = parts.drop(2)
            .firstOrNull { it.startsWith("url=", ignoreCase = true) }
            ?.substringAfter('=')
            .orEmpty()
        // obfs4 without cert= can never connect; meek_lite needs its url=.
        if (transport == TorTransport.OBFS4 &&
            parts.none { it.startsWith("cert=", ignoreCase = true) }
        ) {
            return null
        }
        if (transport == TorTransport.MEEK_LITE && url.isBlank()) return null
        // Normalize the transport spelling (meek -> meek_lite) in the raw line.
        val normalized = transport.id + line.substring(parts[0].length)
        return TorBridge(
            raw = normalized,
            transport = transport,
            address = host,
            port = port,
            fingerprint = fingerprint,
            url = url,
        )
    }
}

/** Which transports can actually launch with the plugin binaries present. */
object TorBridgePlugins {
    fun availableTransports(presentBinaries: Set<String>): Set<TorTransport> =
        TorTransport.entries.filter { it.pluginBinary in presentBinaries }.toSet()

    fun partition(
        bridges: List<TorBridge>,
        presentBinaries: Set<String>,
    ): Pair<List<TorBridge>, List<TorBridge>> {
        val available = availableTransports(presentBinaries)
        return bridges.partition { it.transport in available }
    }
}

/**
 * User bridge-transport choice (settings): "auto" uses every transport whose
 * plugin binary is present, ranked; a specific transport id restricts connect
 * to that transport only (still ranked within it). When the chosen transport
 * has no usable bridge (e.g. lyrebird not bundled yet), selection falls back
 * to automatic instead of failing, and reports [Result.fellBackToAuto].
 */
object TorBridgeTransportSelection {
    const val AUTO = "auto"

    /** All valid setting values: auto + every transport id. */
    val CHOICES: Set<String> = setOf(AUTO) + TorTransport.ALL_IDS

    /** Normalize a stored/user value; unknown or blank becomes [AUTO]. */
    fun normalize(value: String): String {
        val v = value.trim().lowercase()
        if (v == AUTO || v.isEmpty()) return AUTO
        return TorTransport.fromId(v)?.id ?: AUTO
    }

    data class Result(
        val bridges: List<TorBridge>,
        /** Transport the user asked for, or null for automatic. */
        val requested: TorTransport?,
        /** True when a specific transport was requested but none was usable. */
        val fellBackToAuto: Boolean,
        /** Bridges dropped because their plugin binary is absent. */
        val skippedNoPlugin: List<TorBridge>,
    )

    fun select(
        ranked: List<TorBridge>,
        presentBinaries: Set<String>,
        choice: String,
    ): Result {
        val (launchable, skipped) = TorBridgePlugins.partition(ranked, presentBinaries)
        val requested = TorTransport.fromId(normalize(choice))
        if (requested == null) {
            return Result(launchable, null, fellBackToAuto = false, skippedNoPlugin = skipped)
        }
        val only = launchable.filter { it.transport == requested }
        return if (only.isNotEmpty()) {
            Result(only, requested, fellBackToAuto = false, skippedNoPlugin = skipped)
        } else {
            Result(launchable, requested, fellBackToAuto = true, skippedNoPlugin = skipped)
        }
    }
}
