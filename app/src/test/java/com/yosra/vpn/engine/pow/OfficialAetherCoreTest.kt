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
        assertEquals("ironclad", valueAfter(h3, "--scan"))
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
            carrierRealVerify = false,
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
                PowEngineSettings(carrierChoice = "auto", scanMode = mode, carrierRealVerify = false),
                OfficialAetherCore.Carrier.HTTP3,
            )
            assertEquals(mode, mode, valueAfter(scanned, "--scan"))
        }
        val unknown = arguments(
            PowEngineSettings(carrierChoice = "auto", scanMode = "nope", carrierRealVerify = false),
            OfficialAetherCore.Carrier.HTTP3,
        )
        assertEquals("turbo", valueAfter(unknown, "--scan"))

        // An explicit thorough choice runs thorough even with real
        // carrier verification on (ironclad would stop after 2
        // healthy H3 gateways); turbo/balanced keep ironclad there.
        for (mode in listOf("turbo", "balanced")) {
            val scanned = arguments(
                PowEngineSettings(carrierChoice = "auto", scanMode = mode, carrierRealVerify = true),
                OfficialAetherCore.Carrier.HTTP3,
            )
            assertEquals(mode, "ironclad", valueAfter(scanned, "--scan"))
        }
        val thorough = arguments(
            PowEngineSettings(carrierChoice = "auto", scanMode = "thorough", carrierRealVerify = true),
            OfficialAetherCore.Carrier.HTTP3,
        )
        assertEquals("thorough", valueAfter(thorough, "--scan"))
        assertEquals(
            "thorough",
            OfficialAetherCore.effectiveScanMode(
                PowEngineSettings(scanMode = "deep", carrierRealVerify = true),
            ),
        )
        assertEquals(
            "ironclad",
            OfficialAetherCore.effectiveScanMode(
                PowEngineSettings(scanMode = "balanced", carrierRealVerify = true),
            ),
        )
        assertEquals(
            "balanced",
            OfficialAetherCore.effectiveScanMode(
                PowEngineSettings(scanMode = "balanced", carrierRealVerify = false),
            ),
        )
        // Balanced pool scan (Best-speed): thorough core scan
        // stopped early by the app, never ironclad's 2-cap, even
        // with real carrier verification on.
        assertEquals(
            "thorough",
            OfficialAetherCore.effectiveScanMode(
                PowEngineSettings(scanMode = "balanced", carrierRealVerify = true),
                balancedPoolScan = true,
            ),
        )
        val poolArgv = OfficialAetherCore.buildArguments(
            binaryPath = "/data/app/lib/libaether.so",
            configPath = "/data/data/com.yosra.vpn/files/aether-official/aether.toml",
            settings = PowEngineSettings(
                carrierChoice = "auto", scanMode = "balanced",
                carrierRealVerify = true,
            ),
            protocol = OfficialAetherCore.Protocol.MASQUE,
            carrier = OfficialAetherCore.Carrier.HTTP3,
            quickReconnect = false,
            balancedPoolScan = true,
        )
        assertEquals("thorough", valueAfter(poolArgv, "--scan"))
        assertEquals(6, OfficialAetherCore.BALANCED_POOL_TARGET)
        assertEquals(30_000L, OfficialAetherCore.BALANCED_POOL_SCAN_MS)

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
}
