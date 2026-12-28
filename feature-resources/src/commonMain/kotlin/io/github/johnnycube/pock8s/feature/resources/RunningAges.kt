package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import io.github.johnnycube.pock8s.domain.time.ServerAge
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.cells_left_out
import io.github.johnnycube.pock8s.ui.speech.keptWhileRead
import io.github.johnnycube.pock8s.ui.speech.spokenCell
import io.github.johnnycube.pock8s.ui.text.EXPANDABLE_MAX_LENGTH
import io.github.johnnycube.pock8s.ui.text.UntrustedParts
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.drawnWords
import org.jetbrains.compose.resources.pluralStringResource
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The ages in the server's cells, kept running. The server writes `12s` or `3 (2m ago)` once, when it sends the row, and
 * a pod that does not change is not sent again: the list said "12s" for as long as it was open.
 */
internal object RunningAges {
    private const val AGE = "[0-9]+[smhdy](?:[0-9]+[smhdy])?"
    private val whole = Regex(AGE)
    private val ago = Regex("\\((?:$AGE) ago\\)")

    /** Whether [text] holds an age to keep running: `<unknown>` and `<none>` do not. */
    fun runs(text: String): Boolean = whole.matches(text) || ago.containsMatchIn(text)

    /** [text] with its age as [age], in the server's own way of writing it. */
    fun at(text: String, age: Duration): String {
        val written = ServerAge.format(age)
        return if (whole.matches(text)) written else ago.replace(text) { "($written ago)" }
    }
}

/**
 * The one tick of a list, a second at a time; null where the server's own words stay as they came. It is read by the
 * text of an age only, and there through a derived state: a row whose words stay the same is not composed again.
 */
internal val LocalListClock = staticCompositionLocalOf<(() -> Instant)?> { null }

/**
 * The words [parts] makes of the time, one after the other after a [prefix], drawn as the cluster's text; on one line each
 * is whole or left out, but for a long name ([UntrustedParts]). [parts] gets
 * null where there is no clock or nothing [runs]; it may change from one composition to the next, as any parameter does.
 * [columns] are the columns the parts come from, for what a screen reader says of `17 (5m ago)` or `0/1`. While it is on the
 * [row], a tag, the drawn age goes on and the said one stays.
 */
@Composable
internal fun RunningText(
    row: String,
    runs: Boolean,
    parts: (Instant?) -> List<String>,
    columns: List<CellColumn>,
    modifier: Modifier = Modifier,
    style: TextStyle,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
    prefix: String = "",
    /** False for a name, which may look like an age. */
    spoken: Boolean = true,
) {
    val clock = LocalListClock.current.takeIf { runs }
    val shown = if (clock == null) parts(null) else ticking(clock, parts)
    val said = keptWhileRead(row, shown, subject = parts(null))
    val named = if (spoken) {
        said.mapIndexed { index, part -> columns.getOrNull(index)?.let { spokenCell(it.name, part, it.holdsAges) } }
    } else {
        emptyList()
    }
    // Each value is cut by itself: a long one leaves the words of those after it.
    val words = if (named.all { it == null }) null else said.mapIndexed { index, part -> named[index] ?: drawnWords(part) }
    val instead = words?.joinToString(SEPARATOR)?.let { if (it.length > EXPANDABLE_MAX_LENGTH) wholeCells(words) else it }
    if (maxLines == 1 && (shown.size > 1 || prefix.isNotEmpty())) {
        UntrustedParts(shown, modifier, style, color, prefix, instead)
        return
    }
    UntrustedText(
        shown.joinToString(prefix = prefix, separator = " · "),
        modifier = modifier,
        style = style,
        color = color,
        maxLines = maxLines,
        spoken = instead,
    )
}

/**
 * As many of the [words] of a row's cells as a screen reader's text holds, each whole, and how many values are left out, where
 * it does not hold all. They are escaped already: a cut inside one could end in the middle of a mark, as `‹U`.
 */
@Composable
private fun wholeCells(words: List<String>): String {
    // The room for the count itself, at its longest.
    val room = EXPANDABLE_MAX_LENGTH - pluralStringResource(Res.plurals.cells_left_out, words.size, words.size).length
    var length = 0
    val whole = words.takeWhile { word ->
        length += word.length + SEPARATOR.length
        length <= room
    }
    val left = words.size - whole.size
    return (whole + pluralStringResource(Res.plurals.cells_left_out, left, left)).joinToString(SEPARATOR)
}

private const val SEPARATOR = ", "

@Composable
private fun ticking(clock: () -> Instant, parts: (Instant?) -> List<String>): List<String> {
    val latest by rememberUpdatedState(parts)
    val shown by remember(clock) { derivedStateOf { latest(clock()) } }
    return shown
}
