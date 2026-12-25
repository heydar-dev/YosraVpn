package com.yosra.vpn.profiles

import com.yosra.vpn.engine.personal.PersonalEngineSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalEnginesTest {
    private val privateKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
    private val publicKey = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="

    private val amneziaConf = """
        [Interface]
        PrivateKey = $privateKey
        Address = 10.8.1.2/32
        DNS = 1.1.1.1
        Jc = 4
        Jmin = 40
        Jmax = 70
        S1 = 15
        S2 = 23
        H1 = 123456789
        H2 = 987654321
        H3 = 555555555
        H4 = 111111111
        I1 = <b 0xc0><r 10>

        [Peer]
        PublicKey = $publicKey
        AllowedIPs = 0.0.0.0/0
        Endpoint = vpn.example.com:51820
    """.trimIndent()

    @Test
    fun amneziaParamsMakeAmneziaWgProfile() {
        val profile = WireGuardConfParser.parse(amneziaConf)
        assertEquals(ProxyProtocol.AMNEZIAWG, profile.protocol)
        assertTrue(profile.wgAmneziaParams.contains("jc=4"))
        assertTrue(profile.wgAmneziaParams.contains("s1=15"))
        assertTrue(profile.wgAmneziaParams.contains("h1=123456789"))
        assertTrue(profile.wgAmneziaParams.contains("i1=<b 0xc0><r 10>"))
        assertFalse(ProfileUriParser.canonicalUri(profile).contains(privateKey))
    }

    @Test
    fun junkDefaultsAreClientSideOnly() {
        val params = PersonalEngineSettings().junkParams()
        assertEquals(mapOf("jc" to "4", "jmin" to "40", "jmax" to "70"), params)
        assertEquals(
            emptyMap<String, String>(),
            PersonalEngineSettings(amneziaJunkEnabled = false).junkParams(),
        )
        val clamped = PersonalEngineSettings(junkCount = 999, junkMinSize = 500, junkMaxSize = 100)
            .validated()
        assertEquals(128, clamped.junkCount)
        assertTrue(clamped.junkMaxSize >= clamped.junkMinSize)
    }

    private val protonOvpn = """
        client
        dev tun
        proto udp
        remote nl-free-01.protonvpn.net 1194
        resolv-retry infinite
        nobind
        persist-key
        persist-tun
        auth-user-pass
        remote-cert-tls server
        auth SHA512
        cipher AES-256-GCM
        <ca>
        -----BEGIN CERTIFICATE-----
        MIIBszCCAVmgAwIBAgIUFAKECERTFORTESTONLY0000000000000000000000
        -----END CERTIFICATE-----
        </ca>
        <tls-auth>
        -----BEGIN OpenVPN Static key V1-----
        0123456789abcdef0123456789abcdef
        -----END OpenVPN Static key V1-----
        </tls-auth>
        key-direction 1
    """.trimIndent()

    @Test
    fun parsesProtonStyleOvpn() {
        assertTrue(OpenVpnConfParser.looksLikeOvpn(protonOvpn))
        assertTrue(OpenVpnConfParser.needsCredentials(protonOvpn))
        val profile = OpenVpnConfParser.parse(protonOvpn, username = "user1", password = "secret1")
        assertEquals(ProxyProtocol.OPENVPN, profile.protocol)
        assertEquals("nl-free-01.protonvpn.net", profile.serverHost)
        assertEquals(1194, profile.serverPort)
        assertEquals("udp", profile.network)
        val engine = OpenVpnConfParser.engineConfig(profile)
        assertTrue(engine.contains("<auth-user-pass>\nuser1\nsecret1\n</auth-user-pass>"))
        assertFalse(ProfileUriParser.canonicalUri(profile).contains("secret1"))
        assertFalse(ProfileUriParser.canonicalUri(profile).contains("FAKECERT"))
        assertTrue(engine.contains("mssfix 1240"))
        assertTrue(engine.contains("ping 10"))
        assertTrue(profile.isPersonalConfig)
        assertFalse(profile.isXrayConfig)
    }

    @Test
    fun protonCatalogProfileParses() {
        val server = ProtonServer(
            country = "Netherlands", city = "Amsterdam", name = "NL-FREE#1",
            hostname = "node-nl-01.protonvpn.net", ip = "1.2.3.4",
            tcp = true, udp = true, free = true,
        )
        val profile = ProtonOpenVpnCatalog.profile(server, "udp", "user1", "secret1")
        assertEquals(ProxyProtocol.OPENVPN, profile.protocol)
        assertEquals("1.2.3.4", profile.serverHost)
        assertTrue(profile.name.contains("Free"))
        assertFalse(ProfileUriParser.canonicalUri(profile).contains("secret1"))
    }

    @Test
    fun tcpRemoteAndCredentialRequirement() {
        val tcp = protonOvpn.replace("proto udp", "proto tcp").replace("1194", "443")
        val profile = OpenVpnConfParser.parse(tcp, username = "u", password = "p")
        assertEquals("tcp", profile.network)
        assertEquals(443, profile.serverPort)
        var failed = false
        try {
            OpenVpnConfParser.parse(protonOvpn)
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
    }
}
