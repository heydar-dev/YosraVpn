package com.yosra.vpn.profiles

import android.content.Context
import android.os.SystemClock
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Bundled Proton OpenVPN server catalog (assets/proton-openvpn-servers.txt,
 * from the public gluetun-servers data set, MIT; no credentials bundled).
 * Every user connects with their own Proton OpenVPN username/password,
 * entered once in OpenVPN settings and stored only on this phone.
 * The config template + CA + tls-auth key are Proton's public OpenVPN
 * template (MIT, as served by account.protonvpn.com/api/vpn/config).
 */
data class ProtonServer(
    val country: String,
    val city: String,
    val name: String,
    val hostname: String,
    val ip: String,
    val tcp: Boolean,
    val udp: Boolean,
    val free: Boolean,
) {
    /** ISO code from the server name prefix (CA-FREE#7, NL#963). */
    val countryCode: String
        get() = name.substringBefore('-').substringBefore('#')
            .uppercase().takeIf { it.length == 2 } ?: ""
}

/** One tested Proton server: reachable, with the protocol that answered. */
data class ProtonProbeResult(
    val server: ProtonServer,
    val protocol: String,
    val latencyMs: Long,
)

object ProtonOpenVpnCatalog {
    @Volatile private var cache: List<ProtonServer>? = null

    fun servers(context: Context): List<ProtonServer> {
        cache?.let { return it }
        val parsed = runCatching {
            context.applicationContext.assets.open("proton-openvpn-servers.txt")
                .bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.filter { it.isNotBlank() && !it.startsWith("#") }
                        .mapNotNull { line ->
                            val p = line.split('|')
                            if (p.size < 8) {
                                null
                            } else {
                                ProtonServer(
                                    country = p[0], city = p[1], name = p[2],
                                    hostname = p[3], ip = p[4],
                                    tcp = p[5] == "1", udp = p[6] == "1",
                                    free = p[7] == "1",
                                )
                            }
                        }.toList()
                }
        }.getOrDefault(emptyList())
        cache = parsed
        return parsed
    }

    /** Persian display names for the bundled free countries. */
    fun countryNameFa(country: String): String = when (country) {
        "Canada" -> "کانادا"
        "Japan" -> "ژاپن"
        "Mexico" -> "مکزیک"
        "Netherlands" -> "هلند"
        "Norway" -> "نروژ"
        "Poland" -> "لهستان"
        "Romania" -> "رومانی"
        "Singapore" -> "سنگاپور"
        "Switzerland" -> "سوئیس"
        "United States" -> "آمریکا"
        else -> country
    }

    /**
     * Tests servers in parallel and returns the reachable ones, best first.
     * TCP is proven by a real connect to port 443; UDP cannot be proven
     * without the user's credentials, so it uses endpoint reachability
     * (ICMP, falling back to the same TCP check) like the personal ping.
     * "auto" prefers a server that answered on TCP, then UDP-reachable ones.
     * Unreachable servers are simply absent — never reported as working.
     */
    suspend fun probe(
        servers: List<ProtonServer>,
        protocol: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onResult: (server: ProtonServer, result: ProtonProbeResult?) -> Unit = { _, _ -> },
    ): List<ProtonProbeResult> = withContext(Dispatchers.IO) {
        val done = AtomicInteger(0)
        val slots = Semaphore(24)
        val results = coroutineScope {
            servers.map { server ->
                async {
                    slots.withPermit {
                        val result = runCatching { probeOne(server, protocol) }
                            .getOrElse { if (it is CancellationException) throw it else null }
                        onResult(server, result)
                        onProgress(done.incrementAndGet(), servers.size)
                        result
                    }
                }
            }.awaitAll()
        }.filterNotNull()
        results.sortedWith(
            compareBy<ProtonProbeResult> { if (it.protocol == "tcp") 0 else 1 }
                .thenBy { it.latencyMs },
        )
    }

    private fun probeOne(server: ProtonServer, protocol: String): ProtonProbeResult? {
        val host = server.hostname.ifBlank { server.ip }
        val address = runCatching { InetAddress.getByName(host) }.getOrNull()
            ?: return null
        fun tcp443(): Long? {
            val started = SystemClock.elapsedRealtime()
            return runCatching {
                Socket().use { it.connect(InetSocketAddress(address, 443), 2_500) }
                SystemClock.elapsedRealtime() - started
            }.getOrNull()
        }
        fun reachable(): Long? {
            val started = SystemClock.elapsedRealtime()
            val ok = runCatching { address.isReachable(1_500) }.getOrDefault(false)
            return if (ok) SystemClock.elapsedRealtime() - started else tcp443()
        }
        return when (protocol.lowercase()) {
            "tcp" -> tcp443()?.let { ProtonProbeResult(server, "tcp", it) }
            "udp" -> reachable()?.let { ProtonProbeResult(server, "udp", it) }
            else -> tcp443()?.let { ProtonProbeResult(server, "tcp", it) }
                ?: reachable()?.let { ProtonProbeResult(server, "udp", it) }
        }
    }

    fun profile(
        server: ProtonServer,
        protocol: String,
        username: String,
        password: String,
    ): ProxyProfile {
        val tcp = protocol.equals("tcp", ignoreCase = true)
        val config = buildString {
            appendLine("client")
            appendLine("dev tun")
            appendLine(if (tcp) "proto tcp" else "proto udp")
            // Exactly the remotes of Heydar's uploaded Proton configs,
            // canonical port first and no remote-random, so the engine
            // starts on 443/1194 instead of a random filtered port.
            if (tcp) {
                appendLine("remote ${server.ip} 443")
                appendLine("remote ${server.ip} 8443")
                appendLine("remote ${server.ip} 7770")
            } else {
                appendLine("remote ${server.ip} 1194")
                appendLine("remote ${server.ip} 51820")
                appendLine("remote ${server.ip} 80")
                appendLine("remote ${server.ip} 4569")
                appendLine("remote ${server.ip} 5060")
            }
            appendLine("resolv-retry infinite")
            appendLine("nobind")
            appendLine("cipher AES-256-GCM")
            appendLine("setenv CLIENT_CERT 0")
            appendLine("tun-mtu 1500")
            appendLine("mssfix 0")
            appendLine("persist-key")
            appendLine("persist-tun")
            appendLine("reneg-sec 0")
            appendLine("remote-cert-tls server")
            appendLine("auth-user-pass")
            appendLine("<ca>")
            appendLine(CA_CERT)
            appendLine("</ca>")
            // Proton configs use tls-crypt, not tls-auth: with tls-auth
            // the server silently ignores the handshake (60s timeout).
            appendLine("<tls-crypt>")
            appendLine(TLS_AUTH_KEY)
            appendLine("</tls-crypt>")
        }
        return OpenVpnConfParser.parse(
            config,
            id = "proton:${server.hostname}:${if (tcp) "tcp" else "udp"}",
            nameOverride = "Proton · ${server.name} · ${server.country}" +
                if (server.free) " · Free" else " · Plus",
            username = username,
            password = password,
        ).copy(country = CountryMetadata.resolve(server.countryCode, server.country))
    }

    private const val CA_CERT = """-----BEGIN CERTIFICATE-----
MIIFnTCCA4WgAwIBAgIUCI574SM3Lyh47GyNl0WAOYrqb5QwDQYJKoZIhvcNAQEL
BQAwXjELMAkGA1UEBhMCQ0gxHzAdBgNVBAoMFlByb3RvbiBUZWNobm9sb2dpZXMg
QUcxEjAQBgNVBAsMCVByb3RvblZQTjEaMBgGA1UEAwwRUHJvdG9uVlBOIFJvb3Qg
Q0EwHhcNMTkxMDE3MDgwNjQxWhcNMzkxMDEyMDgwNjQxWjBeMQswCQYDVQQGEwJD
SDEfMB0GA1UECgwWUHJvdG9uIFRlY2hub2xvZ2llcyBBRzESMBAGA1UECwwJUHJv
dG9uVlBOMRowGAYDVQQDDBFQcm90b25WUE4gUm9vdCBDQTCCAiIwDQYJKoZIhvcN
AQEBBQADggIPADCCAgoCggIBAMkUT7zMUS5C+NjQ7YoGpVFlfbN9HFgG4JiKfHB8
QxnPPRgyTi0zVOAj1ImsRilauY8Ddm5dQtd8qcApoz6oCx5cFiiSQG2uyhS/59Zl
5wqIkw1o+CgwZgeWkq04lcrxhhfPgJZRFjrYVezy/Z2Ssd18s3/FFNQ+2iV1KC2K
z8eSPr50u+l9vEKsKiNGkJTdlWjoDKZM2C15i/h8Smi+PdJlx7WMTtYoVC1Fzq0r
aCPDQl18kspu11b6d8ECPWghKcDIIKuA0r0nGqF1GvH1AmbC/xUaNrKgz9AfioZL
MP/l22tVG3KKM1ku0eYHX7NzNHgkM2JKnBBannImQQBGTAcvvUlnfF3AHx4vzx7H
ahpBz8ebThx2uv+vzu8lCVEcKjQObGwLbAONJN2enug8hwSSZQv7tz7onDQWlYh0
El5fnkrEQGbukNnSyOqTwfobvBllIPzBqdO38eZFA0YTlH9plYjIjPjGl931lFAA
3G9t0x7nxAauLXN5QVp1yoF1tzXc5kN0SFAasM9VtVEOSMaGHLKhF+IMyVX8h5Iu
IRC8u5O672r7cHS+Dtx87LjxypqNhmbf1TWyLJSoh0qYhMr+BbO7+N6zKRIZPI5b
MXc8Be2pQwbSA4ZrDvSjFC9yDXmSuZTyVo6Bqi/KCUZeaXKof68oNxVYeGowNeQd
g/znAgMBAAGjUzBRMB0GA1UdDgQWBBR44WtTuEKCaPPUltYEHZoyhJo+4TAfBgNV
HSMEGDAWgBR44WtTuEKCaPPUltYEHZoyhJo+4TAPBgNVHRMBAf8EBTADAQH/MA0G
CSqGSIb3DQEBCwUAA4ICAQBBmzCQlHxOJ6izys3TVpaze+rUkA9GejgsB2DZXIcm
4Lj/SNzQsPlZRu4S0IZV253dbE1DoWlHanw5lnXwx8iU82X7jdm/5uZOwj2NqSqT
bTn0WLAC6khEKKe5bPTf18UOcwN82Le3AnkwcNAaBO5/TzFQVgnVedXr2g6rmpp9
gdedeEl9acB7xqfYfkrmijqYMm+xeG2rXaanch3HjweMDuZdT/Ub5G6oir0Kowft
lA1ytjXRg+X+yWymTpF/zGLYfSodWWjMKhpzZtRJZ+9B0pWXUyY7SuCj5T5SMIAu
x3NQQ46wSbHRolIlwh7zD7kBgkyLe7ByLvGFKa2Vw4PuWjqYwrRbFjb2+EKAwPu6
VTWz/QQTU8oJewGFipw94Bi61zuaPvF1qZCHgYhVojRy6KcqncX2Hx9hjfVxspBZ
DrVH6uofCmd99GmVu+qizybWQTrPaubfc/a2jJIbXc2bRQjYj/qmjE3hTlmO3k7V
EP6i8CLhEl+dX75aZw9StkqjdpIApYwX6XNDqVuGzfeTXXclk4N4aDPwPFM/Yo/e
KnvlNlKbljWdMYkfx8r37aOHpchH34cv0Jb5Im+1H07ywnshXNfUhRazOpubJRHn
bjDuBwWS1/Vwp5AJ+QHsPXhJdl3qHc1szJZVJb3VyAWvG/bWApKfFuZX18tiI4N0
EA==
-----END CERTIFICATE-----"""

    private const val TLS_AUTH_KEY = """-----BEGIN OpenVPN Static key V1-----
6acef03f62675b4b1bbd03e53b187727
423cea742242106cb2916a8a4c829756
3d22c7e5cef430b1103c6f66eb1fc5b3
75a672f158e2e2e936c3faa48b035a6d
e17beaac23b5f03b10b868d53d03521d
8ba115059da777a60cbfd7b2c9c57472
78a15b8f6e68a3ef7fd583ec9f398c8b
d4735dab40cbd1e3c62a822e97489186
c30a0b48c7c38ea32ceb056d3fa5a710
e10ccc7a0ddb363b08c3d2777a3395e1
0c0b6080f56309192ab5aacd4b45f55d
a61fc77af39bd81a19218a79762c3386
2df55785075f37d8c71dc8a42097ee43
344739a0dd48d03025b0450cf1fb5e8c
aeb893d9a96d1f15519bb3c4dcb40ee3
16672ea16c012664f8a9f11255518deb
-----END OpenVPN Static key V1-----"""
}
