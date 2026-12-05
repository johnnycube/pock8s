// Stand-in until the design system lands in ui-kit: moves to ui-kit (UntrustedText renderer, decision 0001).
package io.github.johnnycube.pock8s.feature.resources.kit

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.kit_truncated
import org.jetbrains.compose.resources.stringResource

/**
 * Renders strings that come from a cluster: names, labels, messages, YAML. Decision 0001: one renderer isolates
 * bidi, escapes control and zero-width characters visibly, caps length and never auto-links, so an object name
 * cannot reorder the text around it, hide characters or pose as a link.
 */
internal object Untrusted {
    const val FSI: Char = '⁨'
    const val PDI: Char = '⁩'

    /** Short identifiers: names, label keys and values, reasons. */
    const val SHORT: Int = 256

    /** Event messages, condition messages, annotation values. */
    const val LONG: Int = 4096

    /**
     * Escapes [raw] into display text. Bidi controls, zero-width characters, C0 and C1 controls and lone surrogates
     * become a visible `\uXXXX` in [escapeStyle]. Line breaks and tabs are escaped too unless [multiline]. More than
     * [maxLength] characters are cut and [truncated] names how many were dropped. With [isolate] the result is wrapped
     * in FSI and PDI, so right-to-left text in it cannot move the text around it.
     */
    fun escape(
        raw: String,
        maxLength: Int = SHORT,
        multiline: Boolean = false,
        isolate: Boolean = true,
        escapeStyle: SpanStyle = SpanStyle(),
        truncated: (Int) -> String = { " … +$it" },
    ): AnnotatedString = buildAnnotatedString {
        if (isolate) append(FSI)
        var end = minOf(raw.length, maxLength)
        // Never cut a surrogate pair in half.
        if (end in 1 until raw.length && raw[end - 1].isHighSurrogate()) end--
        var index = 0
        while (index < end) {
            val char = raw[index]
            when {
                char.isHighSurrogate() && index + 1 < raw.length && raw[index + 1].isLowSurrogate() -> {
                    append(char)
                    append(raw[index + 1])
                    index++
                }
                char.isSurrogate() -> escaped(char, escapeStyle)
                multiline && (char == '\n' || char == '\t') -> append(char)
                needsEscape(char) -> escaped(char, escapeStyle)
                else -> append(char)
            }
            index++
        }
        if (end < raw.length) withStyle(escapeStyle) { append(truncated(raw.length - end)) }
        if (isolate) append(PDI)
    }

    /** True for characters that must never reach the screen raw. */
    fun needsEscape(char: Char): Boolean {
        val code = char.code
        return code < 0x20 || code in 0x7F..0x9F || code == 0x00AD || code == 0x061C || code == 0x180E ||
            code in 0x200B..0x200F || code in 0x2028..0x202E || code in 0x2060..0x2069 || code == 0xFEFF
    }

    private fun AnnotatedString.Builder.escaped(char: Char, style: SpanStyle) {
        withStyle(style) {
            append("\\u")
            append(char.code.toString(16).uppercase().padStart(4, '0'))
        }
    }
}

/** Escape marks stand out from the text, so a hidden character is noticed. */
@Composable
internal fun untrustedEscapeStyle(): SpanStyle = SpanStyle(
    color = MaterialTheme.colorScheme.onErrorContainer,
    background = MaterialTheme.colorScheme.errorContainer,
    fontFamily = FontFamily.Monospace,
)

/** A plain [Text] for cluster strings. Never a link, never selectable as rich text. */
@Composable
internal fun UntrustedText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLength: Int = Untrusted.SHORT,
    multiline: Boolean = false,
    maxLines: Int = if (multiline) Int.MAX_VALUE else 1,
) {
    val escapeStyle = untrustedEscapeStyle()
    val suffix = stringResource(Res.string.kit_truncated)
    val shown = remember(text, maxLength, multiline, escapeStyle, suffix) {
        Untrusted.escape(text, maxLength, multiline, escapeStyle = escapeStyle, truncated = { suffix.replace("%1\$d", it.toString()) })
    }
    Text(shown, modifier = modifier, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}
