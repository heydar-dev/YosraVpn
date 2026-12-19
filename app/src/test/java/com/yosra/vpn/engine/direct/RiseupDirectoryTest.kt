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

    @Test fun legacyProviderCountriesAreNeutralisedInDirectButKeptForEowMigration() {
        // Riseup/VPN Gate/Psiphon exits live in EoW now: Direct neutralises
        // the provider and carrier flags and never requests a country, while
        // each provider's country stays normalised for the EoW migration.
        val settings = DirectEngineSettings.DEFAULT.copy(openRung = true, exitProvider = DirectExitProvider.RISEUP, riseupCountry = "FR",
            exitCountryCode = "fi", gateCountry = "jp", wireGuardOverDirect = true).validated()
        assertFalse(settings.wireGuardOverDirect)
        assertFalse(settings.openRung)
        assertEquals(DirectExitProvider.AUTOMATIC, settings.exitProvider)
        assertEquals("", settings.requestedCountry)
        assertEquals("fr", settings.riseupCountry)
        assertEquals("jp", settings.gateCountry)
        assertEquals("fi", settings.exitCountryCode)
        for (provider in DirectExitProvider.entries) {
            val copy = settings.copy(exitProvider = provider, wireGuardOverDirect = true).validated()
            assertEquals(provider.name, DirectExitProvider.AUTOMATIC, copy.exitProvider)
            assertFalse(copy.wireGuardOverDirect)
            assertEquals("", copy.requestedCountry)
        }
    }
}
