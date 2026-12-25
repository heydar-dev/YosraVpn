package com.yosra.vpn.engine.pow

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PowPsiphonProtocolsTest {
    private fun config(
        strategy: PowPsiphonStrategy,
        country: String? = null,
        direct: Boolean = false,
        regionBias: Boolean = false,
        warpChain: Boolean = !direct,
    ) = JSONObject(PowPsiphonProtocols.buildConfig(
        socksPort = 1819,
        dataDirectory = "/test/pow",
        preferredRegion = country,
        strategy = strategy,
        direct = direct,
        regionBias = regionBias,
        warpChain = warpChain,
    ))

    private fun protocols(config: JSONObject, key: String): List<String> {
        val values = config.getJSONArray(key)
        return (0 until values.length()).map(values::getString)
    }

    @Test
    fun manualGermanyKeepsTheSameLightProtocolLimitsAsAutomatic() {
        val light = PowPsiphonProtocols.ladder(direct = false).first()
        val automatic = config(light)
        val germany = config(light, country = "DE")
        assertEquals("DE", germany.getString("EgressRegion"))
        for (key in listOf("LimitTunnelProtocols", "InitialLimitTunnelProtocols")) {
            assertEquals(PowPsiphonProtocols.FAST_DIRECT, protocols(germany, key))
            assertEquals(protocols(automatic, key), protocols(germany, key))
        }
        assertEquals(16, germany.getInt("InitialLimitTunnelProtocolsCandidateCount"))
        assertEquals(40, germany.getInt("EstablishTunnelTimeoutSeconds"))
        assertEquals(35, automatic.getInt("EstablishTunnelTimeoutSeconds"))
        assertEquals(automatic.getString("UpstreamProxyURL"), germany.getString("UpstreamProxyURL"))
    }

    @Test
    fun manualGermanyAlsoKeepsTheFallbackStrategyLimits() {
        val fallback = PowPsiphonProtocols.ladder(direct = false).first { it.name == "A" }
        val germany = config(fallback, country = "DE")
        assertEquals(PowPsiphonProtocols.FRONTED.filter(PowPsiphonProtocols.CHAINABLE::contains),
            protocols(germany, "LimitTunnelProtocols"))
        assertEquals(
            PowPsiphonProtocols.FRONTED.filter(PowPsiphonProtocols.CHAINABLE::contains),
            protocols(germany, "InitialLimitTunnelProtocols"),
        )
        assertEquals(24, germany.getInt("InitialLimitTunnelProtocolsCandidateCount"))
    }

    @Test
    fun nearbyCountryRetainsTheLightStrategyTimeout() {
        val light = PowPsiphonProtocols.ladder(direct = false).first()
        val nearby = config(light, country = "DE", regionBias = true)
        assertEquals("DE", nearby.getString("EgressRegion"))
        assertEquals(35, nearby.getInt("EstablishTunnelTimeoutSeconds"))
        assertEquals(PowPsiphonProtocols.FAST_DIRECT, protocols(nearby, "LimitTunnelProtocols"))
    }

    @Test
    fun directPsiphonKeepsItsExistingCarrierOverrides() {
        val light = PowPsiphonProtocols.LADDER.first { it.name == "F" }
        val germany = config(light, country = "DE", direct = true)
        assertEquals("DE", germany.getString("EgressRegion"))
        assertEquals(listOf("TLS-OSSH", "SHADOWSOCKS-OSSH"), protocols(germany, "LimitTunnelProtocols"))
        assertEquals(35, germany.getInt("EstablishTunnelTimeoutSeconds"))
        assertEquals(false, germany.has("UpstreamProxyURL"))
        assertEquals(false, germany.has("ConnectionWorkerPoolMaxSize"))
    }

    private val seeds get() = File("src/main/assets/server_entries.txt").readLines()
    private val fronted get() = PowPsiphonProtocols.LADDER.first { it.name == "A" }

    @Test
    fun chainedFrontsRetainOriginalSignedEntriesAndExcludeQuicOnly() {
        val cfg = config(fronted)
        val rows = seeds
        val expected = listOf(3, 36, 39, 375, 376).map { rows[it - 1] }
        assertEquals(expected, PowPsiphonEntries.select(rows.joinToString("\n"), cfg).lines())
        assertEquals(false, cfg.has("MeekSNIServerName"))
        assertEquals(false, cfg.has("MeekTransformedHostName"))
        val quicOnly = """a b c d {"capabilities":["FRONTED-MEEK-QUIC"]}"""
            .toByteArray().joinToString("") { "%02x".format(it) }
        assertEquals("", PowPsiphonEntries.select(quicOnly, cfg))
    }

    @Test
    fun damagedSeedsCannotDiscardValidNeighbors() {
        val rows = seeds
        val mixed = listOf(rows[2], "xyz", "ff", "61206220632064207b", rows[38])
        assertEquals(listOf(rows[2], rows[38]), PowPsiphonEntries.select(
            mixed.joinToString("\n"), config(fronted)).lines())
    }

    @Test
    fun directAndLegacyFrontsKeepTheirBootstrapAndOverrides() {
        val rows = seeds
        for (cfg in listOf(config(fronted, direct = true), config(fronted, warpChain = false))) {
            assertEquals("cdnjs.cloudflare.com", cfg.getString("MeekSNIServerName"))
            assertEquals("cdnjs.cloudflare.com", cfg.getString("MeekTransformedHostName"))
            assertEquals(listOf(36).map { rows[it - 1] },
                PowPsiphonEntries.select(rows.joinToString("\n"), cfg).lines())
            assertEquals(rows[2], PowPsiphonEntries.select(rows[2], cfg))
        }
    }

    @Test
    fun lightStrategyReceivesAllSeedsAndCapsEstablishWorkersBehindWarp() {
        val light = PowPsiphonProtocols.ladder(false).first()
        val cfg = config(light)
        val unchained = config(light, warpChain = false)
        assertEquals(6, cfg.getInt("ConnectionWorkerPoolMaxSize"))
        assertEquals(false, unchained.has("ConnectionWorkerPoolMaxSize"))
        cfg.remove("ConnectionWorkerPoolMaxSize")
        assertEquals(unchained.toString(), cfg.toString())
        val raw = seeds.joinToString("\n")
        assertEquals(raw, PowPsiphonEntries.select(raw, config(light)))
    }

    @Test
    fun sidecarCapsEstablishWorkersBelowPrimary() {
        val primary = config(
            PowPsiphonProtocols.selectedLadder(false, "auto", masqueH2 = true, fallback = false).first(),
        )
        assertEquals(8, primary.getInt("ConnectionWorkerPoolMaxSize"))
        val sidecar = JSONObject(
            PowPsiphonProtocols.sidecarConfig(primary.toString(), "/test/tunnel2", 1823),
        )
        assertEquals("/test/tunnel2", sidecar.getString("DataRootDirectory"))
        assertEquals(1823, sidecar.getInt("LocalSocksProxyPort"))
        assertEquals(4, sidecar.getInt("ConnectionWorkerPoolSize"))
        assertEquals(4, sidecar.getInt("ConnectionWorkerPoolMaxSize"))
    }

    private fun manual(selection: String, expectedCount: Int): JSONObject {
        val strategy = PowPsiphonProtocols.selectedLadder(false, selection, fallback = false).single()
        assertEquals(selection, strategy.name)
        val cfg = config(strategy)
        assertEquals(true, cfg.getBoolean("DisableTactics"))
        val raw = seeds.joinToString("\n")
        val kept = PowPsiphonEntries.select(raw, cfg).lines()
        assertEquals(expectedCount, kept.size)
        assertEquals(kept, PowPsiphonEntries.select("broken\n$raw", cfg).lines())
        assertEquals(kept.drop(1), PowPsiphonEntries.select(kept.drop(1).joinToString("\n"), cfg).lines())
        return cfg
    }

    @Test fun autoPreservesBothLaddersAndDoesNotDisableTactics() {
        for (direct in listOf(false, true)) {
            assertEquals(PowPsiphonProtocols.ladder(direct), PowPsiphonProtocols.selectedLadder(direct, "auto"))
        }
        assertEquals(false, config(PowPsiphonProtocols.ladder(false).first()).has("DisableTactics"))
        assertEquals("auto", PowEngineSettings(psiphonStrategy = "unknown").validated().psiphonStrategy)
        for (id in listOf("auto", "F", "A", "S", "U")) {
            assertEquals(id, PowEngineSettings(psiphonStrategy = id).validated().psiphonStrategy)
        }
    }

    @Test fun h2AutoLetsPsiphonSelectProxyCompatibleProtocolsInOneAttempt() {
        val strategy = PowPsiphonProtocols.selectedLadder(false, "auto", masqueH2 = true, fallback = false).first()
        val cfg = config(strategy)
        assertEquals("socks5://127.0.0.1:1820", cfg.getString("UpstreamProxyURL"))
        assertEquals(180, cfg.getInt("EstablishTunnelTimeoutSeconds"))
        for (key in listOf("LimitTunnelProtocols", "InitialLimitTunnelProtocols", "DisableTactics", "SplitTunnelRegions")) {
            assertEquals(key, false, cfg.has(key))
        }
        val raw = seeds.joinToString("\n")
        assertEquals(raw, PowPsiphonEntries.select(raw, cfg))
        assertEquals("DE", config(strategy, country = "DE").getString("EgressRegion"))
    }

    @Test fun h2AutoPolicyDoesNotChangeExplicitMethodsOrDirectPsiphon() {
        for (method in listOf("A", "F", "U", "S")) {
            assertEquals(
                config(PowPsiphonProtocols.selectedLadder(false, method, fallback = false).single()).toString(),
                config(PowPsiphonProtocols.selectedLadder(false, method, masqueH2 = true, fallback = false).single()).toString(),
            )
        }
        assertEquals(
            PowPsiphonProtocols.ladder(true),
            PowPsiphonProtocols.selectedLadder(true, "auto", masqueH2 = true),
        )
    }

    @Test fun manualAUsesTcpSeedsWithoutACommonFront() {
        val cfg = manual("A", 5)
        assertEquals(listOf("FRONTED-MEEK-OSSH", "FRONTED-MEEK-HTTP-OSSH"), protocols(cfg, "LimitTunnelProtocols"))
        assertEquals(false, cfg.has("MeekSNIServerName"))
    }

    @Test fun manualFUsesTheSameProtocolsAndTimeout() {
        val cfg = manual("F", 418)
        assertEquals(PowPsiphonProtocols.FAST_DIRECT, protocols(cfg, "LimitTunnelProtocols"))
        assertEquals(35, cfg.getInt("EstablishTunnelTimeoutSeconds"))
    }

    @Test fun manualUnfrontedIncludesPassthroughSeeds() {
        val cfg = manual("U", 303)
        assertEquals(listOf("UNFRONTED-MEEK-OSSH", "UNFRONTED-MEEK-HTTPS-OSSH", "UNFRONTED-MEEK-SESSION-TICKET-OSSH"),
            protocols(cfg, "LimitTunnelProtocols"))
        assertEquals(false, cfg.has("MeekSNIServerName"))
    }

    @Test fun manualShadowsocksUsesOnlyShadowsocks() {
        assertEquals(listOf("SHADOWSOCKS-OSSH"), protocols(manual("S", 16), "LimitTunnelProtocols"))
    }

    @Test fun manualMethodFallsBackToRemainingMethodsByDefault() {
        // Chosen first (manual hard boundary), then A/F/U/S remainder in
        // that order, without the manual flag.
        val expected = mapOf(
            "A" to listOf("A", "F", "S", "U"),
            "F" to listOf("F", "S", "A", "U"),
            "U" to listOf("U", "F", "S", "A"),
            "S" to listOf("S", "F", "A", "U"),
        )
        for ((method, names) in expected) {
            for (direct in listOf(false, true)) {
                val ladder = PowPsiphonProtocols.selectedLadder(direct, method)
                assertEquals(names, ladder.map { it.name })
                assertEquals(true, ladder.first().manual)
                assertEquals(listOf(false, false, false), ladder.drop(1).map { it.manual })
                assertEquals(true, config(ladder.first(), direct = direct).getBoolean("DisableTactics"))
                for (fallback in ladder.drop(1)) {
                    assertEquals(false, config(fallback, direct = direct).has("DisableTactics"))
                }
            }
            // Fallback off keeps the old single-method behaviour.
            assertEquals(
                listOf(method),
                PowPsiphonProtocols.selectedLadder(false, method, fallback = false).map { it.name },
            )
        }
        // Chained F fallback keeps the light 35s window (activation grace); A keeps 40s.
        val afterA = PowPsiphonProtocols.selectedLadder(false, "A")
        assertEquals(40, afterA[0].timeoutSeconds)
        assertEquals(35, afterA[1].timeoutSeconds)
    }

    @Test fun h2AutoFallsBackFastestToSlowestAfterNativeWindow() {
        val ladder = PowPsiphonProtocols.selectedLadder(false, "auto", masqueH2 = true)
        assertEquals(listOf("native", "F", "S", "A", "U"), ladder.map { it.name })
        assertEquals(listOf(180, 35, 40, 40, 40), ladder.map { it.timeoutSeconds })
        // Auto always falls back; the fallback switch is manual-only.
        assertEquals(
            listOf("native", "F", "S", "A", "U"),
            PowPsiphonProtocols.selectedLadder(false, "auto", masqueH2 = true, fallback = false)
                .map { it.name },
        )
        // Direct auto and non-H2 auto ladders are unchanged by fallback.
        assertEquals(
            PowPsiphonProtocols.ladder(true),
            PowPsiphonProtocols.selectedLadder(true, "auto", masqueH2 = true),
        )
        assertEquals(
            PowPsiphonProtocols.ladder(false),
            PowPsiphonProtocols.selectedLadder(false, "auto"),
        )
    }

    @Test
    fun handshakeHelperIsSeparateFromExitPsiphon() {
        val strategy = PowPsiphonProtocols.ladder(direct = true).first()
        val helper = JSONObject(
            PowPsiphonProtocols.handshakeHelperConfig("/test/handshake", "DE", strategy),
        )
        // Direct on the user's network: no upstream proxy, so it never
        // rides WARP (1820) or the TUN; strict country; own port and data.
        assertEquals(false, helper.has("UpstreamProxyURL"))
        assertEquals(false, helper.has("SplitTunnelRegions"))
        assertEquals("DE", helper.getString("EgressRegion"))
        assertEquals(1824, helper.getInt("LocalSocksProxyPort"))
        assertEquals("/test/handshake", helper.getString("DataDirectory"))
        assertEquals("/test/handshake", helper.getString("DataRootDirectory"))

        // The exit Psiphon is untouched: same upstream, own country/port.
        val exit = config(
            PowPsiphonProtocols.ladder(direct = false).first(),
            country = "US",
        )
        assertEquals("socks5://127.0.0.1:1820", exit.getString("UpstreamProxyURL"))
        assertEquals("US", exit.getString("EgressRegion"))
        assertEquals(1819, exit.getInt("LocalSocksProxyPort"))
        assertEquals("/test/pow", exit.getString("DataDirectory"))
    }

    @Test
    fun museRotationDisablesReplayAndIranTrace() {
        val light = PowPsiphonProtocols.ladder(direct = false).first()
        val cfg = JSONObject(PowPsiphonProtocols.buildConfig(
            socksPort = 1819, dataDirectory = "/test/pow-muse",
            preferredRegion = "GB", strategy = light,
            warpChain = true, noIranTrace = true, disableReplay = true,
        ))
        assertEquals(true, cfg.getBoolean("DisableReplay"))
        assertEquals(0, cfg.getInt("EstablishTunnelServerAffinityGracePeriodMilliseconds"))
        assertEquals("GB", cfg.getString("DeviceRegion"))
        assertEquals(false, cfg.has("SplitTunnelRegions"))
    }
}
