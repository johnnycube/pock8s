package io.github.johnnycube.pock8s.ui.text

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

/**
 * Several values of a cluster on one line, a dot between them and a [prefix] before the first, each drawn as [UntrustedText]
 * draws it. Where they do not all fit, a name gives way first, with an ellipsis of its own; a time, a number or another short
 * value ([isWhole]) is never cut within: it is there whole or, from the end of the line, left out, and an ellipsis says so.
 * A count of restarts gives up its time before that, `17 (5m31s ago)` to `17` ([withoutItsTime]).
 * So `18 (2m ago)` never reads as `18 (2m…go)`, and two dates never run into one.
 *
 * Screen readers and tests get all of the values, or [spoken] in their place, as from [UntrustedText].
 */
@Composable
fun UntrustedParts(
    parts: List<String>,
    modifier: Modifier = Modifier,
    style: TextStyle,
    color: Color = Color.Unspecified,
    prefix: String = "",
    spoken: String? = null,
) {
    val drawn = parts.map { drawnWords(it) }
    val inWords = spoken?.let { drawnWords(it, EXPANDABLE_MAX_LENGTH) }
    val whole = parts.map(::isWhole)
    val shorter = parts.map(::withoutItsTime)
    Layout(
        content = {
            parts.forEachIndexed { index, part -> Part(if (index == 0) prefix else SEPARATOR, part, style, color) }
            shorter.forEachIndexed { index, part -> if (part != null) Part(if (index == 0) prefix else SEPARATOR, part, style, color) }
            Text(LEFT_OUT, style = style, color = color, maxLines = 1, softWrap = false)
        },
        modifier = modifier.clearAndSetSemantics {
            text = AnnotatedString(drawn.joinToString(SEPARATOR, prefix))
            inWords?.let { contentDescription = it }
        },
    ) { measurables, constraints ->
        val natural = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        // The shorter forms come after all of the parts, in their order.
        var next = parts.size
        val shortAt = shorter.map { if (it == null) null else next++ }
        val line = if (constraints.hasBoundedWidth) {
            val short = shortAt.map { at -> at?.let(natural::get) }
            partWidths(natural.take(parts.size), whole, constraints.maxWidth, natural.last(), NAME_LEAST.roundToPx(), short)
        } else {
            PartWidths(natural.take(parts.size))
        }
        val placed = line.drawn(shortAt, parts.size, measurables.lastIndex).mapIndexed { place, at ->
            measurables[at].measure(line.widths.getOrNull(place)?.let { Constraints(maxWidth = it) } ?: Constraints())
        }
        val top = placed.maxOfOrNull { it[FirstBaseline] } ?: 0
        val height = placed.maxOfOrNull { top - it[FirstBaseline] + it.height } ?: 0
        layout(constraints.constrainWidth(placed.sumOf { it.width }), constraints.constrainHeight(height)) {
            var x = 0
            placed.forEach {
                it.placeRelative(x, top - it[FirstBaseline])
                x += it.width
            }
        }
    }
}

@Composable
private fun Part(before: String, value: String, style: TextStyle, color: Color) {
    val untrusted = remember(value) { UntrustedString.of(value, UntrustedString.DEFAULT_MAX_LENGTH, false) }
    val escapeStyle = Pock8sTheme.type.monoSmall.toSpanStyle()
        .copy(color = Pock8sTheme.colors.text, background = Pock8sTheme.colors.escapeBackground)
    val cut = omittedText(untrusted)
    val rendered = remember(before, untrusted, escapeStyle, cut) {
        buildAnnotatedString {
            append(before)
            append(render(untrusted, escapeStyle, cut))
        }
    }
    // A sentence is cut at its end; a name in its middle, as its end often tells it from the next one.
    val overflow = if (' ' in value) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis
    Text(rendered, style = style, color = color, maxLines = 1, softWrap = false, overflow = overflow)
}

/** Times, counts, addresses and words as short as `True`: all of them say something else once they are cut. */
internal fun isWhole(value: String): Boolean = value.length <= WHOLE_LENGTH || (value.first().isDigit() && value.length <= DATE_LENGTH)

/** The count of `17 (5m31s ago)`, which says something without its time; null for any other value. */
internal fun withoutItsTime(value: String): String? =
    value.substringBefore(" (").takeIf { value.endsWith(" ago)") && it.isNotEmpty() && it.all { char -> char in '0'..'9' } }

/** The widths of the parts of a line that are shown; the last one may be there in its shorter form ([withoutItsTime]). */
internal data class PartWidths(val widths: List<Int>, val lastShort: Boolean = false)

/**
 * What is drawn for these widths, in its order: a part by its place, the last one by its place in [shortAt] where it stands in
 * its shorter form, and [dots] at the end whenever something of the [parts] is left out, be it only a time.
 */
internal fun PartWidths.drawn(shortAt: List<Int?>, parts: Int, dots: Int): List<Int> =
    widths.indices.map { index -> shortAt[index].takeIf { lastShort && index == widths.lastIndex } ?: index } +
        listOfNotNull(dots.takeIf { lastShort || widths.size < parts })

/**
 * The widths of the parts that are shown, from the first on; a part without one is left out. [natural] are the widths they would
 * like, of which those that are not [whole] can shrink to [least]; [dots] is what the ellipsis for the left out ones takes. The
 * last one that would be left out is tried in its shorter form first, where [short] has a width for it.
 */
internal fun partWidths(
    natural: List<Int>,
    whole: List<Boolean>,
    width: Int,
    dots: Int,
    least: Int,
    short: List<Int?> = natural.map { null },
): PartWidths {
    if (natural.sum() <= width) return PartWidths(natural)
    for (count in natural.size downTo 1) {
        val shown = natural.take(count)
        shared(shown, whole, width - if (count < natural.size) dots else 0, least)?.let { return PartWidths(it) }
        val last = short[count - 1] ?: continue
        shared(shown.dropLast(1) + last, whole, width - dots, least)?.let { return PartWidths(it, lastShort = true) }
    }
    // Not even the first one fits: a name takes all there is, anything else is left out.
    val name = whole.firstOrNull() == false && width > dots
    return PartWidths(if (name) listOf(width - if (natural.size > 1) dots else 0) else emptyList())
}

/** The widths of the [wanted] parts in [room], where the names shrink to [least] at most; null when that is not enough. */
private fun shared(wanted: List<Int>, whole: List<Boolean>, room: Int, least: Int): List<Int>? {
    val fixed = wanted.filterIndexed { index, _ -> whole[index] }.sum()
    val names = wanted.filterIndexed { index, _ -> !whole[index] }
    if (fixed + names.sumOf { minOf(it, least) } > room) return null
    // The names share what the others leave: a short one takes no more than it needs, the longer ones get the rest.
    var left = room - fixed
    var share = Int.MAX_VALUE
    names.sorted().forEachIndexed { index, name ->
        val even = left / (names.size - index)
        if (name > even) {
            share = minOf(share, even)
        } else {
            left -= name
        }
    }
    return wanted.mapIndexed { index, part -> if (whole[index]) part else minOf(part, share) }
}

private const val SEPARATOR = " · "
private const val LEFT_OUT = " …"

/** Longer text is a name or a sentence, unless it starts with a digit. */
private const val WHOLE_LENGTH = 12

/** The longest date with its zone, and the longest address. */
private const val DATE_LENGTH = 39

/** A name shorter than this says nothing any more. */
private val NAME_LEAST = 48.dp
