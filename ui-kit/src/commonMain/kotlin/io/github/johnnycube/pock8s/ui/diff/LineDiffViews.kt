package io.github.johnnycube.pock8s.ui.diff

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.edit.SideBySide
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.diff_line_added
import io.github.johnnycube.pock8s.ui.resources.diff_line_removed
import io.github.johnnycube.pock8s.ui.resources.diff_line_same
import io.github.johnnycube.pock8s.ui.resources.diff_more_lines
import io.github.johnnycube.pock8s.ui.resources.diff_show_more
import io.github.johnnycube.pock8s.ui.resources.diff_unchanged_lines
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Test tags of the line diffs. */
object DiffTags {
    const val LINES: String = "edit-diff-lines"
    const val SIDE: String = "edit-diff-side"

    /** Shows the next lines of a long diff. */
    const val MORE: String = "edit-diff-more"
}

// The line diffs of the edit's dry run, of a manifest's apply and of two revisions of a Helm release (M4-1 design 3.7,
// M7-5). The caller draws each line's text ([line]): highlighted like the YAML viewer, every cluster character escaped.

// Inside a page that scrolls as a whole (the edit, the apply) a diff draws [PART] lines and more on the user's tap; in a lazy
// list (Helm) it is one item per line. Either way a diff of 3,000 lines never composes in one frame.

/**
 * The unified line diff, as `diff -u` prints it: `-` removed, `+` added, folded runs of equal lines. The first [PART] lines,
 * then a button that says how many are left and shows the next.
 */
@Composable
fun UnifiedLineDiff(
    lines: List<DiffLine>,
    truncated: Int,
    modifier: Modifier = Modifier,
    line: @Composable (String) -> AnnotatedString,
) {
    val digits = remember(lines) { gutterDigits(lines) }
    var shown by rememberSaveable(lines.size) { mutableIntStateOf(PART) }
    Column(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag(DiffTags.LINES)) {
            for (index in 0 until minOf(shown, lines.size)) UnifiedRow(lines[index], digits, line)
        }
        Rest(lines.size - shown, truncated) { shown += PART }
    }
}

/**
 * The unified diff as items of the caller's lazy list, one per line. [sideways] moves them together to the end of a long
 * line; remember one per diff.
 */
fun LazyListScope.unifiedLineDiff(
    lines: List<DiffLine>,
    truncated: Int,
    sideways: SidewaysScroll,
    line: @Composable (String) -> AnnotatedString,
) {
    val digits = gutterDigits(lines)
    items(lines.size, key = { "diff:$it" }, contentType = { "diff" }) { index ->
        Box(Modifier.fillMaxWidth().scrollable(sideways.state, Orientation.Horizontal).movedBy(sideways)) {
            UnifiedRow(lines[index], digits, line)
        }
    }
    if (truncated > 0) item(key = "diff-more") { MoreLines(truncated) }
}

/** How far the lines of one diff are moved to the left, all by the same: in a lazy list no line knows the widest one. */
@Stable
class SidewaysScroll {
    internal var offset by mutableFloatStateOf(0f)
        private set
    private var widest = 0
    private var room = 0

    internal val state = ScrollableState { delta ->
        val before = offset
        offset = (before - delta).coerceIn(0f, (widest - room).coerceAtLeast(0).toFloat())
        before - offset
    }

    /** A line was measured: the diff moves as far as the widest line seen so far needs. */
    internal fun measured(width: Int, room: Int) {
        widest = maxOf(widest, width)
        this.room = room
    }
}

private fun Modifier.movedBy(sideways: SidewaysScroll): Modifier = clipToBounds().layout { measurable, constraints ->
    val line = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
    val room = constraints.constrainWidth(line.width)
    sideways.measured(line.width, room)
    layout(room, line.height) { line.place(-sideways.offset.roundToInt(), 0) }
}

private fun gutterDigits(lines: List<DiffLine>): Int =
    lines.maxOfOrNull { line -> maxOf(oldOf(line) ?: 0, newOf(line) ?: 0) + 1 }?.toString()?.length ?: 1

@Composable
private fun UnifiedRow(line: DiffLine, digits: Int, render: @Composable (String) -> AnnotatedString) {
    val mono = Pock8sTheme.type.monoSmall
    val colors = Pock8sTheme.colors
    if (line is DiffLine.Skipped) {
        Text(
            stringResource(Res.string.diff_unchanged_lines, line.count),
            style = mono,
            color = colors.textMuted,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        return
    }
    val (sign, background) = signOf(line)
    val text = render(textOf(line))
    val spoken = spokenLine(line, text.text)
    Row(Modifier.background(background).clearAndSetSemantics { contentDescription = spoken }) {
        Gutter(oldOf(line), digits)
        Gutter(newOf(line), digits)
        Text(sign, style = mono, color = colors.textMuted, modifier = Modifier.width(16.dp), textAlign = TextAlign.Center)
        Text(text, style = mono.copy(color = colors.text), softWrap = false)
    }
}

/** The diff in two columns, before and after, a changed line beside its new version; in parts, as [UnifiedLineDiff]. */
@Composable
fun SideBySideLineDiff(
    rows: List<SideBySide>,
    truncated: Int,
    modifier: Modifier = Modifier,
    line: @Composable (String) -> AnnotatedString,
) {
    var shown by rememberSaveable(rows.size) { mutableIntStateOf(PART) }
    Column(modifier.fillMaxWidth().testTag(DiffTags.SIDE)) {
        for (index in 0 until minOf(shown, rows.size)) SideBySideRow(rows[index], line)
        Rest(rows.size - shown, truncated) { shown += PART }
    }
}

/** The two columns as items of the caller's lazy list, one per row. */
fun LazyListScope.sideBySideLineDiff(rows: List<SideBySide>, truncated: Int, line: @Composable (String) -> AnnotatedString) {
    items(rows.size, key = { "diff-side:$it" }, contentType = { "diff-side" }) { index -> SideBySideRow(rows[index], line) }
    if (truncated > 0) item(key = "diff-more") { MoreLines(truncated) }
}

@Composable
private fun SideBySideRow(row: SideBySide, line: @Composable (String) -> AnnotatedString) {
    val left = row.left
    if (left is DiffLine.Skipped) {
        Text(
            stringResource(Res.string.diff_unchanged_lines, left.count),
            style = Pock8sTheme.type.monoSmall,
            color = Pock8sTheme.colors.textMuted,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Half(left?.takeIf { it !is DiffLine.Added }, Modifier.weight(1f), line)
        Half(row.right?.takeIf { it !is DiffLine.Removed }, Modifier.weight(1f), line)
    }
}

@Composable
private fun Half(line: DiffLine?, modifier: Modifier, render: @Composable (String) -> AnnotatedString) {
    val mono = Pock8sTheme.type.monoSmall
    val colors = Pock8sTheme.colors
    if (line == null) {
        Text("", style = mono, modifier = modifier)
        return
    }
    val (sign, background) = signOf(line)
    val text = render(textOf(line))
    val spoken = spokenLine(line, text.text)
    Row(modifier.background(background).clearAndSetSemantics { contentDescription = spoken }) {
        Gutter(oldOf(line) ?: newOf(line), 4)
        Text(sign, style = mono, color = colors.textMuted, modifier = Modifier.width(16.dp), textAlign = TextAlign.Center)
        Text(text, style = mono.copy(color = colors.text), maxLines = 1, softWrap = false)
    }
}

/**
 * One diff line as TalkBack reads it, a node of its own: "Removed, line 8: replicas: 2" (A4 UX review), in place of a
 * sign, two numbers and the text read one by one. [shown] is the line as drawn, cluster characters already escaped.
 */
@Composable
private fun spokenLine(line: DiffLine, shown: String): String = when (line) {
    is DiffLine.Removed -> stringResource(Res.string.diff_line_removed, line.old + 1, shown)
    is DiffLine.Added -> stringResource(Res.string.diff_line_added, line.new + 1, shown)
    is DiffLine.Same -> stringResource(Res.string.diff_line_same, line.new + 1, shown)
    is DiffLine.Skipped -> shown
}

/** After the lines drawn: the button for the next ones while [left] are not drawn, then what the diff itself left out. */
@Composable
private fun Rest(left: Int, truncated: Int, onMore: () -> Unit) {
    if (left > 0) {
        TextAction(onClick = onMore, modifier = Modifier.testTag(DiffTags.MORE)) {
            Text(stringResource(Res.string.diff_show_more, minOf(PART, left), left))
        }
    } else if (truncated > 0) {
        MoreLines(truncated)
    }
}

/** Lines composed at once: several screens of them, and a small part of what would hold up a phone. */
private const val PART = 250

@Composable
private fun MoreLines(count: Int) {
    Text(stringResource(Res.string.diff_more_lines, count), style = Pock8sTheme.type.monoSmall, color = Pock8sTheme.colors.textMuted)
}

@Composable
private fun Gutter(number: Int?, digits: Int) {
    Text(
        number?.let { (it + 1).toString() }.orEmpty().padStart(digits),
        style = Pock8sTheme.type.monoSmall,
        color = Pock8sTheme.colors.textMuted,
        modifier = Modifier.padding(end = 6.dp),
    )
}

/** The sign and the tint of a line: the sign says it without colour (spec: never by colour alone). */
@Composable
private fun signOf(line: DiffLine): Pair<String, Color> {
    val colors = Pock8sTheme.colors
    return when (line) {
        is DiffLine.Removed -> "-" to colors.lineTint(HealthState.FAILED)
        is DiffLine.Added -> "+" to colors.lineTint(HealthState.HEALTHY)
        else -> " " to Color.Transparent
    }
}

private fun oldOf(line: DiffLine): Int? = when (line) {
    is DiffLine.Same -> line.old
    is DiffLine.Removed -> line.old
    else -> null
}

private fun newOf(line: DiffLine): Int? = when (line) {
    is DiffLine.Same -> line.new
    is DiffLine.Added -> line.new
    else -> null
}

private fun textOf(line: DiffLine): String = when (line) {
    is DiffLine.Same -> line.text
    is DiffLine.Removed -> line.text
    is DiffLine.Added -> line.text
    is DiffLine.Skipped -> ""
}
