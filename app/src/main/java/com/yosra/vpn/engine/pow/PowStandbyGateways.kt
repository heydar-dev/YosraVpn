package com.yosra.vpn.engine.pow

/** Distinct standby gateway pins: scan candidates first, then the
 *  MASQUE gateway addresses already observed answering in device
 *  logs (162.159.198.1/.2 and 162.159.199.1/.2). A pin is only a
 *  candidate: the core still handshakes and the app still proves
 *  data before a standby counts ready. */
object PowStandbyGateways {
    private val KNOWN_IPS = listOf(
        "162.159.198.1", "162.159.198.2",
        "162.159.199.1", "162.159.199.2",
    )
    private val KNOWN_PORTS = listOf(4443, 8443, 8095, 4500, 443)

    fun ipOf(gateway: String): String =
        gateway.substringBeforeLast(':').removeSurrounding("[", "]")

    /** Ordered pins whose IP is not in [usedIps] and not already tried. */
    fun distinctPins(
        candidates: List<String>,
        usedIps: Set<String>,
        triedGateways: Set<String>,
        mainGateway: String?,
    ): List<String> {
        val out = mutableListOf<String>()
        val seenIps = usedIps.toMutableSet()
        fun offer(gateway: String) {
            val ip = ipOf(gateway)
            if (ip.isBlank() || ip in seenIps || gateway in triedGateways) return
            if (out.any { ipOf(it) == ip }) return
            out += gateway
        }
        candidates.forEach(::offer)
        // Known answering gateway IPs, main port first.
        val mainPort = mainGateway?.substringAfterLast(':')?.toIntOrNull()
        val ports = (listOfNotNull(mainPort) + KNOWN_PORTS).distinct()
        for (ip in KNOWN_IPS) {
            if (ip in seenIps) continue
            for (port in ports) offer("$ip:$port")
        }
        return out
    }
}
