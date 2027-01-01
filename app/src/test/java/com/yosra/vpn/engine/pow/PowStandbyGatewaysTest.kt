package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PowStandbyGatewaysTest {
    @Test fun pinsExcludeMainAndReadyIps() {
        val pins = PowStandbyGateways.distinctPins(
            candidates = listOf(
                "162.159.199.2:8443", "162.159.199.2:8095",
                "162.159.198.1:4443",
            ),
            usedIps = setOf("162.159.199.2"),
            triedGateways = emptySet(),
            mainGateway = "162.159.199.2:4443",
        )
        assertEquals("162.159.198.1:4443", pins.first())
        assertTrue(pins.none { PowStandbyGateways.ipOf(it) == "162.159.199.2" })
        assertEquals(pins.size, pins.map { PowStandbyGateways.ipOf(it) }.distinct().size)
    }

    @Test fun knownGatewaysOfferedWhenScanFoundOnlyMainIp() {
        val pins = PowStandbyGateways.distinctPins(
            candidates = listOf("162.159.199.2:8443"),
            usedIps = setOf("162.159.199.2"),
            triedGateways = emptySet(),
            mainGateway = "162.159.199.2:4443",
        )
        assertTrue(pins.isNotEmpty())
        assertTrue(pins.all { PowStandbyGateways.ipOf(it) != "162.159.199.2" })
    }

    @Test fun triedPinsNotRepeated() {
        val first = PowStandbyGateways.distinctPins(
            emptyList(), setOf("162.159.199.2"), emptySet(),
            "162.159.199.2:4443",
        ).first()
        val next = PowStandbyGateways.distinctPins(
            emptyList(), setOf("162.159.199.2"), setOf(first),
            "162.159.199.2:4443",
        )
        assertTrue(first !in next)
    }
}
