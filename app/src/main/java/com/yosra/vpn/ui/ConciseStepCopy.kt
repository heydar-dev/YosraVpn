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
)

/**
 * Display-layer shortening for connection steps (EoW / Xray / Tor).
 *
 * This only decides what the step panel shows. It never touches the raw log:
 * every native/engine line is written to AppLogRepository before it can become
 * a step, so per-candidate addresses, parameter dumps and long failure text
 * stay available there and in the tap-to-expand live-path facts.
 *
 * Kept in steps: the stage, carrier/exit, country, IP family, scan counts and
 * the exact failure stage. Dropped from steps: candidate IP:port values,
 * `key=value` parameter dumps, keepalive/flip tuning and other diagnostics.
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
            t.startsWith("MASQUE STUN opener") -> true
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
     * Map raw EoW steps to concise display rows. [label] is the existing
     * single-language stage translation (title to detail); this layer filters,
     * collapses per-candidate scan rows into one counts summary and shortens
     * details, so one short line per stage remains.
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
                var end = index
                var trying = 0
                var rejected = 0
                var accepted = 0
                while (end < source.size && isScanCandidate(source[end].text)) {
                    when (source[end].text.substringAfterLast(' ')) {
                        "trying" -> trying++
                        "accepted" -> accepted++
                        else -> rejected++
                    }
                    end++
                }
                val last = source[end - 1]
                val atEnd = end == source.size
                val state = when {
                    last.state == PowStepState.RUNNING -> PowStepState.RUNNING
                    // The scan moved on to a later stage: it is not a failure row.
                    !atEnd -> PowStepState.DONE
                    accepted > 0 -> PowStepState.DONE
                    else -> PowStepState.FAILED
                }
                val counts = buildList {
                    if (trying > 0) add(if (persian) "تلاش $trying" else "tried $trying")
                    if (rejected > 0) add(if (persian) "رد $rejected" else "rejected $rejected")
                    if (accepted > 0) add(if (persian) "پذیرفته $accepted" else "accepted $accepted")
                }.joinToString(" · ")
                rows += ConciseStepRow(
                    title = if (persian) "اسکن آدرس‌ها" else "Scanning addresses",
                    detail = counts,
                    state = state,
                )
                index = end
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
            val row = ConciseStepRow(
                title = shortenDetail(rawTitle, maxChars = 80),
                // The IPv6/APN suggestion is user guidance, kept in full.
                detail = if (ipv6Hint) rawDetail else shortenDetail(rawDetail),
                state = latest.state,
                repeats = end - index,
                ipv6Hint = ipv6Hint,
            )
            val previous = rows.lastOrNull()
            if (previous != null && previous.title == row.title && previous.detail == row.detail &&
                !row.ipv6Hint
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
