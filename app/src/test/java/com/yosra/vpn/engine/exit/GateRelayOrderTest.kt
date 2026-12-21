// YosraVpn EoW exit
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine.exit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GateRelayOrderTest {
    @Test fun relayRepairPrefersAnAlternativeEvenIfFailedRelayWasRemembered() {
        val rows = (1..4).map { GateRelay("192.0.2.$it", 443, "FR", 0, "") }
        assertEquals(rows.drop(1), orderExitRelays(rows, rows.first().id, rows.first().id).take(3))
        assertEquals(rows.last(), orderExitRelays(rows, null, rows.last().id).first())
        assertEquals(rows.take(1), orderExitRelays(rows.take(1), rows.first().id, null))
    }

    @Test fun ukAliasAndCaseMatchGbRelayStrictly() {
        val rows = listOf(
            GateRelay("192.0.2.1", 443, "gb", 10, ""),
            GateRelay("192.0.2.2", 443, "jp", 99, ""),
        )
        assertEquals("gb", normalizeGateCountry(" UK "))
        assertEquals(listOf(rows.first()), gateRowsForCountry(rows, "uk"))
        assertEquals(listOf(rows.first()), gateRowsForCountry(rows, "GB"))
        assertEquals(rows, gateRowsForCountry(rows, ""))
        assertTrue(gateRowsForCountry(rows, "de").isEmpty())
        assertEquals(listOf(rows.first()), filterGateRelays(rows, "uk", "VPN Gate"))
        try {
            filterGateRelays(rows, "de", "VPN Gate")
            fail("strict country must not fall back to another country")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("DE"))
        }
    }

    @Test fun liveCountriesReplaceSeedInsteadOfUnioning() {
        val live = setOf("hk", "hr", "jp", "kr", "ru", "th", "us", "vn")
        val seed = listOf("in", "jp", "kr", "ro", "ru", "th", "us", "vn")
        assertEquals(live.sorted(), gateCountryList(live, seed))
        assertEquals(seed.sorted(), gateCountryList(emptySet(), seed))
    }

    @Test fun noRelayMessageNamesTheCheckedSourceAndStrictness() {
        val message = gateNoRelayMessage(
            "gb",
            "live directory refreshed through the WARP carrier lists 85 TCP relay(s) and none in the requested country",
        )
        assertTrue(message.contains("No current VPN Gate TCP relay for gb"))
        assertTrue(message.contains("live directory refreshed"))
        assertTrue(message.contains("not connecting via another country"))
    }

    private fun directoryRow(
        ip: String,
        country: String,
        proto: String,
        remoteHost: String = ip,
        port: Int = 443,
    ): String {
        fun pem(kind: String) =
            "<$kind>\n-----BEGIN ${if (kind == "key") "PRIVATE KEY" else "CERTIFICATE"}-----\n" +
            "QUJD\n-----END ${if (kind == "key") "PRIVATE KEY" else "CERTIFICATE"}-----\n</$kind>"
        val config = "client\ndev tun\nproto $proto\nremote $remoteHost $port\n" +
            pem("ca") + "\n" + pem("cert") + "\n" + pem("key") + "\n"
        val encoded = java.util.Base64.getEncoder().encodeToString(config.toByteArray())
        return "host,$ip,1234,10,1000,Country,$country,1,1,1,1,2weeks,op,,$encoded"
    }

    @Test fun parseAcceptsGbTcpVariantsAndHostnameRemote() {
        val rows = GateDirectory.parse(
            listOf(
                directoryRow("203.0.113.7", "GB", "tcp"),
                directoryRow("203.0.113.8", "gb", "tcp4-client", remoteHost = "vpn8.opengw.net", port = 995),
                directoryRow("203.0.113.9", "GB", "TCP-CLIENT"),
                directoryRow("203.0.113.10", "GB", "udp"),
                directoryRow("203.0.113.11", "JP", "tcp"),
            ).joinToString("\n").toByteArray(),
        )
        // UDP stays out (carrier SOCKS is TCP-only); every GB TCP row is
        // usable and the profile dials the directory IP, not the name.
        assertEquals(listOf("203.0.113.7:443", "203.0.113.8:995", "203.0.113.9:443"),
            gateRowsForCountry(rows, "uk").map { it.id })
        assertTrue(rows.single { it.port == 995 }.config.contains("remote 203.0.113.8 995"))
    }
}
