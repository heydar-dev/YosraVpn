package com.yosra.vpn.engine.pow

import java.net.InetAddress
import org.junit.Assert.assertFalse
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
}
