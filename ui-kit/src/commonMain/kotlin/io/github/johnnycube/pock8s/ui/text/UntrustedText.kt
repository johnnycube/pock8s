package io.github.johnnycube.pock8s.ui.text

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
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

/** Zero width space: draws nothing and lets a line end there. */
private const val SOFT_BREAK = '\u200B'

/** Word joiner: draws nothing and forbids a line to end there. */
private const val NO_BREAK = '\u2060'

/** First code point drawn from a surrogate pair, two chars wide in the raw string. */
private const val SUPPLEMENTARY = 0x10000

/**
 * The one renderer for strings from a cluster or a file (decision 0001). The value is isolated with FSI…PDI so a
 * right-to-left name cannot reorder the row around it, invisible and control characters show as `‹U+XXXX›` markers in
 * a tint of ink, the length is capped with a visible count of what was cut, and the text is never a link.
 *
 * Screen readers and tests see the visible text without the isolation marks.
 *
 * [highlights] are ranges of [value] that matched a search, drawn in ink and a heavier weight, so a match
 * reads without colour alone. They index the raw string; an escaped character counts as its own width.
 *
 * [highlight] marks its matches within plain runs, for a filter the user typed, on a tinted background; a match never
 * spans an escape, so the marking cannot make an escaped character look like part of the text.
 *
 * [softBreakAfter] names the characters a wrapping line may end after, for names without spaces: an API group breaks
 * after a dot rather than in the middle of a word. The break is the renderer's own; the same character in the value
 * is still drawn as an escape, and screen readers and tests do not see it.
 *
 * [breakAtSpacesOnly] is for a command: a line that ends after `--` or after a hyphen inside a word reads as if there
 * were a space, and a command is read before it is pasted. A word longer than the line still breaks somewhere, as the
 * last resort. This too is the renderer's own and invisible to screen readers and tests.
 *
 * [spoken] is what a screen reader says instead, for a short written form such as `0/1` or `5m31s` (`ui.speech`). It is
 * escaped as the value is, and what is cut from it is counted too.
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
    highlights: List<IntRange> = emptyList(),
    highlight: Regex? = null,
    softBreakAfter: String = "",
    breakAtSpacesOnly: Boolean = false,
    spoken: String? = null,
    autoSize: TextAutoSize? = null,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    val untrusted = remember(value, maxLength, allowLineBreaks) { UntrustedString.of(value, maxLength, allowLineBreaks) }
    UntrustedText(
        untrusted,
        modifier,
        style,
        color,
        maxLines,
        overflow,
        highlights,
        highlight,
        softBreakAfter,
        breakAtSpacesOnly,
        spoken,
        autoSize,
        onTextLayout,
    )
}

/**
 * The whole of a text of the cluster, on as many lines as it takes. For what the user reads out or sends on (a missing
 * permission, a command): an ellipsis there hides the one word that matters.
 *
 * Whole within [maxLength], which by default holds a permission made of the longest names Kubernetes allows. The cap
 * of a name ([UntrustedString.DEFAULT_MAX_LENGTH]) would cut a permission with a long API group in a long namespace.
 * [softBreakAfter] as in [UntrustedText]: where a server wraps, a line may end after a dot of its host.
 */
@Composable
fun WholeUntrustedText(
    value: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLength: Int = WHOLE_MAX_LENGTH,
    breakAtSpacesOnly: Boolean = false,
    softBreakAfter: String = "",
) {
    UntrustedText(
        value,
        modifier,
        style,
        color,
        maxLength = maxLength,
        maxLines = Int.MAX_VALUE,
        overflow = TextOverflow.Clip,
        softBreakAfter = softBreakAfter,
        breakAtSpacesOnly = breakAtSpacesOnly,
    )
}

/** Verb, resource, API group, subresource and namespace at their longest (253 characters each at most), with words around. */
const val WHOLE_MAX_LENGTH: Int = 1024

/**
 * What a screen reader hears of [value] where a text around it is said in place of the drawn one: as [UntrustedText] draws it,
 * escaped, at most [maxLength] long and with the count of what was cut. A sentence of several values takes each through here
 * before they are put together, or a long one takes the room of those after it.
 */
@Composable
fun drawnWords(value: String, maxLength: Int = UntrustedString.DEFAULT_MAX_LENGTH, allowLineBreaks: Boolean = false): String {
    val drawn = remember(value, maxLength, allowLineBreaks) { UntrustedString.of(value, maxLength, allowLineBreaks) }
    return listOfNotNull(drawn.visibleText, omittedText(drawn)).joinToString(" ")
}

@Composable
internal fun omittedText(value: UntrustedString): String? =
    if (value.omitted > 0) pluralStringResource(Res.plurals.untrusted_omitted, value.omitted, value.omitted) else null

@Composable
fun UntrustedText(
    value: UntrustedString,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.MiddleEllipsis,
    highlights: List<IntRange> = emptyList(),
    highlight: Regex? = null,
    softBreakAfter: String = "",
    breakAtSpacesOnly: Boolean = false,
    spoken: String? = null,
    autoSize: TextAutoSize? = null,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    val colors = Pock8sTheme.colors
    val escapeStyle = Pock8sTheme.type.monoSmall.toSpanStyle().copy(color = colors.text, background = colors.escapeBackground)
    val highlightStyle = SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold)
    val omittedText = omittedText(value)
    val matchStyle = SpanStyle(background = colors.matchTint)
    val rendered = remember(
        value, escapeStyle, omittedText, highlights, highlightStyle, highlight, matchStyle, softBreakAfter, breakAtSpacesOnly,
    ) {
        render(value, escapeStyle, omittedText, highlights, highlightStyle, highlight, matchStyle, softBreakAfter, breakAtSpacesOnly)
    }
    val whole = value.visibleText + (omittedText?.let { " $it" } ?: "")
    // What is said in place of the value may hold the words of the cluster too, so it is escaped as they are.
    val inWords = spoken?.let { drawnWords(it, EXPANDABLE_MAX_LENGTH) }
    Text(
        text = rendered,
        modifier = modifier.clearAndSetSemantics {
            text = AnnotatedString(whole)
            inWords?.let { contentDescription = it }
        },
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflowFor(maxLines, overflow),
        softWrap = maxLines > 1,
        autoSize = autoSize,
        onTextLayout = onTextLayout,
    )
}

/**
 * Android draws a start or middle ellipsis only on a single line; on more lines it clips at the end of the last one
 * with no mark at all, and a cut name reads as whole. Text on more than one line ends with an ellipsis instead.
 */
internal fun overflowFor(maxLines: Int, overflow: TextOverflow): TextOverflow =
    if (maxLines > 1 && (overflow == TextOverflow.MiddleEllipsis || overflow == TextOverflow.StartEllipsis)) {
        TextOverflow.Ellipsis
    } else {
        overflow
    }

internal fun render(
    value: UntrustedString,
    escapeStyle: SpanStyle,
    omitted: String?,
    highlights: List<IntRange> = emptyList(),
    highlightStyle: SpanStyle = SpanStyle(),
    match: Regex? = null,
    matchStyle: SpanStyle = SpanStyle(),
    softBreakAfter: String = "",
    breakAtSpacesOnly: Boolean = false,
): AnnotatedString = buildAnnotatedString {
    append(FSI)
    // Position in the raw string, which the highlight ranges index; escapes draw longer than the character they stand for.
    var raw = 0
    value.segments.forEach { segment ->
        when (segment) {
            is UntrustedString.Segment.Plain -> {
                // Where each character of the segment is drawn: a soft break moves what follows it.
                val drawn = IntArray(segment.text.length + 1)
                segment.text.forEachIndexed { index, char ->
                    drawn[index] = length
                    append(char)
                    val next = segment.text.getOrNull(index + 1) ?: return@forEachIndexed
                    when {
                        char in softBreakAfter -> append(SOFT_BREAK)
                        // Lines end after a hyphen or a slash by themselves; joined to what follows, they do not.
                        breakAtSpacesOnly && !char.isLetterOrDigit() && !char.isWhitespace() && !next.isWhitespace() -> append(NO_BREAK)
                    }
                }
                drawn[segment.text.length] = length
                highlights.forEach { range ->
                    val from = maxOf(range.first, raw)
                    val to = minOf(range.last + 1, raw + segment.text.length)
                    if (from < to) addStyle(highlightStyle, drawn[from - raw], drawn[to - raw])
                }
                match?.findAll(segment.text)?.forEach { found ->
                    if (!found.range.isEmpty()) addStyle(matchStyle, drawn[found.range.first], drawn[found.range.last + 1])
                }
                raw += segment.text.length
            }
            is UntrustedString.Segment.Escaped -> {
                withStyle(escapeStyle) { append("‹${segment.label}›") }
                raw += if (segment.codePoint >= SUPPLEMENTARY) 2 else 1
            }
        }
    }
    append(PDI)
    if (omitted != null) {
        withStyle(escapeStyle) { append(" …$omitted") }
    }
}
