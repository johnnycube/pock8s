package io.github.johnnycube.pock8s.ui.text

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.untrusted_omitted
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.pluralStringResource

/** First strong isolate: the value gets its own direction and cannot reorder the text around it. */
private const val FSI = '⁨'

/** Pop directional isolate: closes [FSI]. */
private const val PDI = '⁩'

/**
 * The one renderer for strings from a cluster or a file (decision 0001). The value is isolated with FSI…PDI so a
 * right-to-left name cannot reorder the row around it, invisible and control characters show as `‹U+XXXX›` markers in
 * the accent tint, the length is capped with a visible count of what was cut, and the text is never a link.
 *
 * Screen readers and tests see the visible text without the isolation marks.
 *
 * [highlight] marks its matches within plain runs, for a filter the user typed; a match never spans an escape, so the
 * marking cannot make an escaped character look like part of the text.
 */
@Composable
fun UntrustedText(
    value: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLength: Int = UntrustedString.DEFAULT_MAX_LENGTH,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.MiddleEllipsis,
    allowLineBreaks: Boolean = false,
    highlight: Regex? = null,
) {
    val untrusted = remember(value, maxLength, allowLineBreaks) { UntrustedString.of(value, maxLength, allowLineBreaks) }
    UntrustedText(untrusted, modifier, style, color, maxLines, overflow, highlight)
}

@Composable
fun UntrustedText(
    value: UntrustedString,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.MiddleEllipsis,
    highlight: Regex? = null,
) {
    val colors = Pock8sTheme.colors
    val escapeStyle = Pock8sTheme.type.monoSmall.toSpanStyle().copy(color = colors.textMuted, background = colors.escapeBackground)
    val omittedText = if (value.omitted > 0) pluralStringResource(Res.plurals.untrusted_omitted, value.omitted, value.omitted) else null
    val accent = colors.accent
    val rendered = remember(value, escapeStyle, omittedText, highlight, accent) {
        render(value, escapeStyle, omittedText, highlight, SpanStyle(background = accent.copy(alpha = HIGHLIGHT_ALPHA)))
    }
    val spoken = value.visibleText + (omittedText?.let { " $it" } ?: "")
    Text(
        text = rendered,
        modifier = modifier.clearAndSetSemantics { text = AnnotatedString(spoken) },
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        softWrap = maxLines > 1,
    )
}

private const val HIGHLIGHT_ALPHA = 0.32f

internal fun render(
    value: UntrustedString,
    escapeStyle: SpanStyle,
    omitted: String?,
    highlight: Regex? = null,
    highlightStyle: SpanStyle = SpanStyle(),
): AnnotatedString = buildAnnotatedString {
    append(FSI)
    value.segments.forEach { segment ->
        when (segment) {
            is UntrustedString.Segment.Plain -> {
                val start = length
                append(segment.text)
                highlight?.findAll(segment.text)?.forEach { match ->
                    if (!match.range.isEmpty()) addStyle(highlightStyle, start + match.range.first, start + match.range.last + 1)
                }
            }
            is UntrustedString.Segment.Escaped -> withStyle(escapeStyle) { append("‹${segment.label}›") }
        }
    }
    append(PDI)
    if (omitted != null) {
        withStyle(escapeStyle) { append(" …$omitted") }
    }
}
