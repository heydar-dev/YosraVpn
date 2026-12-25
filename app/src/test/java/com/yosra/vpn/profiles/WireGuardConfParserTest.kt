package com.yosra.vpn.profiles

import com.yosra.vpn.mci.MciEdge
import com.yosra.vpn.mci.MciXrayConfigBuilder
import com.yosra.vpn.settings.AdvancedSettingsData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WireGuardConfParserTest {
    // 32 zero bytes / 32 0x01 bytes, base64 — test keys only.
    private val privateKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
    private val publicKey = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="

    private val protonConf = """
        [Interface]
        # Bouncing = 5
        PrivateKey = $privateKey
        Address = 10.2.0.2/32
        DNS = 10.2.0.1
        MTU = 1280

        [Peer]
        PublicKey = $publicKey
        AllowedIPs = 0.0.0.0/0, ::/0
        Endpoint = nl-free-01.protonvpn.net:51820
        PersistentKeepalive = 25
    """.trimIndent()

    @Test
    fun parsesProtonStyleConf() {
        assertTrue(WireGuardConfParser.looksLikeConf(protonConf))
        val profile = WireGuardConfParser.parse(protonConf, nameOverride = "Proton NL")
        assertEquals(ProxyProtocol.WIREGUARD, profile.protocol)
        assertEquals("Proton NL", profile.name)
        assertEquals("nl-free-01.protonvpn.net", profile.serverHost)
        assertEquals(51820, profile.serverPort)
        assertEquals("10.2.0.2/32", profile.wgAddresses)
        assertEquals("10.2.0.1", profile.wgDns)
        assertEquals(1280, profile.wgMtu)
        assertEquals(25, profile.wgKeepalive)
        assertTrue(profile.runtimeIdentity(AdvancedSettingsData()).pinnedToOwnAddress)
    }

    @Test
    fun canonicalUriNeverContainsPrivateKey() {
        val profile = WireGuardConfParser.parse(protonConf)
        assertFalse(ProfileUriParser.canonicalUri(profile).contains(privateKey))
    }

    @Test
    fun rejectsInvalidConf() {
        val bad = listOf(
            "[Interface]\nPrivateKey = not-a-key\nAddress = 10.0.0.2/32\n[Peer]\nPublicKey = $publicKey\nEndpoint = h:51820",
            "[Interface]\nPrivateKey = $privateKey\n[Peer]\nPublicKey = $publicKey\nEndpoint = h:51820",
            "[Interface]\nPrivateKey = $privateKey\nAddress = 10.0.0.2/32\n[Peer]\nPublicKey = $publicKey",
            "[Interface]\nPrivateKey = $privateKey\nAddress = 10.0.0.2/99\n[Peer]\nPublicKey = $publicKey\nEndpoint = h:51820",
            "not a config at all",
        )
        bad.forEach { text ->
            assertTrue(runCatching { WireGuardConfParser.parse(text) }.isFailure)
        }
    }

    @Test
    fun ipv6EndpointParses() {
        val conf = protonConf.replace("nl-free-01.protonvpn.net:51820", "[2001:db8::1]:51820")
        val profile = WireGuardConfParser.parse(conf)
        assertEquals("2001:db8::1", profile.serverHost)
        assertEquals(51820, profile.serverPort)
    }

    @Test
    fun xrayConfigHasWireGuardOutbound() {
        val profile = WireGuardConfParser.parse(protonConf)
        val json = MciXrayConfigBuilder.build(
            edge = MciEdge(profile.serverHost, profile.serverPort, "direct", 1),
            settings = AdvancedSettingsData(),
            profile = profile,
            nativeTun = false,
        )
        assertTrue(json.contains("\"protocol\":\"wireguard\""))
        assertTrue(json.contains("\"endpoint\":\"nl-free-01.protonvpn.net:51820\""))
        assertTrue(json.contains("\"allowedIPs\":[\"0.0.0.0/0\",\"::/0\"]"))
        assertTrue(json.contains("\"keepAlive\":25"))
    }
}
