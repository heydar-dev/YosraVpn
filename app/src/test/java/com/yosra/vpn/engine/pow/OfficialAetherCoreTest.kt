package com.yosra.vpn.engine.pow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Official Aether v2.5.0 child-process layer. Removed carrier/exit choices
 * are written as the raw stored strings an old install or backup carries,
 * so these tests keep pinning the migration even after the old constants
 * and settings fields are deleted.
 */
class OfficialAetherCoreTest {

    private fun arguments(
        settings: PowEngineSettings,
        carrier: OfficialAetherCore.Carrier?,
    ): List<String> = OfficialAetherCore.buildArguments(
        binaryPath = "/data/app/lib/libaether.so",
        configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
        settings = settings,
        protocol = OfficialAetherCore.protocolFor(settings),
        carrier = carrier,
    )

    private fun valueAfter(argv: List<String>, flag: String): String? =
        argv.getOrNull(argv.indexOf(flag) + 1).takeIf { flag in argv }

    @Test
    fun autoCarrierTriesH3ThenH2AndManualPinsNeverFlip() {
        val auto = PowEngineSettings(carrierChoice = "auto")
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP3, OfficialAetherCore.Carrier.HTTP2),
            OfficialAetherCore.carrierAttempts(auto),
        )
        // A manual pin is a single attempt: no fallback, no flip.
        val h2 = PowEngineSettings(carrierChoice = "masque-h2")
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP2),
            OfficialAetherCore.carrierAttempts(h2),
        )
        val h3 = PowEngineSettings(carrierChoice = "masque-h3")
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP3),
            OfficialAetherCore.carrierAttempts(h3),
        )
    }

    @Test
    fun removedCarriersMigrateToMasqueAttempts() {
        // Removed H3-over-H2 meant "reach H3": Auto (H3 first, H2 fallback).
        val overH2 = PowEngineSettings(carrierChoice = "masque-h3-over-h2")
        assertEquals("auto", overH2.validated().carrierChoice)
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP3, OfficialAetherCore.Carrier.HTTP2),
            OfficialAetherCore.carrierAttempts(overH2),
        )
        // Experimental was plain H3, so it stays a manual H3 pin.
        val experimental = PowEngineSettings(carrierChoice = "masque-h3-experimental")
        assertEquals("masque-h3", experimental.validated().carrierChoice)
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP3),
            OfficialAetherCore.carrierAttempts(experimental),
        )
        // WireGuard / WoW meant "connect somehow": Auto MASQUE.
        for (removed in listOf("wireguard", "wow")) {
            val settings = PowEngineSettings(carrierChoice = removed)
            assertEquals(removed, "auto", settings.validated().carrierChoice)
            assertEquals(
                removed,
                listOf(OfficialAetherCore.Carrier.HTTP3, OfficialAetherCore.Carrier.HTTP2),
                OfficialAetherCore.carrierAttempts(settings),
            )
            assertEquals(
                OfficialAetherCore.Protocol.MASQUE,
                OfficialAetherCore.protocolFor(settings),
            )
            val argv = arguments(settings, OfficialAetherCore.Carrier.HTTP3)
            assertEquals(removed, "masque", valueAfter(argv, "--protocol"))
            assertTrue(removed, "--masque-sni" in argv)
        }
    }

    @Test
    fun masqueArgumentsBindChainPortWithChessSniFirst() {
        val settings = PowEngineSettings(carrierChoice = "auto")
        val h3 = arguments(settings, OfficialAetherCore.Carrier.HTTP3)
        assertEquals("/data/app/lib/libaether.so", h3.first())
        assertEquals("127.0.0.1:1820", valueAfter(h3, "--bind"))
        assertEquals("masque", valueAfter(h3, "--protocol"))
        assertEquals("turbo", valueAfter(h3, "--scan"))
        assertEquals("both", valueAfter(h3, "--ip"))
        assertEquals("chess.com,chatgpt.com,www.chatgpt.com,chat.openai.com,ws.chatgpt.com,android.chat.openai.com,tcr9i.chat.openai.com,cloudflareinsights.com,grok.com,elsevier.com,qaraati.ir,iranva.ir,app.hubspot.com,masterwow.ir,ilovepdf.com,tgju.org,hcaptcha.com,github.com,sciencedirect.com,researchgate.net,hyundai.com,verizon.com,scopus.com,sourceforge.net,speedtest.net,npmjs.com,tandfonline.com,speedtest.org,yahoo.com", valueAfter(h3, "--masque-sni"))
        assertTrue("--h3" in h3)
        assertFalse("--h2" in h3)
        // Default opener is the official core's auto mode.
        assertEquals("auto", valueAfter(h3, "--opener"))
        assertTrue("--quick-reconnect" in h3)
        assertEquals("info", valueAfter(h3, "--log-level"))
        assertEquals(
            "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
            valueAfter(h3, "--config"),
        )

        val h2 = arguments(settings, OfficialAetherCore.Carrier.HTTP2)
        assertTrue("--h2" in h2)
        assertFalse("--h3" in h2)
        // The opener only shapes the H3 dial; H2 gets no opener flag.
        assertFalse("--opener" in h2)
    }

    @Test
    fun settingsTranslateToOfficialFlagsOnly() {
        val settings = PowEngineSettings(
            carrierChoice = "masque-h3",
            scanMode = "turbo",
            masqueIpVersion = "v6",
            masqueH2Sni = "example.com,www.chess.com",
        )
        val argv = arguments(settings, OfficialAetherCore.Carrier.HTTP3)
        assertEquals("turbo", valueAfter(argv, "--scan"))
        assertEquals("v6", valueAfter(argv, "--ip"))
        // A manual SNI list is passed exactly as chosen.
        assertEquals("example.com,www.chess.com", valueAfter(argv, "--masque-sni"))
        assertEquals("auto", valueAfter(argv, "--opener"))

        // Scan modes pass through; an unknown stored value lands on turbo (the default).
        for (mode in listOf("turbo", "balanced", "thorough")) {
            val scanned = arguments(
                PowEngineSettings(carrierChoice = "auto", scanMode = mode),
                OfficialAetherCore.Carrier.HTTP3,
            )
            assertEquals(mode, mode, valueAfter(scanned, "--scan"))
        }
        val unknown = arguments(
            PowEngineSettings(carrierChoice = "auto", scanMode = "nope"),
            OfficialAetherCore.Carrier.HTTP3,
        )
        assertEquals("turbo", valueAfter(unknown, "--scan"))

        // The chosen scan mode runs exactly as chosen: turbo is
        // the core's real turbo scan (first healthy gateway), not
        // ironclad (concurrency 4, 15s per probe — "fast" took
        // 15-20s in the run-109 log). Real verification is the
        // app layer's TLS + speed gate in every mode.
        for (mode in listOf("turbo", "balanced", "thorough")) {
            val scanned = arguments(
                PowEngineSettings(carrierChoice = "auto", scanMode = mode),
                OfficialAetherCore.Carrier.HTTP3,
            )
            assertEquals(mode, mode, valueAfter(scanned, "--scan"))
            assertEquals(
                mode, mode,
                OfficialAetherCore.effectiveScanMode(
                    PowEngineSettings(scanMode = mode),
                ),
            )
        }
        assertEquals(
            "thorough",
            OfficialAetherCore.effectiveScanMode(
                PowEngineSettings(scanMode = "deep"),
            ),
        )
        // Balanced pool scan (every ranking mode): thorough core
        // scan stopped early by the app, never a 2-gateway cap.
        assertEquals(
            "thorough",
            OfficialAetherCore.effectiveScanMode(
                PowEngineSettings(scanMode = "balanced"),
                balancedPoolScan = true,
            ),
        )
        val poolArgv = OfficialAetherCore.buildArguments(
            binaryPath = "/data/app/lib/libaether.so",
            configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
            settings = PowEngineSettings(
                carrierChoice = "auto", scanMode = "balanced",
            ),
            protocol = OfficialAetherCore.Protocol.MASQUE,
            carrier = OfficialAetherCore.Carrier.HTTP3,
            quickReconnect = false,
            balancedPoolScan = true,
        )
        assertEquals("thorough", valueAfter(poolArgv, "--scan"))
        assertEquals(10, OfficialAetherCore.BALANCED_POOL_TARGET)
        assertEquals(45_000L, OfficialAetherCore.BALANCED_POOL_SCAN_MS)
        // Each cached gateway gets a fair 6s window, bounded by a
        // 12s total for the ring, then a fresh scan; an answered
        // cached gateway cancels the budget. Data proof is capped
        // at 8s on the main leg and the Fast candidate alike.
        assertEquals(6_000L, OfficialAetherCore.CACHED_GATEWAY_BUDGET_MS)
        assertEquals(12_000L, OfficialAetherCore.CACHED_GATEWAY_TOTAL_BUDGET_MS)
        assertTrue(OfficialAetherCore.isCachedAnsweringLine("cached gateway 162.159.199.2:8095 still works; skipping scan"))
        assertTrue(OfficialAetherCore.isCachedAnsweringLine("connect-ip status: 200"))
        assertFalse(OfficialAetherCore.isCachedAnsweringLine("verifying cached gateway 162.159.199.2:8095 before reuse"))
        assertEquals(8_000L, OfficialAetherCore.DATA_PROOF_TIMEOUT_MS)

        // An invalid manual SNI falls back to the automatic chess-first list.
        val badSni = arguments(
            PowEngineSettings(carrierChoice = "auto", masqueH2Sni = "192.0.2.1"),
            OfficialAetherCore.Carrier.HTTP3,
        )
        assertEquals("chess.com,chatgpt.com,www.chatgpt.com,chat.openai.com,ws.chatgpt.com,android.chat.openai.com,tcr9i.chat.openai.com,cloudflareinsights.com,grok.com,elsevier.com,qaraati.ir,iranva.ir,app.hubspot.com,masterwow.ir,ilovepdf.com,tgju.org,hcaptcha.com,github.com,sciencedirect.com,researchgate.net,hyundai.com,verizon.com,scopus.com,sourceforge.net,speedtest.net,npmjs.com,tandfonline.com,speedtest.org,yahoo.com", valueAfter(badSni, "--masque-sni"))
    }

    @Test
    fun openerChoiceReachesEveryH3Attempt() {
        for (mode in PowEngineSettings.OPENER_MODES) {
            val settings = PowEngineSettings(carrierChoice = "auto", masqueOpenerMode = mode)
            assertEquals(
                mode, mode,
                valueAfter(arguments(settings, OfficialAetherCore.Carrier.HTTP3), "--opener"),
            )
            // H2 is TCP/TLS: no opener flag whatever the choice.
            assertFalse("--opener" in arguments(settings, OfficialAetherCore.Carrier.HTTP2))
            // Ranking rescan (no quick-reconnect) and peer pin keep it too.
            val rescan = OfficialAetherCore.buildArguments(
                binaryPath = "/data/app/lib/libaether.so",
                configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
                settings = settings.copy(scanMode = "thorough"),
                protocol = OfficialAetherCore.Protocol.MASQUE,
                carrier = OfficialAetherCore.Carrier.HTTP3,
                quickReconnect = false,
            )
            assertEquals(mode, mode, valueAfter(rescan, "--opener"))
            val pinned = OfficialAetherCore.buildArguments(
                binaryPath = "/data/app/lib/libaether.so",
                configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
                settings = settings,
                protocol = OfficialAetherCore.Protocol.MASQUE,
                carrier = OfficialAetherCore.Carrier.HTTP3,
                peerGateway = "162.159.199.2:4443",
            )
            assertEquals(mode, mode, valueAfter(pinned, "--opener"))
        }
        // An unknown stored value lands on auto, never on an invalid flag.
        val unknown = PowEngineSettings(carrierChoice = "auto", masqueOpenerMode = "nope")
        assertEquals(
            "auto",
            valueAfter(arguments(unknown, OfficialAetherCore.Carrier.HTTP3), "--opener"),
        )
    }

    @Test
    fun goolCarrierFlagsAndStrictCountry() {
        // Gool is a carrier type: auto/H2/H3 carriers never emit gool
        // flags, whatever country is stored.
        for (choice in listOf("auto", "masque-h2", "masque-h3")) {
            val argv = arguments(
                PowEngineSettings(carrierChoice = choice, exitMode = "warp", goolExitMode = "gb"),
                OfficialAetherCore.Carrier.HTTP3,
            )
            assertFalse(choice, "--gool" in argv)
            assertFalse(choice, "--nat64" in argv)
        }
        // Gool carrier, auto country: gool + nat64 auto, no strict
        // exit location, never --gool-classic, after --protocol.
        val auto = arguments(
            PowEngineSettings(carrierChoice = "gool", goolExitMode = "auto"),
            OfficialAetherCore.Carrier.HTTP3,
        )
        assertTrue("--gool" in auto)
        assertEquals("auto", valueAfter(auto, "--nat64"))
        assertFalse("--exit-loc" in auto)
        assertFalse("--gool-classic" in auto)
        assertTrue(auto.indexOf("--gool") > auto.indexOf("--protocol"))
        // Gool settles the exit to WARP-only: no Psiphon stacking.
        assertEquals(
            "warp",
            PowEngineSettings(carrierChoice = "gool", exitMode = "chain").validated().exitMode,
        )
        // Chosen country: strict --exit-loc, on H3 and H2 fallback.
        for (carrier in OfficialAetherCore.Carrier.entries) {
            val argv = arguments(
                PowEngineSettings(carrierChoice = "gool", goolExitMode = "gb"),
                carrier,
            )
            assertTrue("--gool" in argv)
            assertEquals("GB", valueAfter(argv, "--nat64"))
            assertEquals("GB", valueAfter(argv, "--exit-loc"))
        }
        // Gool carrier attempts: H3 first, H2 fallback like Auto.
        assertEquals(
            listOf(
                OfficialAetherCore.Carrier.HTTP3,
                OfficialAetherCore.Carrier.HTTP2,
            ),
            OfficialAetherCore.carrierAttempts(PowEngineSettings(carrierChoice = "gool")),
        )
        // Ranking rescan and peer pin keep the gool flags.
        val goolNl = PowEngineSettings(carrierChoice = "gool", goolExitMode = "nl")
        val rescan = OfficialAetherCore.buildArguments(
            binaryPath = "/data/app/lib/libaether.so",
            configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
            settings = goolNl.copy(scanMode = "thorough"),
            protocol = OfficialAetherCore.Protocol.MASQUE,
            carrier = OfficialAetherCore.Carrier.HTTP3,
            quickReconnect = false,
        )
        assertEquals("NL", valueAfter(rescan, "--exit-loc"))
        val pinned = OfficialAetherCore.buildArguments(
            binaryPath = "/data/app/lib/libaether.so",
            configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
            settings = goolNl,
            protocol = OfficialAetherCore.Protocol.MASQUE,
            carrier = OfficialAetherCore.Carrier.HTTP3,
            peerGateway = "162.159.199.2:4443",
        )
        assertEquals("NL", valueAfter(pinned, "--nat64"))
        // Legacy "off"/unknown country lands on auto country; the
        // carrier choice alone decides activity.
        val legacyOff = arguments(
            PowEngineSettings(carrierChoice = "gool", goolExitMode = "off"),
            OfficialAetherCore.Carrier.HTTP3,
        )
        assertEquals("auto", valueAfter(legacyOff, "--nat64"))
    }

    @Test
    fun handshakeViaFlagsOnlyWarpOnlyHttp3() {
        val url = "socks5://127.0.0.1:1824"
        fun argv(settings: PowEngineSettings, carrier: OfficialAetherCore.Carrier) =
            OfficialAetherCore.buildArguments(
                binaryPath = "/data/app/lib/libaether.so",
                configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
                settings = settings,
                protocol = OfficialAetherCore.Protocol.MASQUE,
                carrier = carrier,
                handshakeViaUrl = url,
            )

        // Germany first, WARP-only: SOCKS URL value (never a country
        // code, so the core never looks for its pt binary) + strict exit.
        val de = PowEngineSettings(
            carrierChoice = "masque-h3", exitMode = "warp", handshakeExitMode = "de",
        )
        val h3 = argv(de, OfficialAetherCore.Carrier.HTTP3)
        assertEquals(url, valueAfter(h3, "--handshake-via"))
        assertEquals("DE", valueAfter(h3, "--exit-loc"))
        assertFalse("--gool" in h3)
        // HTTP/3 only: no flag on H2, and attempts never fall back to H2.
        assertFalse("--handshake-via" in argv(de, OfficialAetherCore.Carrier.HTTP2))
        assertEquals(
            listOf(OfficialAetherCore.Carrier.HTTP3),
            OfficialAetherCore.carrierAttempts(de),
        )

        // Ranking rescan and peer pin keep the flag (helper restarts too).
        val rescan = OfficialAetherCore.buildArguments(
            binaryPath = "/data/app/lib/libaether.so",
            configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
            settings = de.copy(scanMode = "thorough"),
            protocol = OfficialAetherCore.Protocol.MASQUE,
            carrier = OfficialAetherCore.Carrier.HTTP3,
            quickReconnect = false,
            handshakeViaUrl = url,
        )
        assertEquals(url, valueAfter(rescan, "--handshake-via"))
        val pinned = OfficialAetherCore.buildArguments(
            binaryPath = "/data/app/lib/libaether.so",
            configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
            settings = de,
            protocol = OfficialAetherCore.Protocol.MASQUE,
            carrier = OfficialAetherCore.Carrier.HTTP3,
            peerGateway = "162.159.199.2:4443",
            handshakeViaUrl = url,
        )
        assertEquals(url, valueAfter(pinned, "--handshake-via"))

        // Never stacked: Psiphon exit, gool carrier, or a non-H3
        // carrier (auto/H2) makes it inactive.
        for (settings in listOf(
            PowEngineSettings(carrierChoice = "masque-h3", exitMode = "chain", handshakeExitMode = "de"),
            PowEngineSettings(carrierChoice = "masque-h3", exitMode = "psiphon", handshakeExitMode = "de"),
            PowEngineSettings(carrierChoice = "gool", goolExitMode = "gb", handshakeExitMode = "de"),
            PowEngineSettings(carrierChoice = "auto", exitMode = "warp", handshakeExitMode = "de"),
            PowEngineSettings(carrierChoice = "masque-h2", exitMode = "warp", handshakeExitMode = "de"),
        )) {
            val inactive = argv(settings, OfficialAetherCore.Carrier.HTTP3)
            assertFalse("--handshake-via" in inactive)
        }

        // Default off and unknown values never produce the flag.
        assertFalse(
            "--handshake-via" in argv(
                PowEngineSettings(carrierChoice = "masque-h3", exitMode = "warp"),
                OfficialAetherCore.Carrier.HTTP3,
            ),
        )
        assertFalse(
            "--handshake-via" in argv(
                PowEngineSettings(
                    carrierChoice = "masque-h3", exitMode = "warp", handshakeExitMode = "xx",
                ),
                OfficialAetherCore.Carrier.HTTP3,
            ),
        )
    }

    @Test
    fun peerPinAndNoQuickReconnectFlags() {
        val settings = PowEngineSettings(carrierChoice = "auto")
        fun argv(quickReconnect: Boolean, peerGateway: String?) =
            OfficialAetherCore.buildArguments(
                binaryPath = "/data/app/lib/libaether.so",
                configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
                settings = settings,
                protocol = OfficialAetherCore.Protocol.MASQUE,
                carrier = OfficialAetherCore.Carrier.HTTP3,
                quickReconnect = quickReconnect,
                peerGateway = peerGateway,
            )
        // Default: saved gateway first.
        val normal = argv(quickReconnect = true, peerGateway = null)
        assertTrue("--quick-reconnect" in normal)
        assertFalse("--no-quick-reconnect" in normal)
        assertFalse("--peer" in normal)
        // Fresh rescan: cached gateway is not read.
        val fresh = argv(quickReconnect = false, peerGateway = null)
        assertTrue("--no-quick-reconnect" in fresh)
        assertFalse("--quick-reconnect" in fresh)
        assertFalse("--peer" in fresh)
        // Pinned gateway: peer only, no quick-reconnect flag either way.
        val pinned = argv(quickReconnect = true, peerGateway = "162.159.199.2:4443")
        assertEquals("162.159.199.2:4443", valueAfter(pinned, "--peer"))
        assertFalse("--quick-reconnect" in pinned)
        assertFalse("--no-quick-reconnect" in pinned)
        // IPv6 pool candidate as the core log prints it must reach
        // --peer bracketed, or the core exits "bad peer address".
        val pinnedV6 = argv(
            quickReconnect = false,
            peerGateway = "2606:4700:103::a29f:c0c2:443",
        )
        assertEquals(
            "[2606:4700:103::a29f:c0c2]:443",
            valueAfter(pinnedV6, "--peer"),
        )
        assertEquals(
            "[2606:4700:103::a29f:c0c2]:443",
            OfficialAetherCore.formatPeerGateway(
                "[2606:4700:103::a29f:c0c2]:443",
            ),
        )
        assertEquals(
            "162.159.199.2:4443",
            OfficialAetherCore.formatPeerGateway("162.159.199.2:4443"),
        )
    }

    @Test
    fun fragmentFlagOnlyForH2WithFragmentOn() {
        val on = PowEngineSettings(
            carrierChoice = "masque-h2",
            h2FragmentMode = PowEngineSettings.H2_FRAG_ON,
        )
        assertTrue("--fragment" in arguments(on, OfficialAetherCore.Carrier.HTTP2))
        // Fragment shapes the H2 ClientHello only; H3 never gets the flag.
        assertFalse("--fragment" in arguments(on, OfficialAetherCore.Carrier.HTTP3))
        for (mode in listOf(PowEngineSettings.H2_FRAG_AUTO, PowEngineSettings.H2_FRAG_OFF)) {
            val settings = PowEngineSettings(carrierChoice = "masque-h2", h2FragmentMode = mode)
            assertFalse(mode, "--fragment" in arguments(settings, OfficialAetherCore.Carrier.HTTP2))
        }
    }

    @Test
    fun ipFamilyExplicitChoiceWinsAndAutoKeepsPlanFamily() {
        // Manual H3 plan family is IPv4, Auto/H2 both.
        val h3 = arguments(
            PowEngineSettings(carrierChoice = "masque-h3"),
            OfficialAetherCore.Carrier.HTTP3,
        )
        assertEquals("v4", valueAfter(h3, "--ip"))
        val h2 = arguments(
            PowEngineSettings(carrierChoice = "masque-h2"),
            OfficialAetherCore.Carrier.HTTP2,
        )
        assertEquals("both", valueAfter(h2, "--ip"))
        // An explicit user family always wins over the plan.
        for (family in listOf("v4", "v6", "both")) {
            val argv = arguments(
                PowEngineSettings(carrierChoice = "masque-h3", masqueIpVersion = family),
                OfficialAetherCore.Carrier.HTTP3,
            )
            assertEquals(family, family, valueAfter(argv, "--ip"))
        }
    }

    @Test
    fun noIpv6NetworkDowngradesEffectiveFamilyToIpv4() {
        // Run-110 log: Wi-Fi with no global IPv6 address and no
        // default IPv6 route, stored ip=v6 — the fresh scan looped
        // "host has no IPv6 route / rescanning" every 2s and
        // scanned nothing. Effective family must be IPv4 there,
        // for v6 and both alike, while the stored choice and any
        // network that really has IPv6 keep the requested family.
        for (requested in listOf("v6", "both")) {
            assertEquals(
                requested,
                "v4",
                OfficialAetherCore.effectiveIpFamily(
                    requested, NetworkIpv6.State.OFF,
                ),
            )
            assertEquals(
                requested,
                requested,
                OfficialAetherCore.effectiveIpFamily(
                    requested, NetworkIpv6.State.ON,
                ),
            )
            assertEquals(
                requested,
                requested,
                OfficialAetherCore.effectiveIpFamily(
                    requested, NetworkIpv6.State.UNKNOWN,
                ),
            )
        }
        assertEquals(
            "v4",
            OfficialAetherCore.effectiveIpFamily("v4", NetworkIpv6.State.OFF),
        )
        // The core's clear error line is recognised for the
        // immediate IPv4 restart, ordinary scan lines are not.
        assertTrue(
            OfficialAetherCore.isNoIpv6RouteLine(
                "[-] host has no IPv6 route; IPv6 scan needs native IPv6 connectivity",
            ),
        )
        assertFalse(
            OfficialAetherCore.isNoIpv6RouteLine(
                "[-] no usable MASQUE gateway found: rescanning shortly",
            ),
        )
    }

    @Test
    fun noRemovedFeatureReachesTheOfficialCli() {
        val settings = PowEngineSettings(carrierChoice = "auto", exitMode = "riseup")
        for (carrier in OfficialAetherCore.Carrier.entries) {
            val argv = arguments(settings, carrier)
            val joined = argv.joinToString(" ").lowercase()
            for (removed in listOf(
                "wireguard", "gool", "wow", "riseup", "vpngate", "openvpn",
                "stun", "ranking", "parallel", "h3-over-h2", "oob", "keepalive",
            )) {
                assertFalse("$carrier must not pass $removed: $argv", removed in joined)
            }
            assertEquals("masque", valueAfter(argv, "--protocol"))
        }
    }

    @Test
    fun removedGateExitsMigrateToPsiphonChain() {
        for (removed in listOf("riseup", "vpngate")) {
            val migrated = PowEngineSettings(exitMode = removed).validated()
            assertEquals(removed, "chain", migrated.exitMode)
            assertTrue(removed, migrated.chainPsiphon)
        }
    }

    @Test
    fun androidGateIsClearBelowApi29() {
        assertEquals(29, OfficialAetherCore.MIN_SDK)
        assertEquals("libaether.so", OfficialAetherCore.BINARY_NAME)
        assertNull(OfficialAetherCore.sdkAvailabilityError(29))
        assertNull(OfficialAetherCore.sdkAvailabilityError(35))
        // Android 7-9 (API 24-28): EoW unavailable, Xray/Tor remain.
        for (sdk in 24..28) {
            val reason = OfficialAetherCore.sdkAvailabilityError(sdk)
            assertTrue("sdk $sdk", reason!!.contains("Android 10"))
            assertTrue("sdk $sdk", reason.contains("Xray or Tor"))
            assertTrue("sdk $sdk", reason.contains("API $sdk"))
        }
    }

    @Test
    fun carrierLabelsAreConcise() {
        assertEquals(
            "MASQUE HTTP/3",
            OfficialAetherCore.labelFor(
                OfficialAetherCore.Protocol.MASQUE,
                OfficialAetherCore.Carrier.HTTP3,
            ),
        )
        assertEquals(
            "MASQUE HTTP/2",
            OfficialAetherCore.labelFor(
                OfficialAetherCore.Protocol.MASQUE,
                OfficialAetherCore.Carrier.HTTP2,
            ),
        )
    }

    @Test
    fun logLinesMapToConciseOneLanguageSteps() {
        assertEquals(
            "MASQUE gateway selected 162.159.198.2:443",
            OfficialAetherCore.stepForLogLine(
                OfficialAetherCore.logMessage("[+] selected MASQUE gateway 162.159.198.2:443 (rtt 84ms)"),
            )?.text,
        )
        assertEquals(
            "162.159.198.2:443",
            OfficialAetherCore.gatewayOf("selected MASQUE gateway 162.159.198.2:443 (rtt 84ms)"),
        )
        // Cached/peer paths name the gateway in use too, so TLS and
        // speed lines never log gateway=null there; a dead cached
        // gateway is not the gateway in use.
        assertEquals(
            "162.159.199.2:8095",
            OfficialAetherCore.gatewayOf("cached gateway 162.159.199.2:8095 still works; skipping scan"),
        )
        assertEquals(
            "162.159.198.2:8095",
            OfficialAetherCore.gatewayOf("using forced peer 162.159.198.2:8095 (probe skipped)"),
        )
        assertEquals(
            "162.159.198.2:500",
            OfficialAetherCore.gatewayOf("using cloudflare edge 162.159.198.2:500"),
        )
        assertEquals(
            null,
            OfficialAetherCore.gatewayOf("cached gateway 162.159.198.2:4443 no longer answers; trying the next one"),
        )
        assertEquals(
            "WARP exit location DE",
            OfficialAetherCore.stepForLogLine("exit location DE accepted")?.text,
        )
        assertEquals(
            "DE",
            OfficialAetherCore.exitLocationOf("exit location de accepted"),
        )
        // Normal no-policy report line (run-107 log): the app
        // must learn the exit from this shape too, or ready
        // waits on its own data probe.
        assertEquals(
            "IR",
            OfficialAetherCore.exitLocationOf(
                "masque exit: 104.28.214.168, IR via ARN, " +
                    "4377ms to cloudflare, warp on",
            ),
        )
        assertEquals(
            "WARP exit location IR",
            OfficialAetherCore.stepForLogLine(
                "masque exit: 104.28.214.168, IR via ARN, warp on",
            )?.text,
        )
        val rejected = OfficialAetherCore.stepForLogLine("exit location IR rejected")
        assertEquals("WARP exit location IR rejected", rejected?.text)
        assertTrue(rejected!!.failed)
        assertEquals(
            "Gateway scan started · balanced · 2660 candidates",
            OfficialAetherCore.stepForLogLine(
                "scan mode=balanced candidates=2660 ports=[443,500]",
            )?.text,
        )
        assertEquals(
            "Trying saved gateway",
            OfficialAetherCore.stepForLogLine("quick-reconnect: trying last gateway")?.text,
        )
        assertEquals(
            "Registering WARP identity",
            OfficialAetherCore.stepForLogLine("registering new WARP identity")?.text,
        )
        assertEquals(
            "WARP identity ready",
            OfficialAetherCore.stepForLogLine("identity ready")?.text,
        )
        val refused = OfficialAetherCore.stepForLogLine("identity refused by server")
        assertEquals("WARP identity refused. Requesting a new one.", refused?.text)
        assertTrue(refused!!.failed)
        assertEquals(
            "WARP tunnel established",
            OfficialAetherCore.stepForLogLine("MASQUE tunnel established")?.text,
        )
        assertEquals(
            "WARP SOCKS listening",
            OfficialAetherCore.stepForLogLine("SOCKS listening on 127.0.0.1:1820")?.text,
        )
        val noGateway = OfficialAetherCore.stepForLogLine("scan failed: no usable gateway")
        assertEquals("No usable gateway found", noGateway?.text)
        assertTrue(noGateway!!.failed)
        // Every scanned candidate becomes its own step, accepted
        // green and rejected red in the UI, as they arrive.
        assertEquals(
            "Scan 162.159.198.1:500 accepted",
            OfficialAetherCore.stepForLogLine(
                "candidate ok 162.159.198.1:500 rtt=465ms",
            )?.text,
        )
        assertEquals(
            "Scan 162.159.198.1:500 accepted",
            OfficialAetherCore.stepForLogLine(
                "ironclad verified 162.159.198.1:500 real http round trip rtt=465ms",
            )?.text,
        )
        val probeRejected = OfficialAetherCore.stepForLogLine(
            "probe 162.159.198.9:443 -> timeout after 6s",
        )
        assertEquals("Scan 162.159.198.9:443 rejected", probeRejected?.text)
        assertTrue(probeRejected!!.failed)
        assertTrue(
            OfficialAetherCore.isProbeTraceLine("probe 162.159.198.9:443 -> timeout"),
        )
        assertEquals(
            "Scan 162.159.198.2:1701 rejected",
            OfficialAetherCore.stepForLogLine(
                "cached gateway 162.159.198.2:1701 no longer answers; trying the next one",
            )?.text,
        )
        // Accepted scan gateways form the Best-speed pool, with
        // probe RTT parsed from the core log (best RTT first).
        assertEquals(
            OfficialAetherCore.ScanCandidate("162.159.198.1:500", 465L),
            OfficialAetherCore.scanCandidateOf(
                "candidate ok 162.159.198.1:500 rtt=465ms",
            ),
        )
        assertEquals(
            OfficialAetherCore.ScanCandidate("162.159.199.2:4443", 2_010L),
            OfficialAetherCore.scanCandidateOf(
                "ironclad verified 162.159.199.2:4443 real http round trip rtt=2.01s",
            ),
        )
        assertEquals(
            "162.159.198.2:443",
            OfficialAetherCore.scanCandidateOf(
                "ironclad verified wg 162.159.198.2:443 real http round trip rtt=84ms",
            )?.gateway,
        )
        assertEquals(84L, OfficialAetherCore.parseRttMs("(rtt 84ms)"))
        assertEquals(null, OfficialAetherCore.scanCandidateOf("probe 162.159.198.9:443 -> timeout"))
        // Header stripping keeps the machine message.
        assertEquals(
            "selected MASQUE gateway 162.159.198.2:443",
            OfficialAetherCore.logMessage("[2026-12-22 INFO aether] selected MASQUE gateway 162.159.198.2:443"),
        )
        // Steps are canonical English only; the UI renders one language.
        val steps = listOf(
            "selected MASQUE gateway 162.159.198.2:443",
            "exit location DE accepted",
            "scan mode=turbo candidates=100",
            "identity refused",
            "tunnel connected",
        ).mapNotNull { OfficialAetherCore.stepForLogLine(it)?.text }
        assertEquals(5, steps.size)
        assertTrue(steps.none { step -> step.any { it in '\u0600'..'\u06FF' } })
    }
    @Test
    fun balancedPoolCapIdleAndFamilyRules() {
        // Overshoot cap: best 10 by RTT only.
        val pool = (1..21).map {
            OfficialAetherCore.ScanCandidate("162.159.198.2:$it", it * 100L)
        }
        assertEquals(10, OfficialAetherCore.capBalancedPool(pool).size)
        assertEquals("162.159.198.2:10", OfficialAetherCore.capBalancedPool(pool).last().gateway)
        // Idle stop: >=5 accepted, no new for 10s.
        assertEquals(
            "no new gateway for 10s, 9 accepted",
            OfficialAetherCore.balancedPoolStopReason(9, 22_000L, 10_000L),
        )
        assertNull(OfficialAetherCore.balancedPoolStopReason(4, 22_000L, 20_000L))
        assertNull(OfficialAetherCore.balancedPoolStopReason(9, 22_000L, 5_000L))
        assertEquals(
            "10 accepted",
            OfficialAetherCore.balancedPoolStopReason(14, 3_000L, 0L),
        )
        assertEquals(
            "45s scan window, 3 accepted",
            OfficialAetherCore.balancedPoolStopReason(3, 45_000L, 0L),
        )
        // Cached family matching + IPv6 fallback decision.
        assertEquals("v4", OfficialAetherCore.gatewayFamily("162.159.199.2:4443"))
        assertEquals("v6", OfficialAetherCore.gatewayFamily("2606:4700:103::a29f:c0c2:443"))
        assertEquals("v6", OfficialAetherCore.gatewayFamily("[2606:4700:103::a29f:c0c2]:443"))
        assertFalse(OfficialAetherCore.cachedMatchesFamily("162.159.199.2:4443", "v6"))
        assertTrue(OfficialAetherCore.cachedMatchesFamily("162.159.199.2:4443", "both"))
        assertTrue(OfficialAetherCore.shouldFallbackToIpv4("v6", true, false))
        assertFalse(OfficialAetherCore.shouldFallbackToIpv4("v6", false, false))
        assertFalse(OfficialAetherCore.shouldFallbackToIpv4("v6", true, true))
        assertFalse(OfficialAetherCore.shouldFallbackToIpv4("both", true, false))
    }
}
