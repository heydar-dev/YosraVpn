// YosraVpn Direct Core
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine.direct

import org.junit.Assert.*
import org.junit.Test

class RiseupDirectoryTest {
    private fun directory(ip: String = "1.1.1.1", host: String = "vpn01.riseup.net", transport: String = "openvpn") = """
        {"locations":{"Paris":{"country_code":"FR"}},"openvpn_configuration":{
        "auth":"SHA512","data-ciphers":"AES-256-GCM","tls-cipher":"TLS-ECDHE-ECDSA-WITH-AES-256-GCM-SHA384","tls-version-min":"1.2"},
        "gateways":[{"host":"$host","ip_address":"$ip","location":"Paris","capabilities":{"transport":[
        {"type":"$transport","ports":["1194","80","0"],"protocols":["tcp"]},
        {"type":"openvpn","ports":["444"],"protocols":["udp"]}]}}]}"""

    @Test fun onlyPublishedTcpPortsAndGatewayIdentityAreUsed() {
        val rows = RiseupDirectory.parse(directory())
        assertEquals(listOf(1194, 80), rows.map { it.port })
        assertTrue(rows.all { it.country == "fr" && it.serverName == "vpn01" && it.config.isEmpty() })
    }

    @Test fun invalidTargetsAndUnsupportedCryptoFailClosed() {
        for (data in listOf(directory("10.0.0.1"), directory(host = "evil.example"), directory(transport = "obfs4"),
            directory().replace("AES-256-GCM\"", "AES-128-CBC\""))) {
            assertTrue(runCatching { RiseupDirectory.parse(data) }.isFailure)
        }
    }

    @Test fun countriesAreIndependentAcrossProviders() {
        val settings = DirectEngineSettings.DEFAULT.copy(openRung = false, exitProvider = DirectExitProvider.RISEUP, riseupCountry = "FR",
            exitCountryCode = "fi", gateCountry = "jp", wireGuardOverDirect = false).validated()
        assertEquals("fr", settings.requestedCountry)
        assertTrue(settings.wireGuardOverDirect)
        assertEquals("jp", settings.copy(exitProvider = DirectExitProvider.VPN_GATE).requestedCountry)
        assertEquals("fi", settings.copy(exitProvider = DirectExitProvider.PSIPHON).requestedCountry)
        assertEquals("", settings.copy(exitProvider = DirectExitProvider.AUTOMATIC).requestedCountry)
    }
}
