package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowPathMemoryTest {
    @Test
    fun tomlPeerReadsLastWorkingGateway() {
        assertEquals(
            "162.159.199.1:443",
            PowPathMemory.parseTomlPeer(
                """
                peer = "162.159.199.1:443"
                profile = "balanced"
                """.trimIndent(),
            ),
        )
        assertNull(PowPathMemory.parseTomlPeer(""))
        assertNull(PowPathMemory.parseTomlPeer("profile = \"balanced\""))
    }

    // The MASQUE gateway cache fed gateway throughput ranking, removed
    // with the in-house core; the official core keeps its own saved
    // gateway (--quick-reconnect).

    @Test
    fun networkLabelStaysHuman() {
        assertEquals("Wi-Fi · home", PowPathMemory.networkLabel("wifi:home"))
        assertEquals("Cell · mci", PowPathMemory.networkLabel("cell:mci"))
        assertEquals("Wi-Fi", PowPathMemory.networkLabel("wifi:unknown"))
    }

    @Test
    fun scoreboardShapeKeyIsNotParsedAsStrategyIndex() {
        assertEquals(
            "wifi:home",
            PowNetworkScoreboard.prefNetworkKey("pow_net_strat_shape_wifi:home"),
        )
        assertEquals(
            "wifi:home",
            PowNetworkScoreboard.prefNetworkKey("pow_net_strat_wifi:home"),
        )
        assertEquals(
            "wifi:home",
            PowNetworkScoreboard.prefNetworkKey("pow_net_outer_wifi:home"),
        )
        assertTrue(PowNetworkScoreboard.matchesCurrent("wifi:cafe", "wifi:unknown"))
        assertTrue(!PowNetworkScoreboard.matchesCurrent("cell:mci", "wifi:unknown"))
    }

    @Test
    fun learnedPathSummaryStaysOneLine() {
        val snap = PowLearnedPathSnapshot.EMPTY.copy(
            currentNetworkKey = "wifi:home",
            globalOuter = "masque",
            masqueLastPeer = "162.159.198.2:443",
        )
        assertEquals("MASQUE · 162.159.198.2:443", snap.summary())
        assertEquals("MASQUE", PowLearnedPathSnapshot.EMPTY.copy(globalOuter = "masque").summary())
    }
}
