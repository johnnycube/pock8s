package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.edit.ChangeOrigin
import io.github.johnnycube.pock8s.domain.edit.DiffEntry
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.edit_line_added
import io.github.johnnycube.pock8s.feature.detail.generated.edit_line_removed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_line_same
import io.github.johnnycube.pock8s.feature.detail.generated.edit_more_lines
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_changed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_no_longer_applied
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_removed_by_server
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_server
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_yours
import io.github.johnnycube.pock8s.feature.detail.generated.edit_owned_by
import io.github.johnnycube.pock8s.feature.detail.generated.edit_unchanged_lines
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_fields
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_items
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_masked
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_masked_unknown
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_none
import io.github.johnnycube.pock8s.feature.detail.generated.edit_view_list
import io.github.johnnycube.pock8s.feature.detail.generated.edit_view_side
import io.github.johnnycube.pock8s.feature.detail.generated.edit_view_unified
import io.github.johnnycube.pock8s.feature.detail.yaml.MaskedTokens
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlHighlighter
import io.github.johnnycube.pock8s.feature.detail.yaml.render
import io.github.johnnycube.pock8s.feature.detail.yaml.tokenStyles
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val DIFF_LIST_TAG = "edit-diff-list"
internal const val DIFF_LINES_TAG = "edit-diff-lines"
internal const val DIFF_SIDE_TAG = "edit-diff-side"

/**
 * How a masked value stands in the line diff: [marker] in the text the ViewModel diffs, [label] on screen. A text value
 * that holds the marker's characters is quoted by [TreeText] and so ends in a quote; only a masked value ends a line in
 * the bare marker.
 */
internal object MaskedLabel {
    private val MARKER = Regex("(: |- )${MaskedTokens.OPEN}masked:([0-9]+|\\?)${MaskedTokens.CLOSE}$")

    fun marker(length: Int?): String = "${MaskedTokens.MARKER}${length ?: "?"}${MaskedTokens.CLOSE}"

    /** [line] split before its masked value's marker, if it ends in one, and the masked value's length if known. */
    fun parse(line: String): Masked? {
        val match = MARKER.find(line) ?: return null
        return Masked(line.substring(0, match.range.first + 2), match.groupValues[2].toIntOrNull())
    }

    data class Masked(val head: String, val length: Int?)
}

/** A value of the change list or the conflict view, short: a scalar as it is, a map or list by its size. */
@Composable
internal fun valueText(value: FieldNode?): String = when (value) {
    null -> stringResource(Res.string.edit_value_none)
    is FieldNode.Text -> if (value.value.isEmpty()) "\"\"" else value.value
    is FieldNode.Numeric -> value.literal
    is FieldNode.Bool -> value.value.toString()
    FieldNode.Null -> "null"
    is FieldNode.Masked -> value.length?.let { stringResource(Res.string.edit_value_masked, it) }
        ?: stringResource(Res.string.edit_value_masked_unknown)
    is FieldNode.Fields -> stringResource(Res.string.edit_value_fields, value.entries.size)
    is FieldNode.Items -> stringResource(Res.string.edit_value_items, value.values.size)
}

@Composable
internal fun ownersText(owners: List<FieldOwner>): String? = owners.takeIf { it.isNotEmpty() }?.let { list ->
    stringResource(
        Res.string.edit_owned_by,
        list.joinToString { owner -> owner.operation?.let { "${owner.manager} ($it)" } ?: owner.manager },
    )
}

/** The three views of the diff, the side by side one only where the window is wide enough for two columns of YAML. */
@Composable
internal fun DiffViewChooser(view: DiffView, wide: Boolean, onChoose: (DiffView) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            view == DiffView.LIST,
            onClick = { onChoose(DiffView.LIST) },
            label = { Text(stringResource(Res.string.edit_view_list)) },
        )
        FilterChip(
            view == DiffView.UNIFIED || (view == DiffView.SIDE_BY_SIDE && !wide),
            onClick = { onChoose(DiffView.UNIFIED) },
            label = { Text(stringResource(Res.string.edit_view_unified)) },
        )
        if (wide) {
            FilterChip(
                view == DiffView.SIDE_BY_SIDE,
                onClick = { onChoose(DiffView.SIDE_BY_SIDE) },
                label = { Text(stringResource(Res.string.edit_view_side)) },
            )
        }
    }
}

/** The change list: each path, its value before and after, who made the change and who owns the field now. */
@Composable
internal fun ChangeList(entries: List<DiffEntry>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag(DIFF_LIST_TAG), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        entries.forEach { entry -> ChangeRow(entry) }
    }
}

@Composable
private fun ChangeRow(entry: DiffEntry) {
    val colors = Pock8sTheme.colors
    val mono = Pock8sTheme.type.monoSmall
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        UntrustedText(entry.path.text, style = mono.copy(color = colors.text), maxLines = 3)
        BeforeAfter(valueText(entry.before), valueText(entry.after))
        Text(
            when (entry.origin) {
                ChangeOrigin.YOURS -> stringResource(Res.string.edit_origin_yours)
                ChangeOrigin.SERVER -> stringResource(Res.string.edit_origin_server)
                ChangeOrigin.YOURS_CHANGED_BY_SERVER -> stringResource(Res.string.edit_origin_changed)
                ChangeOrigin.NO_LONGER_APPLIED -> stringResource(Res.string.edit_origin_no_longer_applied)
                ChangeOrigin.REMOVED_BY_SERVER -> stringResource(Res.string.edit_origin_removed_by_server)
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
        )
        ownersText(entry.owners)?.let {
            UntrustedText(it, style = MaterialTheme.typography.labelSmall, color = colors.textMuted, maxLines = 2)
        }
    }
}

/** A value before and after, with an arrow between them: a vector, since the bundled fonts have no arrow. */
@Composable
internal fun BeforeAfter(before: String, after: String) {
    val mono = Pock8sTheme.type.monoSmall
    val colors = Pock8sTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        UntrustedText(before, style = mono, color = colors.text, maxLines = 3, modifier = Modifier.weight(1f, fill = false))
        Icon(Pock8sIcons.ChevronRight, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(14.dp))
        UntrustedText(after, style = mono, color = colors.text, maxLines = 3, modifier = Modifier.weight(1f, fill = false))
    }
}

/** One line of the line diff as it is drawn: highlighted like the YAML viewer, every cluster character escaped. */
@Composable
private fun rememberDiffLine(text: String): AnnotatedString {
    val styles = tokenStyles()
    val colors = Pock8sTheme.colors
    val escape = Pock8sTheme.type.monoSmall.toSpanStyle().copy(color = colors.textMuted, background = colors.escapeBackground)
    val maskedStyle = SpanStyle(color = colors.textMuted, background = colors.escapeBackground, fontStyle = FontStyle.Italic)
    val parsed = remember(text) { MaskedLabel.parse(text) }
    val masked = when {
        parsed == null -> null
        parsed.length == null -> stringResource(Res.string.edit_value_masked_unknown)
        else -> stringResource(Res.string.edit_value_masked, parsed.length)
    }
    return remember(text, styles, escape, maskedStyle, masked) {
        val line = render(YamlHighlighter.highlight(listOf(parsed?.head ?: text)).single(), styles, escape)
        if (masked == null) line else buildAnnotatedString {
            append(line)
            withStyle(maskedStyle) { append(masked) }
        }
    }
}

/** The unified line diff, as `diff -u` prints it: `-` removed, `+` added, folded runs of equal lines. */
@Composable
internal fun UnifiedDiff(lines: List<DiffLine>, truncated: Int, modifier: Modifier = Modifier) {
    val digits = lines.maxOfOrNull { line -> maxOf(oldOf(line) ?: 0, newOf(line) ?: 0) + 1 }?.toString()?.length ?: 1
    Column(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag(DIFF_LINES_TAG)) {
        lines.forEach { line -> UnifiedRow(line, digits) }
        if (truncated > 0) MoreLines(truncated)
    }
}

@Composable
private fun UnifiedRow(line: DiffLine, digits: Int) {
    val mono = Pock8sTheme.type.monoSmall
    val colors = Pock8sTheme.colors
    if (line is DiffLine.Skipped) {
        Text(
            stringResource(Res.string.edit_unchanged_lines, line.count),
            style = mono,
            color = colors.textMuted,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        return
    }
    val (sign, background) = signOf(line)
    val text = rememberDiffLine(textOf(line))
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
internal fun SideBySideDiff(rows: List<SideBySide>, truncated: Int, modifier: Modifier = Modifier) {
    val mono = Pock8sTheme.type.monoSmall
    val colors = Pock8sTheme.colors
    Column(modifier.fillMaxWidth().testTag(DIFF_SIDE_TAG)) {
        rows.forEach { row ->
            val left = row.left
            if (left is DiffLine.Skipped) {
                Text(
                    stringResource(Res.string.edit_unchanged_lines, left.count),
                    style = mono,
                    color = colors.textMuted,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
                return@forEach
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Half(left?.takeIf { it !is DiffLine.Added }, Modifier.weight(1f))
                Half(row.right?.takeIf { it !is DiffLine.Removed }, Modifier.weight(1f))
            }
        }
        if (truncated > 0) MoreLines(truncated)
    }
}

@Composable
private fun Half(line: DiffLine?, modifier: Modifier) {
    val mono = Pock8sTheme.type.monoSmall
    val colors = Pock8sTheme.colors
    if (line == null) {
        Text("", style = mono, modifier = modifier)
        return
    }
    val (sign, background) = signOf(line)
    val text = rememberDiffLine(textOf(line))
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
    is DiffLine.Removed -> stringResource(Res.string.edit_line_removed, line.old + 1, shown)
    is DiffLine.Added -> stringResource(Res.string.edit_line_added, line.new + 1, shown)
    is DiffLine.Same -> stringResource(Res.string.edit_line_same, line.new + 1, shown)
    is DiffLine.Skipped -> shown
}

@Composable
private fun MoreLines(count: Int) {
    Text(stringResource(Res.string.edit_more_lines, count), style = Pock8sTheme.type.monoSmall, color = Pock8sTheme.colors.textMuted)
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
        is DiffLine.Removed -> "-" to colors.status(HealthState.FAILED).copy(alpha = TINT)
        is DiffLine.Added -> "+" to colors.status(HealthState.HEALTHY).copy(alpha = TINT)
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

private const val TINT = 0.16f
