package com.yosra.vpn.mci

import com.yosra.vpn.engine.pow.PowCoreConfig
import com.yosra.vpn.engine.pow.PowEngineSettings
import com.yosra.vpn.profiles.ProxyProfile
import com.yosra.vpn.settings.AdvancedSettingsData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chained exit behind WARP: opt-in, off by default, config-only dialer chaining. */
class ChainExitBehindWarpTest {
    private val chainPort = PowCoreConfig.CHAIN_SOCKS_PORT

    private fun occurrences(text: String, needle: String): Int =
        text.split(needle).size - 1

    @Test
    fun settingDefaultsOffAndSurvivesValidation() {
        assertFalse(PowEngineSettings.DEFAULT.chainExitBehindWarp)
        assertFalse(PowEngineSettings().validated().chainExitBehindWarp)
        assertTrue(PowEngineSettings(chainExitBehindWarp = true).validated().chainExitBehindWarp)
        assertEquals(null, MciXrayRuntimeOptions.DEFAULT.chainSocksPort)
    }

    @Test
    fun buildWithoutChainHasNoWarpEntryOrDialerProxy() {
        val plain = MciXrayCore.buildConfig()
        val explicitNull = MciXrayCore.buildConfig(
            runtimeOptions = MciXrayRuntimeOptions(chainSocksPort = null),
        )
        // Null chain port must leave the config byte-identical.
        assertEquals(plain, explicitNull)
        assertFalse(plain.contains("warp-entry"))
        assertFalse(plain.contains("dialerProxy"))
    }

    @Test
    fun buildWithChainDialsProxyOutboundsThroughWarpEntry() {
        val config = MciXrayCore.buildConfig(
            runtimeOptions = MciXrayRuntimeOptions(chainSocksPort = chainPort),
        )
        assertTrue(
            config.contains(
                """{"tag":"warp-entry","protocol":"socks","settings":{"servers":[{"address":"127.0.0.1","port":$chainPort}]}}""",
            ),
        )
        // proxy + probe-proxy dial through the entry; direct/dns/block do not.
        assertEquals(2, occurrences(config, "\"dialerProxy\":\"warp-entry\""))
        assertTrue(config.contains("\"tag\":\"direct\",\"protocol\":\"freedom\""))
    }

    @Test
    fun buildRejectsChainPortCollidingWithSocksInbound() {
        val settings = AdvancedSettingsData.DEFAULT.copy(socksPort = chainPort)
        assertThrows(IllegalArgumentException::class.java) {
            MciXrayCore.buildConfig(
                settings = settings,
                runtimeOptions = MciXrayRuntimeOptions(chainSocksPort = chainPort),
            )
        }
    }

    @Test
    fun batchWithChainSharesOneWarpEntry() {
        val routes = listOf(12011, 12012).mapIndexed { index, port ->
            MciXrayBatchRoute(
                tag = "r$index",
                edge = MciEdge("104.18.1.${index + 1}", 443, "a", 2),
                settings = AdvancedSettingsData.DEFAULT.copy(socksPort = port),
                runtimeOptions = MciXrayRuntimeOptions(chainSocksPort = chainPort),
            )
        }
        val config = MciXrayConfigBuilder.buildBatch(routes, ProxyProfile.ADVANCED_SETTINGS_TEMPLATE)
        assertEquals(1, occurrences(config, "\"tag\":\"warp-entry\""))
        assertEquals(2, occurrences(config, "\"dialerProxy\":\"warp-entry\""))
    }

    @Test
    fun batchWithoutChainHasNoWarpEntryOrDialerProxy() {
        val routes = listOf(
            MciXrayBatchRoute(
                tag = "r0",
                edge = MciEdge("104.18.1.1", 443, "a", 2),
                settings = AdvancedSettingsData.DEFAULT.copy(socksPort = 12011),
            ),
        )
        val config = MciXrayConfigBuilder.buildBatch(routes, ProxyProfile.ADVANCED_SETTINGS_TEMPLATE)
        assertFalse(config.contains("warp-entry"))
        assertFalse(config.contains("dialerProxy"))
    }
}
