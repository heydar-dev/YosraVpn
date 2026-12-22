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

    @Test fun scanCandidatesCollapseIntoCounts() {
        val result = rows(
            listOf(
                PowStep("Carrier type MASQUE HTTP/3", PowStepState.DONE),
                PowStep("Scan 162.159.198.1:1701 trying", PowStepState.DONE),
                PowStep("Scan 162.159.198.1:1701 timeout", PowStepState.FAILED),
                PowStep("Scan 162.159.199.2:1701 trying", PowStepState.DONE),
                PowStep("Scan 162.159.199.2:1701 reset", PowStepState.FAILED),
                PowStep("MASQUE accepted 162.159.200.3:1701", PowStepState.RUNNING),
            ),
        )
        assertEquals(3, result.size)
        assertEquals("Scanning addresses", result[1].title)
        assertEquals("tried 2 · rejected 2", result[1].detail)
        // Scan moved on to a later stage: not shown as a failure row.
        assertEquals(PowStepState.DONE, result[1].state)
        assertFalse(result.any { it.title.contains("162.159") || it.detail.contains("162.159") })
    }

    @Test fun scanFailureAtEndKeepsFailedStateAndCountsFa() {
        val result = rows(
            listOf(
                PowStep("Scan 162.159.198.1:1701 trying", PowStepState.DONE),
                PowStep("Scan 162.159.198.1:1701 timeout", PowStepState.FAILED),
            ),
            persian = true,
        )
        assertEquals(1, result.size)
        assertEquals("اسکن آدرس‌ها", result[0].title)
        assertEquals("تلاش 1 · رد 1", result[0].detail)
        assertEquals(PowStepState.FAILED, result[0].state)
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
