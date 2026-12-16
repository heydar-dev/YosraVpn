package com.yosra.vpn.engine.tor

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorBridgeMultiTransportTest {
    private val obfs4 =
        "obfs4 37.218.245.14:38224 D9A82D2F9C2F65A18407B1D2B764F130847F8B5D " +
            "cert=bjRaMrr1BRiAW8IE9U5z27fQaYgOhX1UCmOpg2pFpoMvo6ZgQMzLsaTzzQNTlm7hNcb+Sg iat-mode=0"
    private val snowflake =
        "snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72"
    private val meek =
        "meek_lite 192.0.2.18:80 url=https://1314488750.rsc.cdn77.org " +
            "front=www.phpmyadmin.net utls=HelloRandomizedALPN"
    private val conjure =
        "conjure 192.0.2.20:443 AAAAABBBBBCCCCCDDDDDEEEEEFFFFF0000044444"
    private val webtunnel =
        "webtunnel 192.0.2.10:443 AAAAABBBBBCCCCCDDDDDEEEEEFFFFF0000011111 url=https://a.example/x"

    @Test
    fun parsesEveryTransportAndSkipsComments() {
        val bridges = TorBridgeParser.parseAll(
            "# comment\n\n$webtunnel\nBridge $obfs4\n$snowflake\n$meek\n$conjure\nvless://nope",
        )
        assertEquals(
            listOf(
                TorTransport.WEBTUNNEL,
                TorTransport.OBFS4,
                TorTransport.SNOWFLAKE,
                TorTransport.MEEK_LITE,
                TorTransport.CONJURE,
            ),
            bridges.map { it.transport },
        )
        assertEquals("D9A82D2F9C2F65A18407B1D2B764F130847F8B5D", bridges[1].fingerprint)
        assertEquals("37.218.245.14:38224", bridges[1].endpoint)
        assertTrue(bridges[3].url.startsWith("https://"))
    }

    @Test
    fun rejectsIncompleteLines() {
        assertNull(TorBridgeParser.parseLine("obfs4 1.2.3.4:443 AAAAABBBBBCCCCCDDDDDEEEEEFFFFF0000011111"))
        assertNull(TorBridgeParser.parseLine("meek_lite 192.0.2.18:80 front=www.example.net"))
        assertNull(TorBridgeParser.parseLine("webtunnel 192.0.2.10:443"))
        assertNull(TorBridgeParser.parseLine("# obfs4 1.2.3.4:443 cert=x"))
        // "meek" spelling normalizes to meek_lite.
        val normalized = TorBridgeParser.parseLine(meek.replaceFirst("meek_lite", "meek"))!!
        assertEquals(TorTransport.MEEK_LITE, normalized.transport)
        assertTrue(normalized.raw.startsWith("meek_lite "))
    }

    @Test
    fun catalogMergeDedupesAcrossSourcesAndTransports() {
        val merged = WebTunnelBridgeCatalog.merge(
            userLines = "$obfs4\n$webtunnel",
            lastGoodRaw = snowflake,
            bundled = TorBridgeParser.parseAll("$obfs4\n$meek"),
            refreshed = TorBridgeParser.parseAll("$conjure\n$webtunnel"),
        )
        assertEquals(5, merged.size)
        assertEquals(TorTransport.SNOWFLAKE, merged.first().transport)
    }

    @Test
    fun rankingGeneralizesAndHonoursLegacyWebtunnelKeys() {
        val wt = TorBridgeParser.parseLine(webtunnel)!!
        val ob = TorBridgeParser.parseLine(obfs4)!!
        val now = 10_000_000L
        val scores = mapOf(
            // Legacy pre-multi-transport key: bare url.
            wt.url.lowercase() to TorBridgeScore(success = 3, latencyMs = 300),
            TorBridgeRanking.key(ob) to TorBridgeScore(fail = 3, consecutiveFail = 3, lastFail = now - 1_000),
        )
        val ordered = TorBridgeRanking.order(listOf(ob, wt), scores, now)
        assertEquals(wt, ordered.first())
        assertEquals(ob, ordered.last())
    }

    @Test
    fun missingLyrebirdSkipsInsteadOfCrashing() {
        val bridges = TorBridgeParser.parseAll("$webtunnel\n$obfs4\n$snowflake")
        val (launchable, skipped) = TorBridgePlugins.partition(bridges, setOf("libwebtunnel.so"))
        assertEquals(listOf(TorTransport.WEBTUNNEL), launchable.map { it.transport })
        assertEquals(2, skipped.size)

        val rc = TorRcWriter.render(
            settings = TorEngineSettings.DEFAULT.copy(fragmentMode = TorEngineSettings.FRAGMENT_OFF),
            dataDirectory = File("/tmp/tor-data"),
            webtunnelPlugin = File("/tmp/libwebtunnel.so"),
            bridges = bridges,
            lyrebirdPlugin = null,
        )
        assertTrue(rc.contains("ClientTransportPlugin webtunnel exec /tmp/libwebtunnel.so"))
        assertFalse(rc.contains("Bridge obfs4"))
        assertFalse(rc.contains("Bridge snowflake"))
    }

    @Test
    fun lyrebirdPluginLineCoversItsTransports() {
        val bridges = TorBridgeParser.parseAll("$webtunnel\n$obfs4\n$snowflake\n$meek\n$conjure")
        val rc = TorRcWriter.render(
            settings = TorEngineSettings.DEFAULT.copy(fragmentMode = TorEngineSettings.FRAGMENT_OFF),
            dataDirectory = File("/tmp/tor-data"),
            webtunnelPlugin = File("/tmp/libwebtunnel.so"),
            bridges = bridges,
            lyrebirdPlugin = File("/tmp/liblyrebird.so"),
            conjurePlugin = File("/tmp/libconjure.so"),
        )
        assertTrue(rc.contains("ClientTransportPlugin webtunnel exec /tmp/libwebtunnel.so"))
        assertTrue(
            rc.contains(
                "ClientTransportPlugin obfs4,snowflake,meek_lite exec /tmp/liblyrebird.so",
            ),
        )
        assertEquals(5, Regex("^Bridge ", RegexOption.MULTILINE).findAll(rc).count())
    }

    @Test
    fun refreshExtractsEveryTransportFromMoatAndPlainText() {
        val moat = """{"settings":[{"bridges":{"type":"obfs4","bridge_strings":["$obfs4"]}},""" +
            """{"bridges":{"type":"snowflake","bridge_strings":["$snowflake"]}}]}"""
        assertEquals(2, TorBridgeRefresh.extract(moat).size)
        val plain = "$webtunnel\n$meek\nnot a bridge"
        assertEquals(2, TorBridgeRefresh.extract(plain).size)
    }

    @Test
    fun transportChoiceAutoUsesAllLaunchable() {
        val bridges = TorBridgeParser.parseAll("$webtunnel\n$obfs4\n$snowflake")
        val all = TorBridgeTransportSelection.select(
            bridges, setOf("libwebtunnel.so", "liblyrebird.so", "libconjure.so"), "auto",
        )
        assertEquals(3, all.bridges.size)
        assertNull(all.requested)
        assertFalse(all.fellBackToAuto)
        // Unknown / blank values normalize to auto.
        assertEquals("auto", TorBridgeTransportSelection.normalize(""))
        assertEquals("auto", TorBridgeTransportSelection.normalize("bogus"))
        assertEquals("meek_lite", TorBridgeTransportSelection.normalize("meek"))
        assertEquals(
            TorEngineSettings.BRIDGE_TRANSPORT_AUTO,
            TorEngineSettings.DEFAULT.copy(bridgeTransport = "bogus").validated().bridgeTransport,
        )
    }

    @Test
    fun transportChoiceFiltersToChosenTransportOnly() {
        val bridges = TorBridgeParser.parseAll("$webtunnel\n$obfs4\n$snowflake")
        val onlyWt = TorBridgeTransportSelection.select(
            bridges, setOf("libwebtunnel.so", "liblyrebird.so", "libconjure.so"), "webtunnel",
        )
        assertEquals(listOf(TorTransport.WEBTUNNEL), onlyWt.bridges.map { it.transport })
        assertEquals(TorTransport.WEBTUNNEL, onlyWt.requested)
        assertFalse(onlyWt.fellBackToAuto)

        val onlyObfs4 = TorBridgeTransportSelection.select(
            bridges, setOf("libwebtunnel.so", "liblyrebird.so", "libconjure.so"), "obfs4",
        )
        assertEquals(listOf(TorTransport.OBFS4), onlyObfs4.bridges.map { it.transport })
        assertFalse(onlyObfs4.fellBackToAuto)
    }

    @Test
    fun transportChoiceFallsBackToAutoWhenUnusable() {
        val bridges = TorBridgeParser.parseAll("$webtunnel\n$obfs4\n$snowflake")
        // Lyrebird missing: obfs4 chosen but not launchable -> auto fallback.
        val missingPlugin = TorBridgeTransportSelection.select(
            bridges, setOf("libwebtunnel.so"), "obfs4",
        )
        assertTrue(missingPlugin.fellBackToAuto)
        assertEquals(TorTransport.OBFS4, missingPlugin.requested)
        assertEquals(listOf(TorTransport.WEBTUNNEL), missingPlugin.bridges.map { it.transport })
        assertEquals(2, missingPlugin.skippedNoPlugin.size)

        // Plugin present but no bridge of that transport in the pool.
        val noneInPool = TorBridgeTransportSelection.select(
            TorBridgeParser.parseAll(webtunnel),
            setOf("libwebtunnel.so", "liblyrebird.so", "libconjure.so"),
            "conjure",
        )
        assertTrue(noneInPool.fellBackToAuto)
        assertEquals(1, noneInPool.bridges.size)
    }
}
