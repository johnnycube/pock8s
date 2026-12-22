package io.github.johnnycube.pock8s.ui.yaml

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

// One YAML line as the viewer, the editor and the diffs of the detail and the Helm screens draw it.

/** Longest line drawn in full. A base64 blob on one line would otherwise lay out megabytes of text per frame. */
const val MAX_LINE = 2_000

/**
 * Colours of the token kinds. Keys are ink in a heavier weight, so the structure reads first; strings and numbers are
 * ink, and a string that looks like a number keeps its quotes. No kind takes the blue of "in progress", because the
 * object's state stands above the YAML. Booleans and nulls are ink too and differ in weight or style: the amber of a warning
 * was too faint on the tint of a diff line, a mark or a search hit, and a value is no warning.
 */
@Composable
fun tokenStyles(): Map<YamlTokenKind, SpanStyle> {
    val colors = Pock8sTheme.colors
    return remember(colors) {
        mapOf(
            YamlTokenKind.KEY to SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold),
            YamlTokenKind.STRING to SpanStyle(color = colors.text),
            YamlTokenKind.NUMBER to SpanStyle(color = colors.text),
            YamlTokenKind.BOOLEAN to SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold),
            YamlTokenKind.NULL to SpanStyle(color = colors.text, fontStyle = FontStyle.Italic),
            YamlTokenKind.COMMENT to SpanStyle(color = colors.textMuted, fontStyle = FontStyle.Italic),
            YamlTokenKind.PUNCTUATION to SpanStyle(color = colors.textMuted),
            YamlTokenKind.META to SpanStyle(color = colors.textMuted, fontStyle = FontStyle.Italic),
            YamlTokenKind.TEXT to SpanStyle(color = colors.text),
        )
    }
}

/**
 * Highlights one line from its tokens. Each span goes through [UntrustedString], so control, bidi and zero-width
 * characters show as `‹U+XXXX›` in [escape] style, as everywhere else in the app; the line as a whole is isolated
 * (FSI ... PDI), so right-to-left text in it cannot reorder the gutter. With [chip], a masked value's token
 * ([MaskedTokens]) is drawn as the chip's label in its style instead of its characters.
 */
fun render(
    line: YamlLine,
    styles: Map<YamlTokenKind, SpanStyle>,
    escape: SpanStyle,
    chip: MaskedChip? = null,
): AnnotatedString = buildAnnotatedString {
    append(FIRST_STRONG_ISOLATE)
    val text = line.text
    val limit = minOf(text.length, MAX_LINE)
    var position = 0
    for (token in line.tokens) {
        if (token.start >= limit) break
        if (token.start > position) appendUntrusted(text.substring(position, token.start), escape, chip)
        val end = minOf(token.end, limit)
        withStyle(styles.getValue(token.kind)) { appendUntrusted(text.substring(token.start, end), escape, chip) }
        position = end
    }
    if (position < limit) appendUntrusted(text.substring(position, limit), escape, chip)
    if (limit < text.length) withStyle(escape) { append(" … +${text.length - limit}") }
    append(POP_DIRECTIONAL_ISOLATE)
}

/**
 * How a masked value's token is drawn in a line: a lock ([MASKED_LOCK], drawn by [maskedLock]) and [label] in [style], a
 * locked chip in place of the token's text, so it is not told by its tint alone.
 */
class MaskedChip(val label: String, val style: SpanStyle)

/** The inline content id of the lock before a masked value's label. */
const val MASKED_LOCK: String = "masked-lock"

/** The lock of [MASKED_LOCK], one character cell wide, in [tint]. */
fun maskedLock(tint: Color): Map<String, InlineTextContent> = mapOf(
    MASKED_LOCK to InlineTextContent(Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
        Icon(Pock8sIcons.Lock, contentDescription = null, modifier = Modifier.fillMaxSize(), tint = tint)
    },
)

private fun AnnotatedString.Builder.appendUntrusted(raw: String, escape: SpanStyle, chip: MaskedChip?) {
    if (chip == null || MaskedTokens.MARKER !in raw) return appendUntrusted(raw, escape)
    var position = 0
    for (token in MaskedTokens.find(raw)) {
        if (token.first > position) appendUntrusted(raw.substring(position, token.first), escape)
        withStyle(chip.style) {
            appendInlineContent(MASKED_LOCK, " ")
            append(chip.label)
        }
        position = token.last + 1
    }
    if (position < raw.length) appendUntrusted(raw.substring(position), escape)
}

private fun AnnotatedString.Builder.appendUntrusted(raw: String, escape: SpanStyle) {
    UntrustedString.of(raw, maxLength = MAX_LINE).segments.forEach { segment ->
        when (segment) {
            is UntrustedString.Segment.Plain -> append(segment.text)
            is UntrustedString.Segment.Escaped -> withStyle(escape) { append("‹${segment.label}›") }
        }
    }
}

private const val FIRST_STRONG_ISOLATE = '\u2068'
private const val POP_DIRECTIONAL_ISOLATE = '\u2069'
