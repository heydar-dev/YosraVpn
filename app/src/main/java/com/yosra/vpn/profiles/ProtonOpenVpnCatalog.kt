package com.yosra.vpn.profiles

import android.content.Context

/**
 * Bundled Proton OpenVPN server catalog (assets/proton-openvpn-servers.txt,
 * from the public gluetun-servers data set, MIT; no credentials bundled).
 * Every user connects with their own Proton OpenVPN username/password,
 * entered once in OpenVPN settings and stored only on this phone.
 * The config template + CA + tls-crypt key are Proton's public OpenVPN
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
     * Ordered connect candidates for a chosen country (blank = Auto, all
     * countries). No pre-test: the connection itself tries each server
     * with a real OpenVPN handshake, in this order, first working wins.
     * Servers with a known IP from an uploaded official config go first;
     * Auto interleaves countries so one dead country cannot block it.
     */
    fun candidates(
        context: Context,
        country: String,
        freeOnly: Boolean,
        protocol: String,
        preferredHostname: String = "",
        preferredProtocol: String = "",
    ): List<Pair<ProtonServer, String>> {
        // Known entry IPs only: the hostname pattern has no public A
        // record, so hostname-only entries can never connect.
        val pool = servers(context).filter {
            it.ip != it.hostname &&
                (!freeOnly || it.free) && (country.isBlank() || it.country == country)
        }
        fun knownIp(server: ProtonServer) = server.ip != server.hostname
        val ordered = if (country.isBlank()) {
            pool.groupBy { it.country }.values
                .map { group -> group.sortedByDescending { knownIp(it) } }
                .let { groups ->
                    buildList {
                        var index = 0
                        while (groups.any { index < it.size }) {
                            groups.forEach { if (index < it.size) add(it[index]) }
                            index++
                        }
                    }
                }
        } else {
            pool.sortedByDescending { knownIp(it) }
        }
        val preferredFirst = ordered.sortedByDescending {
            it.hostname == preferredHostname
        }
        val protocols = when (protocol.lowercase()) {
            "tcp" -> listOf("tcp")
            "udp" -> listOf("udp")
            else -> listOf("tcp", "udp")
        }
        // Auto: every server on TCP 443 first, then UDP 1194. The last
        // working server+protocol pair is always the very first try.
        val orderedPairs = protocols.flatMap { proto ->
            preferredFirst.filter { if (proto == "tcp") it.tcp else it.udp }
                .map { it to proto }
        }
        val remembered = orderedPairs.firstOrNull {
            it.first.hostname == preferredHostname &&
                it.second == preferredProtocol.lowercase()
        }
        return if (remembered == null) orderedPairs
        else listOf(remembered) + orderedPairs.filter { it != remembered }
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
            // One canonical remote only (TCP 443 / UDP 1194), exactly
            // like the uploaded configs minus remote-random and the
            // extra ports: a stored old profile once started on UDP 80
            // and timed out. No port 80, no random choice.
            appendLine("remote ${server.ip} ${if (tcp) 443 else 1194}")
            appendLine("resolv-retry infinite")
            appendLine("nobind")
            appendLine("cipher AES-256-GCM")
            appendLine("setenv CLIENT_CERT 0")
            appendLine("tun-mtu 1500")
            // mssfix matches the real 1280 TUN clamp (mssfix 0 derived
            // from tun-mtu 1500 let oversized TCP segments blackhole).
            appendLine("mssfix 1240")
            appendLine("persist-key")
            appendLine("persist-tun")
            appendLine("reneg-sec 0")
            // Keepalive like ics-openvpn/OpenVPN Connect defaults:
            // detect a dead peer and restart instead of hanging.
            appendLine("ping 10")
            appendLine("ping-restart 60")
            // OS socket-buffer autotuning (0 = default), no fixed cap.
            appendLine("sndbuf 0")
            appendLine("rcvbuf 0")
            if (tcp) appendLine("tcp-nodelay")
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

    /** Raw 256-byte tls-crypt static key, for the parallel handshake
     *  probe (same public Proton template key as in the config). */
    fun tlsCryptKeyBytes(): ByteArray =
        TLS_AUTH_KEY.lines()
            .filter { it.length == 32 && it.all { c -> c.isDigit() || c in 'a'..'f' } }
            .joinToString("")
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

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
