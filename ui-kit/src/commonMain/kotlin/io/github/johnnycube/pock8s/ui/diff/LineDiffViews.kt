package io.github.johnnycube.pock8s.ui.diff

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.edit.SideBySide
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.diff_line_added
import io.github.johnnycube.pock8s.ui.resources.diff_line_removed
import io.github.johnnycube.pock8s.ui.resources.diff_line_same
import io.github.johnnycube.pock8s.ui.resources.diff_more_lines
import io.github.johnnycube.pock8s.ui.resources.diff_unchanged_lines
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** Test tags of the line diffs. */
object DiffTags {
    const val LINES: String = "edit-diff-lines"
    const val SIDE: String = "edit-diff-side"
}

// The line diffs of the edit's dry run, of a manifest's apply and of two revisions of a Helm release (M4-1 design 3.7,
// M7-5). The caller draws each line's text ([line]): highlighted like the YAML viewer, every cluster character escaped.

/** The unified line diff, as `diff -u` prints it: `-` removed, `+` added, folded runs of equal lines. */
@Composable
fun UnifiedLineDiff(
    lines: List<DiffLine>,
    truncated: Int,
    modifier: Modifier = Modifier,
    line: @Composable (String) -> AnnotatedString,
) {
    val digits = lines.maxOfOrNull { line -> maxOf(oldOf(line) ?: 0, newOf(line) ?: 0) + 1 }?.toString()?.length ?: 1
    Column(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag(DiffTags.LINES)) {
        lines.forEach { row -> UnifiedRow(row, digits, line) }
        if (truncated > 0) MoreLines(truncated)
    }
}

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

/** The diff in two columns, before and after, a changed line beside its new version. */
@Composable
fun SideBySideLineDiff(
    rows: List<SideBySide>,
    truncated: Int,
    modifier: Modifier = Modifier,
    line: @Composable (String) -> AnnotatedString,
) {
    val mono = Pock8sTheme.type.monoSmall
    val colors = Pock8sTheme.colors
    Column(modifier.fillMaxWidth().testTag(DiffTags.SIDE)) {
        rows.forEach { row ->
            val left = row.left
            if (left is DiffLine.Skipped) {
                Text(
                    stringResource(Res.string.diff_unchanged_lines, left.count),
                    style = mono,
                    color = colors.textMuted,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
                return@forEach
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Half(left?.takeIf { it !is DiffLine.Added }, Modifier.weight(1f), line)
                Half(row.right?.takeIf { it !is DiffLine.Removed }, Modifier.weight(1f), line)
            }
        }
        if (truncated > 0) MoreLines(truncated)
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
