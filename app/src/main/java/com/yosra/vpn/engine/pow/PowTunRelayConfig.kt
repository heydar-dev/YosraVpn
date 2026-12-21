package com.yosra.vpn.engine.pow

internal object PowTunRelayConfig {
    const val MIN_MTU = 1_200
    const val MAX_MTU = 1_280
    const val DEFAULT_MTU = 1_280
    /** Ceiling for an MTU the user picks in Advanced settings. */
    const val MAX_CUSTOM_MTU = 1_400
    const val FAKE_NET = "100.64.0.0"
    const val FAKE_MASK = "255.192.0.0"
    // Isolated to PoW — does not affect TorTunRelayConfig (its own yaml is untouched).
    const val CONNECT_TIMEOUT_MS = 2_000
    // Low default (256 KiB); the user can raise it in EoW settings for
    // high-RTT paths (at ~620 ms it caps one download near 400 KB/s).
    const val TCP_BUFFER_SIZE = 262_144
    val TCP_BUFFER_CHOICES = listOf(262_144, 524_288, 1_048_576, 2_097_152, 4_194_304)

    fun tcpBufferSize(kb: Int): Int =
        TCP_BUFFER_CHOICES.minByOrNull { kotlin.math.abs(it - kb * 1_024) } ?: TCP_BUFFER_SIZE
    const val UDP_TIMEOUT_MS = 20_000
    // hev mapdns: LRU of name -> fake IP. The answer TTL is fixed at 1s inside
    // hev and is answered locally, so re-asks cost nothing; what matters is
    // that a long session never evicts a name a live connection still uses.
    // 100.64.0.0/10 has room for 4M entries; 32768 costs ~256KB of slots.
    const val MAPDNS_CACHE_SIZE = 32_768

    fun mtuForChain(preferred: Int, networkMtu: Int = 0, ceiling: Int = MAX_MTU): Int {
        val top = ceiling.coerceIn(MIN_MTU, MAX_CUSTOM_MTU)
        var mtu = preferred.coerceIn(MIN_MTU, top)
        if (networkMtu in 576..9_000) {
            mtu = minOf(mtu, networkMtu.coerceAtLeast(MIN_MTU))
        }
        return mtu.coerceIn(MIN_MTU, top)
    }

    fun yaml(
        mtu: Int,
        socksPort: Int,
        tunIpv4: String,
        mapDns: String,
        tcpBufferKb: Int = TCP_BUFFER_SIZE / 1_024,
    ): String {
        val safeMtu = mtu.coerceIn(MIN_MTU, MAX_CUSTOM_MTU)
        val safePort = socksPort.coerceIn(1_024, 65_535)
        return """
            tunnel:
              name: tun0
              mtu: $safeMtu
              ipv4: '$tunIpv4'
              icmp: 'off'
            socks5:
              port: $safePort
              address: '127.0.0.1'
              udp: 'tcp'
            mapdns:
              address: '$mapDns'
              port: 53
              network: '$FAKE_NET'
              netmask: '$FAKE_MASK'
              cache-size: $MAPDNS_CACHE_SIZE
            misc:
              log-level: warn
              connect-timeout: $CONNECT_TIMEOUT_MS
              tcp-read-write-timeout: 300000
              udp-read-write-timeout: $UDP_TIMEOUT_MS
              tcp-buffer-size: ${tcpBufferSize(tcpBufferKb)}
              task-stack-size: 262144
              max-session-count: 4096
              keepalive-timeout: 180000
        """.trimIndent() + "\n"
    }
}
