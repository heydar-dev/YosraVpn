// YosraVpn.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.ui

import com.yosra.vpn.engine.pow.PowStep
import com.yosra.vpn.engine.pow.PowStepState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConciseStepCopyTest {

    private fun rows(steps: List<PowStep>, persian: Boolean = false) =
        ConciseStepCopy.powRows(steps, persian) { text, _ -> text to "" }

    @Test fun scanCandidatesKeepOneRowPerAddressWithOutcome() {
        val result = rows(
            listOf(
                PowStep("Carrier type MASQUE HTTP/3", PowStepState.DONE),
                PowStep("Gateway scan progress 2/92 · 0 accepted", PowStepState.RUNNING),
                PowStep("Scan 162.159.198.1:1701 rejected", PowStepState.FAILED),
                PowStep("Scan 162.159.199.2:1701 rejected", PowStepState.FAILED),
                PowStep("Scan 162.159.200.3:1701 accepted", PowStepState.DONE),
                PowStep("MASQUE accepted 162.159.200.3:1701", PowStepState.RUNNING),
            ),
        )
        // Every scanned address is visible with its outcome.
        val scanRows = result.filter { it.scanAccepted != null }
        assertEquals(3, scanRows.size)
        assertEquals(listOf(false, false, true), scanRows.map { it.scanAccepted })
        assertTrue(scanRows[0].detail.contains("162.159.198.1:1701"))
        assertTrue(scanRows[2].detail.contains("162.159.200.3:1701"))
        assertEquals(PowStepState.FAILED, scanRows[0].state)
        assertEquals(PowStepState.DONE, scanRows[2].state)
    }

    @Test fun scanRowsArePersianInPersianMode() {
        val result = rows(
            listOf(
                PowStep("Scan 162.159.198.1:1701 rejected", PowStepState.FAILED),
                PowStep("Scan 162.159.200.3:1701 accepted", PowStepState.DONE),
            ),
            persian = true,
        )
        assertEquals(listOf("رد شد", "قبول شد"), result.map { it.title })
        assertTrue(result[0].detail.contains("162.159.198.1:1701"))
    }

    @Test fun poolSpeedResultsKeepAddressSpeedAndColourOutcome() {
        // Best-speed pool results: same scan row shape with the
        // measured speed, green accepted / red rejected, one
        // language in each mode.
        val english = rows(
            listOf(
                PowStep("Scan 162.159.198.1:500 rejected 0.4 MB/s", PowStepState.FAILED),
                PowStep("Scan 162.159.198.2:443 accepted 1.2 MB/s", PowStepState.DONE),
            ),
        )
        assertEquals(listOf("Speed rejected", "Speed accepted"), english.map { it.title })
        assertEquals(listOf(false, true), english.map { it.scanAccepted })
        assertTrue(english[0].detail.contains("162.159.198.1:500"))
        assertTrue(english[0].detail.contains("0.4 MB/s"))
        assertTrue(english[1].detail.contains("1.2 MB/s"))
        val persian = rows(
            listOf(
                PowStep("Scan 162.159.198.1:500 rejected 0.4 MB/s", PowStepState.FAILED),
                PowStep("Scan 162.159.198.2:443 accepted 1.2 MB/s", PowStepState.DONE),
            ),
            persian = true,
        )
        assertEquals(listOf("سرعت رد شد", "سرعت قبول شد"), persian.map { it.title })
    }

    @Test fun gatewayVerdictRowsCarryGreenRedOutcome() {
        // Selected/TLS-verified/speed-accepted rows are green
        // (scanAccepted=true, DONE); TLS/speed rejects and the
        // previously-rejected skip are red (false, FAILED) — the
        // run-105 bug was accepted rows rendering light red.
        val result = rows(
            listOf(
                PowStep("MASQUE gateway selected 162.159.198.2:443", PowStepState.RUNNING),
                PowStep("Carrier TLS handshake verified 162.159.198.2:443", PowStepState.RUNNING),
                PowStep("Gateway speed accepted (1.2 MB/s) 162.159.198.2:443", PowStepState.RUNNING),
                PowStep("Gateway slow (0.4 MB/s) 162.159.198.1:500; scanning again (turbo)", PowStepState.RUNNING),
                PowStep("Carrier TLS handshake failed 162.159.198.9:443; scanning again (turbo)", PowStepState.FAILED),
                PowStep("Previously rejected gateway skipped 162.159.198.1:500", PowStepState.FAILED),
            ),
        )
        assertEquals(
            listOf(true, true, true, false, false, false),
            result.map { it.scanAccepted },
        )
        assertEquals(
            listOf(
                PowStepState.DONE, PowStepState.DONE, PowStepState.DONE,
                PowStepState.FAILED, PowStepState.FAILED, PowStepState.FAILED,
            ),
            result.map { it.state },
        )
    }

    @Test fun diagnosticAndRemovedFeatureStepsAreDemotedCarrierKept() {
        // Dependency: carrier flip, data-check/keepalive and OOB key
        // racing are removed with the in-house core, so their old step
        // lines must demote like other diagnostics. The carrier line and
        // the user's STUN opener choice stay as connection steps.
        val result = rows(
            listOf(
                PowStep("Carrier type auto (H3 first, H2 fallback) · flip on blackhole", PowStepState.DONE),
                PowStep("MASQUE data check on (8s) · keepalive 15s/5s", PowStepState.DONE),
                PowStep("Key racing ech fragment external", PowStepState.DONE),
                PowStep("MASQUE carrier start H3 · flip on", PowStepState.DONE),
                PowStep("STUN opener stun", PowStepState.RUNNING),
            ),
        )
        assertEquals(
            listOf("Carrier type auto (H3 first, H2 fallback)", "STUN opener stun"),
            result.map { it.title },
        )
    }

    @Test fun repeatedRouteAttemptsCollapseToLatestWithCount() {
        val result = ConciseStepCopy.powRows(
            listOf(
                PowStep("Trying domain-fronted a", PowStepState.DONE),
                PowStep("Trying domain-fronted b", PowStepState.DONE),
                PowStep("Trying direct through WARP", PowStepState.RUNNING),
            ),
            persian = false,
        ) { text, _ -> text to "" }
        assertEquals(1, result.size)
        assertEquals("Trying direct through WARP", result[0].title)
        assertEquals(3, result[0].repeats)
        assertEquals(PowStepState.RUNNING, result[0].state)
    }

    @Test fun shortenDetailDropsAddressesAndParamsKeepsCountsCountryFamily() {
        assertEquals("", ConciseStepCopy.shortenDetail("162.159.198.1:1701"))
        assertEquals(
            "requested (Netherlands) · actual (Germany)",
            ConciseStepCopy.shortenDetail("requested (Netherlands) · actual (Germany)"),
        )
        assertEquals(
            "IPv6",
            ConciseStepCopy.shortenDetail("IPv6 · requested=ipv6 profile=user"),
        )
        assertEquals(
            "tried 40 · answered 2",
            ConciseStepCopy.shortenDetail("tried 40 · answered 2 · best 162.159.198.1:443"),
        )
        assertEquals(
            "auto (H3 first, H2 fallback)",
            ConciseStepCopy.shortenDetail("auto (H3 first, H2 fallback) · flip on blackhole"),
        )
    }

    @Test fun shortenDetailCapsLongFailureAtWordBoundary() {
        val short = ConciseStepCopy.shortenDetail(
            "Psiphon exit failed for requested country (Netherlands): " +
                "handshake timed out after many retries on every server in the list",
            maxChars = 96,
        )
        assertTrue(short.length <= 97)
        assertTrue(short.startsWith("Psiphon exit failed for requested country (Netherlands)"))
        assertTrue(short.endsWith("…"))
    }

    @Test fun ipv6HintDetailKeptInFull() {
        val result = ConciseStepCopy.powRows(
            listOf(PowStep("IPv6 hint: off", PowStepState.RUNNING)),
            persian = false,
        ) { _, _ -> "Suggestion: IPv6 is off" to "Turning IPv6 on in the APN (protocol IPv4/IPv6) may help" }
        assertEquals(1, result.size)
        assertTrue(result[0].ipv6Hint)
        assertEquals("Turning IPv6 on in the APN (protocol IPv4/IPv6) may help", result[0].detail)
    }
}
