// YosraVpn Direct Core
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine.direct

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DirectPolicyTest {
    @Test fun firstPayloadCancelsAnUnfinishedProbe() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var closed = false
        val result = firstVerified(listOf(0, 1, 2), 0, { it == 2 }) { candidate ->
            when (candidate) {
                0 -> try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally { closed = true }
                else -> { started.await(); candidate }
            }
        }
        assertEquals(2, result)
        assertTrue(closed)
        assertFalse(firstVerified(listOf(0, 1), 0, { it }) { false })
    }

    @Test fun currentNetworkTrafficAndFailuresControlProbing() {
        val health = DirectHealth()
        assertEquals(DirectCheck.FULL, health.plan(0, "wifi", 0L to 0L, true))
        health.checked(1_000, DirectCheck.FULL, true, 0L to 0L)
        assertEquals(DirectCheck.PASSIVE, health.plan(40_000, "wifi", 0L to 0L, true))
        assertEquals(DirectCheck.LIGHT, health.plan(41_000, "wifi", 700L to 0L, true))
        assertEquals(DirectCheck.RECEIVING, health.plan(91_000, "wifi", 900L to 20_000L, true))
        assertEquals(DirectCheck.RECEIVING, health.plan(93_000, "wifi", 900L to 40_000L, true))
        assertEquals(DirectCheck.RECEIVING, health.plan(301_000, "wifi", 1200L to 80_000L, false))
        assertEquals(DirectCheck.FULL, health.plan(302_000, "cell", 0L to 0L, false))
        health.checked(302_000, DirectCheck.FULL, false, 0L to 0L)
        assertEquals(DirectCheck.FULL, health.plan(303_000, "cell", 800L to 30_000L, false))
    }

    @Test fun slowTransferAfterFailedProbeCountsOnlyNewBytes() {
        val health = DirectHealth()
        health.plan(0, "wifi", 0L to 0L, false)
        health.checked(100, DirectCheck.FULL, true, 0L to 100L)
        health.checked(200, DirectCheck.FULL, false, 0L to 5000L)
        assertEquals(DirectCheck.FULL, health.plan(300, "wifi", 0L to 5000L, false))
        assertEquals(DirectCheck.RECEIVING, health.plan(400, "wifi", 0L to 6100L, false))
    }

    @Test fun layerRepairUsesEndToEndPayloadAndIsolatesBrokenExit() {
        assertEquals(FailedLayer.HEALTHY, failedDirectLayer(false, false, true, true))
        assertEquals(FailedLayer.EXIT, failedDirectLayer(true, false, false, true))
        assertEquals(FailedLayer.CARRIER, failedDirectLayer(false, false, false, true))
        assertEquals(FailedLayer.XRAY, failedDirectLayer(false, true, false, true))
        assertEquals(FailedLayer.DNS, failedDirectLayer(true, true, true, false))
    }

    @Test fun relayRepairPrefersAnAlternativeEvenIfFailedRelayWasRemembered() {
        val rows = (1..4).map { GateRelay("192.0.2.$it", 443, "FR", 0, "") }
        assertEquals(rows.drop(1), orderExitRelays(rows, rows.first().id, rows.first().id).take(3))
        assertEquals(rows.last(), orderExitRelays(rows, null, rows.last().id).first())
        assertEquals(rows.take(1), orderExitRelays(rows.take(1), rows.first().id, null))
    }

    @Test fun learnedRouteReplacesStandaloneWebSelectionAndIgnoresLegacyCarrierPort() {
        fun config(tag: String, port: Int? = null) = JSONObject(DirectXrayConfig.build(
            DirectEngineSettings.DEFAULT, "127.0.0.1", 10808, 1280, nativeTun = true,
            wireGuardSocksPort = port, learnedRoute = tag,
        ))
        val tag = DirectXrayConfig.TAG_WEB_PLAIN
        val warm = config(tag)
        assertFalse(warm.has("burstObservatory"))
        val rules = warm.getJSONObject("routing").getJSONArray("rules")
        assertTrue((0 until rules.length()).map(rules::getJSONObject).any {
            it.optString("port") == "443" && it.optString("outboundTag") == tag
        })
        assertTrue(config("direct-hello-missing").has("burstObservatory"))
        // Direct has no carrier any more, so a legacy carrier port must not
        // displace the learned ClientHello route or revive the observer.
        val withLegacyPort = config(tag, 18432)
        assertFalse(withLegacyPort.has("burstObservatory"))
        assertTrue(withLegacyPort.toString().contains(tag))
        assertFalse(withLegacyPort.toString().contains(DirectXrayConfig.TAG_WIREGUARD))
    }

    @Test fun strictManualDnsKeepsTheDomesticRuleAndOnlyOneForeignResolver() {
        val settings = DirectEngineSettings.DEFAULT.copy(autoSelectDns = false, strictDns = true,
            unfilteredDns = "https://9.9.9.9/dns-query", iranDirect = true)
        // The legacy carrier port is ignored; strict DNS holds either way.
        for (port in listOf(null, 18432)) {
            val config = JSONObject(DirectXrayConfig.build(settings, "127.0.0.1", 10808, 1280,
                nativeTun = true, wireGuardSocksPort = port))
            val entries = config.getJSONObject("dns").getJSONArray("servers")
            val servers = (0 until entries.length()).map(entries::getJSONObject)
            assertTrue(servers.any { it.getString("tag") == "dns-domestic" && it.getBoolean("skipFallback") })
            assertEquals(setOf(settings.unfilteredDns), servers.filter { it.getString("tag") != "dns-domestic" }
                .map { it.getString("address") }.toSet())
        }
    }
}
