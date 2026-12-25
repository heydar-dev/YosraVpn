// YosraVpn.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.ui

import com.yosra.vpn.engine.pow.PowStep
import com.yosra.vpn.engine.pow.PowStepState

/** One short row in the connection-steps panel: a stage plus at most one short detail. */
internal data class ConciseStepRow(
    val title: String,
    val detail: String = "",
    val state: PowStepState,
    val repeats: Int = 1,
    val ipv6Hint: Boolean = false,
    /** Scan-candidate outcome: true accepted (green), false rejected (red), null not a scan row. */
    val scanAccepted: Boolean? = null,
)

/**
 * Display-layer shortening for connection steps (EoW / Xray / Tor).
 *
 * This only decides what the step panel shows. It never touches the raw log:
 * every native/engine line is written to AppLogRepository before it can become
 * a step, so per-candidate addresses, parameter dumps and long failure text
 * stay available there and in the tap-to-expand live-path facts.
 *
 * Kept in steps: the stage, carrier/exit, country, IP family, every scanned
 * candidate IP:port with its accepted/rejected outcome, and the exact
 * failure stage. Dropped from steps: `key=value` parameter dumps,
 * keepalive/flip tuning and other diagnostics.
 */
internal object ConciseStepCopy {

    private val ipv4 = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}(?::\d{1,5})?\b""")
    private val bracketedIpv6 = Regex("""\[[0-9A-Fa-f:]+](?::\d{1,5})?""")
    private val keyValue = Regex("""\b[A-Za-z][A-Za-z0-9_-]*=\S+""")

    /** Segments that are tuning/diagnostic detail, never a step of their own. */
    private val demotedSegmentPrefixes = listOf(
        "flip on", "flip off", "keepalive", "profile=", "requested=",
        "چرخش هنگام", "چرخش خاموش", "نگه‌داری",
    )

    /**
     * Shorten one detail line: drop candidate addresses and `key=value` dumps,
     * keep counts (`12/40`, `6 bridges`), country and IP-family words, then cap
     * at a word boundary. A bare address detail becomes empty.
     */
    fun shortenDetail(text: String, maxChars: Int = 72): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val kept = trimmed.split(" · ").mapNotNull { segment ->
            var s = segment.trim()
            val hadAddress = bracketedIpv6.containsMatchIn(s) || ipv4.containsMatchIn(s)
            s = bracketedIpv6.replace(s, " ")
            s = ipv4.replace(s, " ")
            s = keyValue.replace(s, " ")
            s = s.replace("()", " ")
                .replace(Regex("""\s+"""), " ").trim().trim(',', ';').trim()
            // A segment that was only a label for a dropped address ("best <ip>") goes too.
            if (s.isEmpty() || (hadAddress && s.count { it == ' ' } == 0)) {
                null
            } else {
                s
            }
        }.filter { segment ->
            demotedSegmentPrefixes.none { segment.startsWith(it, ignoreCase = true) }
        }
        var joined = kept.joinToString(" · ")
            .replace(Regex("""\s+([,;:])"""), "$1")
            .replace(Regex("""([·,;:])\s*([·,;:])"""), "$1")
            .trim(' ', '·', ',', ';', ':')
        if (joined.length > maxChars) {
            val cut = joined.take(maxChars).substringBeforeLast(' ', "").trim(' ', '·', ',', ';', ':')
            joined = (if (cut.isEmpty()) joined.take(maxChars).trim() else cut) + "…"
        }
        return joined
    }

    /**
     * Steps that are pure diagnostics: the same fact is already in the raw log
     * (and, where it matters, in a neighbouring kept step such as carrier type).
     */
    fun isDemotedPowStep(text: String, state: PowStepState): Boolean {
        val t = text.trim()
        return when {
            t.startsWith("MASQUE data check") -> true
            t.startsWith("Carrier flip") -> true
            t.startsWith("H2 keepalive") -> true
            t.startsWith("Key fetch") -> true
            // Duplicate of the kept "Carrier type" step.
            t.startsWith("MASQUE carrier start") -> true
            t.startsWith("Key racing") -> true
            t.startsWith("Clean HTTP/2 list:") -> true
            t.startsWith("MASQUE H2: TLS fingerprint") -> true
            t.startsWith("MASQUE: IP") -> true
            t.startsWith("Idle bridge proof") && state != PowStepState.FAILED -> true
            else -> false
        }
    }

    private fun isScanCandidate(text: String): Boolean =
        text.startsWith("Scan ") && !text.startsWith("Scan finished")

    /** Consecutive attempts of one kind collapse into the latest row plus a repeat count. */
    private fun collapseKey(text: String): String? = when {
        text.startsWith("Trying ") && !text.startsWith("Trying saved") &&
            !text.startsWith("Trying UDP") -> "trying-route"
        text.startsWith("Certificate ") || text.startsWith("Certificate refused") ||
            text.startsWith("This certificate was refused") -> "certificate"
        text.startsWith("Saved clean address rejected") -> "saved-rejected"
        else -> null
    }

    /**
     * One scanned candidate: "Scan <ip:port> accepted|rejected|trying",
     * optionally with the measured speed after the outcome
     * ("Scan <ip:port> accepted 0.6 MB/s") for Best-speed pool results.
     */
    private fun scanRow(step: PowStep, persian: Boolean): ConciseStepRow {
        val body = step.text.removePrefix("Scan ").trim()
        val address = body.substringBefore(' ')
        val rest = body.substringAfter(' ', "").trim()
        val outcome = rest.substringBefore(' ')
        val speed = rest.substringAfter(' ', "").trim()
        val accepted = when (outcome) {
            "accepted" -> true
            "trying" -> null
            else -> false
        }
        val title = when {
            // Proton server rows carry host/port/reason after the
            // outcome; that is not a speed verdict.
            '#' in address && accepted == true ->
                if (persian) "قبول شد" else "Accepted"
            '#' in address && accepted == false ->
                if (persian) "رد شد" else "Rejected"
            accepted == true && speed.isNotEmpty() ->
                if (persian) "سرعت قبول شد" else "Speed accepted"
            accepted == false && speed.isNotEmpty() ->
                if (persian) "سرعت رد شد" else "Speed rejected"
            accepted == true -> if (persian) "قبول شد" else "Accepted"
            accepted == false -> if (persian) "رد شد" else "Rejected"
            else -> if (persian) "در حال اسکن" else "Scanning"
        }
        return ConciseStepRow(
            title = title,
            // Bidi-isolated so ip:port and the speed stay whole
            // inside Persian text.
            detail = homeLtr(
                if (speed.isEmpty()) address else "$address · $speed",
            ),
            state = when (accepted) {
                true -> PowStepState.DONE
                false -> PowStepState.FAILED
                null -> PowStepState.RUNNING
            },
            scanAccepted = accepted,
        )
    }

    /**
     * Gateway outcome for non-scan rows that still name an accepted
     * or rejected gateway (selected, TLS/speed verdict, previously
     * rejected skip), so they colour green/red like scan rows.
     */
    private fun gatewayOutcome(text: String): Boolean? = when {
        text.startsWith("Proton server selected") -> true
        text.startsWith("Proton handshake") -> true
        text.startsWith("Proton speed accepted") -> true
        text.startsWith("Proton data verified") -> true
        text.startsWith("Proton connected") -> true
        text.startsWith("Proton speed below") -> false
        text.startsWith("Proton test failed") -> false
        text.startsWith("Proton failed") -> false
        text.startsWith("MASQUE gateway selected") -> true
        text.startsWith("Carrier TLS handshake verified") -> true
        text.startsWith("Gateway speed accepted") -> true
        text.startsWith("Carrier TLS handshake failed") -> false
        text.startsWith("Carrier TLS handshake not verified") -> false
        text.startsWith("Gateway slow") -> false
        text.startsWith("Gateway speed check failed") -> false
        text.startsWith("Previously rejected gateway rechecked") -> true
        text.startsWith("No gateway passed the speed check") -> false
        else -> null
    }

    /**
     * Map raw EoW steps to concise display rows. [label] is the existing
     * single-language stage translation (title to detail); this layer
     * filters diagnostics and shortens details. Scanned candidates keep
     * one row per address with its outcome, as the user asked to see
     * exactly which addresses were scanned.
     */
    fun powRows(
        steps: List<PowStep>,
        persian: Boolean,
        label: (String, Boolean) -> Pair<String, String>,
    ): List<ConciseStepRow> {
        val visible = steps.filterNot { isDemotedPowStep(it.text, it.state) }
        // Never blank the panel: if everything was diagnostic, show the last step.
        val source = if (visible.isEmpty() && steps.isNotEmpty()) listOf(steps.last()) else visible
        val rows = mutableListOf<ConciseStepRow>()
        var index = 0
        while (index < source.size) {
            val step = source[index]
            if (isScanCandidate(step.text)) {
                val row = scanRow(step, persian)
                val previous = rows.lastOrNull()
                // The same address reported twice in a row (verified,
                // then candidate ok) is one row, not two.
                if (previous == null || previous.detail != row.detail ||
                    previous.scanAccepted != row.scanAccepted
                ) {
                    rows += row
                }
                index++
                continue
            }
            val key = collapseKey(step.text)
            var end = index + 1
            if (key != null) {
                while (end < source.size && collapseKey(source[end].text) == key) end++
            }
            val latest = source[end - 1]
            val (rawTitle, rawDetail) = label(latest.text, persian)
            val ipv6Hint = latest.text.startsWith("IPv6 hint")
            val detailTrimmed = rawDetail.trim()
            val outcome = gatewayOutcome(latest.text)
            val row = ConciseStepRow(
                title = shortenDetail(rawTitle, maxChars = 80),
                detail = when {
                    // The IPv6/APN suggestion is user guidance, kept in full.
                    ipv6Hint -> rawDetail
                    // A bare gateway address is the point of the step;
                    // keep it whole instead of shortening it away.
                    ipv4.matches(detailTrimmed) || bracketedIpv6.matches(detailTrimmed) ->
                        homeLtr(detailTrimmed)
                    else -> shortenDetail(rawDetail)
                },
                state = when {
                    outcome == true -> PowStepState.DONE
                    outcome == false -> PowStepState.FAILED
                    latest.text.startsWith("Gateway scan progress") &&
                        end < source.size -> PowStepState.DONE
                    else -> latest.state
                },
                repeats = end - index,
                ipv6Hint = ipv6Hint,
                scanAccepted = outcome,
            )
            val previous = rows.lastOrNull()
            if (previous != null && previous.title == row.title && previous.detail == row.detail &&
                !row.ipv6Hint && previous.scanAccepted == null &&
                row.scanAccepted == null
            ) {
                rows[rows.lastIndex] = previous.copy(
                    state = row.state,
                    repeats = previous.repeats + row.repeats,
                )
            } else {
                rows += row
            }
            index = end
        }
        return rows
    }
}
