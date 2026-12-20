package com.yosra.vpn.engine.pow

import java.net.InetAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkIpv6Test {
    @Test
    fun ipv4OnlyIsOff() {
        assertFalse(
            NetworkIpv6.hasIpv6(
                listOf(InetAddress.getByName("10.0.0.2")),
                hasDefaultV6Route = false,
            ),
        )
    }

    @Test
    fun globalIpv6AddressIsOn() {
        assertTrue(
            NetworkIpv6.hasIpv6(
                listOf(InetAddress.getByName("2001:db8::1")),
                hasDefaultV6Route = false,
            ),
        )
    }

    @Test
    fun linkLocalOnlyIsOff() {
        assertFalse(
            NetworkIpv6.hasIpv6(
                listOf(InetAddress.getByName("fe80::1")),
                hasDefaultV6Route = false,
            ),
        )
    }

    @Test
    fun defaultV6RouteIsOn() {
        assertTrue(
            NetworkIpv6.hasIpv6(
                listOf(InetAddress.getByName("10.0.0.2")),
                hasDefaultV6Route = true,
            ),
        )
    }

    private fun candidate(
        transport: NetworkIpv6.Transport,
        active: Boolean = false,
        validated: Boolean = true,
        unmetered: Boolean = false,
        globalV6: Boolean = false,
        defaultRoute: Boolean = false,
    ) = NetworkIpv6.Candidate(
        transport = transport,
        isActive = active,
        validated = validated,
        unmetered = unmetered,
        hasGlobalV6Address = globalV6,
        hasDefaultV6Route = defaultRoute,
    )

    @Test
    fun activeUnderlyingNetworkWinsOverUnrelatedIpv6Network() {
        // Active Wi-Fi is IPv4-only; mobile has IPv6 but is not the default
        // path, so state must stay OFF.
        val snapshot = NetworkIpv6.stateOf(
            listOf(
                candidate(NetworkIpv6.Transport.MOBILE, globalV6 = true, defaultRoute = true),
                candidate(NetworkIpv6.Transport.WIFI, active = true, unmetered = true),
            ),
        )
        assertEquals(NetworkIpv6.State.OFF, snapshot.state)
        assertEquals(NetworkIpv6.Transport.WIFI, snapshot.selected?.transport)
    }

    @Test
    fun validatedWifiWinsWhenVpnIsActiveNetwork() {
        val snapshot = NetworkIpv6.stateOf(
            listOf(
                candidate(NetworkIpv6.Transport.MOBILE, globalV6 = false),
                candidate(
                    NetworkIpv6.Transport.WIFI,
                    unmetered = true,
                    globalV6 = true,
                    defaultRoute = true,
                ),
            ),
        )
        assertEquals(NetworkIpv6.State.ON, snapshot.state)
        assertEquals(NetworkIpv6.Transport.WIFI, snapshot.selected?.transport)
    }

    @Test
    fun uniqueLocalAddressIsNotGlobalIpv6() {
        assertFalse(
            NetworkIpv6.hasIpv6(
                listOf(InetAddress.getByName("fd00::1")),
                hasDefaultV6Route = false,
            ),
        )
    }

    @Test
    fun noCandidatesIsUnknown() {
        assertEquals(NetworkIpv6.State.UNKNOWN, NetworkIpv6.stateOf(emptyList()).state)
    }

    private fun snapshotOf(state: NetworkIpv6.State) = when (state) {
        NetworkIpv6.State.ON -> NetworkIpv6.stateOf(
            listOf(candidate(NetworkIpv6.Transport.MOBILE, active = true, globalV6 = true, defaultRoute = true)),
        )
        NetworkIpv6.State.OFF -> NetworkIpv6.stateOf(
            listOf(candidate(NetworkIpv6.Transport.MOBILE, active = true)),
        )
        NetworkIpv6.State.UNKNOWN -> NetworkIpv6.stateOf(emptyList())
    }

    private fun stabilised(vararg states: NetworkIpv6.State): Pair<NetworkIpv6.Stabilised, List<String>> {
        val queue = ArrayDeque(states.toList())
        val logs = mutableListOf<String>()
        val result = kotlinx.coroutines.runBlocking {
            NetworkIpv6.snapshotStable(maxSamples = 6, intervalMs = 0, log = { logs += it }) {
                snapshotOf(if (queue.size > 1) queue.removeFirst() else queue.first())
            }
        }
        return result to logs
    }

    @Test
    fun onIsAcceptedFromASingleSample() {
        val (result, _) = stabilised(NetworkIpv6.State.ON)
        assertEquals(NetworkIpv6.State.ON, result.state)
        assertEquals(1, result.samples.size)
    }

    @Test
    fun transientOffThenOnStabilisesOnAndLogsTheTransition() {
        val (flapped, flapLogs) = stabilised(NetworkIpv6.State.OFF, NetworkIpv6.State.ON)
        assertEquals(NetworkIpv6.State.ON, flapped.state)
        assertEquals(1, flapped.transitions)
        assertTrue(flapLogs.any { it.contains("OFF -> ON") })
    }

    @Test
    fun offNeedsTwoConsecutiveCandidateSamples() {
        val (result, _) = stabilised(NetworkIpv6.State.OFF)
        assertEquals(NetworkIpv6.State.OFF, result.state)
        assertEquals(2, result.samples.size)
    }

    @Test
    fun transientNoNetworkNeverBecomesOff() {
        val (unknownOnly, _) = stabilised(NetworkIpv6.State.UNKNOWN)
        assertEquals(NetworkIpv6.State.UNKNOWN, unknownOnly.state)
        assertEquals(6, unknownOnly.samples.size)
        // A lone OFF sample broken up by no-network gaps is unconfirmed.
        val (mixed, _) = stabilised(
            NetworkIpv6.State.UNKNOWN, NetworkIpv6.State.OFF,
            NetworkIpv6.State.UNKNOWN, NetworkIpv6.State.OFF,
            NetworkIpv6.State.UNKNOWN, NetworkIpv6.State.OFF,
        )
        assertEquals(NetworkIpv6.State.UNKNOWN, mixed.state)
        val (recovered, _) = stabilised(
            NetworkIpv6.State.UNKNOWN, NetworkIpv6.State.UNKNOWN, NetworkIpv6.State.ON,
        )
        assertEquals(NetworkIpv6.State.ON, recovered.state)
    }

    @Test
    fun pureDecisionRules() {
        assertEquals(NetworkIpv6.State.ON, NetworkIpv6.stabilisedDecision(listOf(NetworkIpv6.State.ON)))
        assertEquals(
            NetworkIpv6.State.OFF,
            NetworkIpv6.stabilisedDecision(listOf(NetworkIpv6.State.UNKNOWN, NetworkIpv6.State.OFF, NetworkIpv6.State.OFF)),
        )
        assertEquals(null, NetworkIpv6.stabilisedDecision(listOf(NetworkIpv6.State.OFF)))
        assertEquals(null, NetworkIpv6.stabilisedDecision(listOf(NetworkIpv6.State.UNKNOWN, NetworkIpv6.State.OFF)))
        assertEquals(
            NetworkIpv6.State.UNKNOWN,
            NetworkIpv6.stabilisedFinal(listOf(NetworkIpv6.State.UNKNOWN, NetworkIpv6.State.OFF)),
        )
    }
}
