package com.yosra.vpn.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import com.yosra.vpn.R

internal val LocalHomePersian = staticCompositionLocalOf { false }

private val VazirmatnUiFd = FontFamily(
    Font(R.font.vazirmatn_ui_fd_regular, FontWeight.Normal),
    Font(R.font.vazirmatn_ui_fd_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_ui_fd_semibold, FontWeight.SemiBold),
    Font(R.font.vazirmatn_ui_fd_bold, FontWeight.Bold),
)

/** Forces a Persian paragraph, even inside an LTR Compose layout. */
private const val RLM = '\u200F'

/** Left-to-right isolate so English terms stay one unit inside RTL. */
private const val LRI = '\u2068'
private const val PDI = '\u2069'

@Composable
internal fun homeText(english: String, persian: String): String =
    if (LocalHomePersian.current) localizePersian(persian) else english

/** Non-composable variant for use inside coroutines, with the language captured beforehand. */
internal fun homeTextFor(persian: Boolean, english: String, persianText: String): String =
    if (persian) localizePersian(persianText) else english

@Composable
internal fun homeLocalizedFont(): FontFamily? =
    if (LocalHomePersian.current) VazirmatnUiFd else null

@Composable
internal fun homeLocalizedTextStyle(base: TextStyle = LocalTextStyle.current): TextStyle {
    val persian = LocalHomePersian.current
    val font = homeLocalizedFont()
    return base.copy(
        fontFamily = font ?: base.fontFamily,
        textDirection = if (persian) TextDirection.Rtl else base.textDirection,
        textAlign = if (persian) TextAlign.End else base.textAlign,
    )
}

/**
 * Isolate an LTR value (IP, port, English term) inside Persian text.
 * If the value itself contains Persian it is a Persian sentence, not an LTR
 * island: localizing it keeps its English terms in place instead of forcing
 * the whole sentence into an LTR isolate, which scrambled word order.
 */
internal fun homeLtr(value: String): String =
    if (value.any { it in '\u0600'..'\u06FF' }) localizePersian(value) else "$LRI$value$PDI"

/**
 * The Persian UI font draws Persian digits. Inside left-to-right isolated runs
 * (addresses, ports, protocol versions) switch to the default font so values
 * like 162.159.198.1:1701 or HTTP/2 keep Latin digits.
 */
internal fun homeLatinDigits(text: String): AnnotatedString = buildAnnotatedString {
    append(text)
    val latin = SpanStyle(fontFamily = FontFamily.Default)
    var depth = 0
    var runStart = -1
    text.forEachIndexed { index, char ->
        when (char) {
            '\u2066', '\u2068' -> {
                if (depth == 0) runStart = index
                depth++
            }
            '\u2067' -> depth++
            '\u2069' -> {
                depth = (depth - 1).coerceAtLeast(0)
                if (depth == 0 && runStart >= 0) {
                    if ((runStart..index).any { text[it] in '0'..'9' }) addStyle(latin, runStart, index + 1)
                    runStart = -1
                }
            }
        }
    }
}

internal fun localizePersian(text: String): String {
    val isolated = isolateUnwrappedLtrRuns(text.replace("\u200C", "\u2060\u200C\u2060"))
    return if (isolated.startsWith(RLM) || isolated.startsWith('\u2067') || isolated.startsWith('\u202B')) {
        isolated
    } else {
        "$RLM$isolated"
    }
}

internal fun isolateUnwrappedLtrRuns(text: String): String {
    val output = StringBuilder(text.length + 12)
    var explicitIsolationDepth = 0
    var index = 0
    while (index < text.length) {
        val char = text[index]
        when (char) {
            '\u2066', '\u2067', '\u2068' -> {
                explicitIsolationDepth++
                output.append(char)
                index++
            }
            '\u2069' -> {
                explicitIsolationDepth = (explicitIsolationDepth - 1).coerceAtLeast(0)
                output.append(char)
                index++
            }
            else -> {
                // A leading + or - belongs to the number after it (+98, -5 dB);
                // left outside the isolate it flips to the wrong side in RTL.
                val signedStart = explicitIsolationDepth == 0 &&
                    (char == '+' || char == '-') &&
                    index + 1 < text.length && text[index + 1].isAsciiLetterOrDigit() &&
                    (index == 0 || text[index - 1] == ' ' || text[index - 1] == '(')
                if (explicitIsolationDepth == 0 && (char.isAsciiLetterOrDigit() || signedStart)) {
                    val start = index
                    index++
                    while (index < text.length) {
                        val next = text[index]
                        if (next.isAsciiTechnicalChar()) {
                            index++
                            continue
                        }
                        // Internal separators keep one value one island:
                        // 162.159.198.1:1701, example.com, 12.4, 1,000, 10:30.
                        // Splitting at '.' or ':' let RTL reorder the pieces.
                        if ((next == '.' || next == ':' || next == ',') &&
                            index + 1 < text.length && text[index + 1].isAsciiLetterOrDigit()
                        ) {
                            index++
                            continue
                        }
                        // IPv6 literal port: [2606:4700::1]:443
                        if (next == ']' && index + 2 < text.length &&
                            text[index + 1] == ':' && text[index + 2].isAsciiLetterOrDigit()
                        ) {
                            index += 2
                            continue
                        }
                        if (next == ' ') {
                            var lookAhead = index + 1
                            while (lookAhead < text.length && text[lookAhead] == ' ') lookAhead++
                            // "GitHub / jsDelivr" is one LTR phrase, not two
                            // islands with a loose slash between them.
                            if (lookAhead + 1 < text.length && text[lookAhead] == '/' &&
                                text[lookAhead + 1] == ' '
                            ) {
                                var afterSlash = lookAhead + 2
                                while (afterSlash < text.length && text[afterSlash] == ' ') afterSlash++
                                if (afterSlash < text.length && text[afterSlash].isAsciiLetterOrDigit()) {
                                    index = afterSlash
                                    continue
                                }
                            }
                            if (lookAhead < text.length && text[lookAhead].isAsciiLetterOrDigit()) {
                                index = lookAhead
                                continue
                            }
                        }
                        break
                    }
                    // Trailing technical punctuation is sentence punctuation,
                    // not part of the value (e.g. the % in "50%." stays, a
                    // final '-' or '/' does not).
                    var end = index
                    while (end > start + 1 && text[end - 1] in "-/+'\"") end--
                    output.append(LRI).append(text, start, end).append(PDI)
                    if (end < index) output.append(text, end, index)
                } else {
                    output.append(char)
                    index++
                }
            }
        }
    }
    return output.toString()
}

private fun Char.isAsciiLetterOrDigit(): Boolean =
    this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'

private fun Char.isAsciiTechnicalChar(): Boolean =
    // Paired brackets must stay together in the surrounding paragraph's bidi run.
    isAsciiLetterOrDigit() || this in "/+_#@%&=\\|-'\""
