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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.edit.ChangeOrigin
import io.github.johnnycube.pock8s.domain.edit.DiffEntry
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.edit.SideBySide
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.edit_from_to
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_changed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_no_longer_applied
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_removed_by_server
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_server
import io.github.johnnycube.pock8s.feature.detail.generated.edit_origin_yours
import io.github.johnnycube.pock8s.feature.detail.generated.edit_owned_by
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_fields
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_items
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_masked
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_masked_unknown
import io.github.johnnycube.pock8s.feature.detail.generated.edit_value_none
import io.github.johnnycube.pock8s.feature.detail.generated.edit_view_list
import io.github.johnnycube.pock8s.feature.detail.generated.edit_view_side
import io.github.johnnycube.pock8s.feature.detail.generated.edit_view_unified
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.diff.DiffTags
import io.github.johnnycube.pock8s.ui.diff.SideBySideLineDiff
import io.github.johnnycube.pock8s.ui.diff.UnifiedLineDiff
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.drawnWords
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.yaml.MaskedTokens
import io.github.johnnycube.pock8s.ui.yaml.YamlHighlighter
import io.github.johnnycube.pock8s.ui.yaml.render
import io.github.johnnycube.pock8s.ui.yaml.tokenStyles
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal const val DIFF_LIST_TAG = "edit-diff-list"
internal const val DIFF_LINES_TAG = DiffTags.LINES
internal const val DIFF_SIDE_TAG = DiffTags.SIDE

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
    is FieldNode.Masked -> value.length?.let { pluralStringResource(Res.plurals.edit_value_masked, it, it) }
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
        ToggleChip(
            view == DiffView.LIST,
            onClick = { onChoose(DiffView.LIST) },
            label = { Text(stringResource(Res.string.edit_view_list)) },
        )
        ToggleChip(
            view == DiffView.UNIFIED || (view == DiffView.SIDE_BY_SIDE && !wide),
            onClick = { onChoose(DiffView.UNIFIED) },
            label = { Text(stringResource(Res.string.edit_view_unified)) },
        )
        if (wide) {
            ToggleChip(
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
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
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

/**
 * A value before and after, with an arrow between them: a vector, since the bundled fonts have no arrow. A screen reader hears
 * "from 2 to 3", as the arrow has no words.
 */
@Composable
internal fun BeforeAfter(before: String, after: String) {
    val mono = Pock8sTheme.type.monoSmall
    val colors = Pock8sTheme.colors
    val spoken = stringResource(Res.string.edit_from_to, drawnWords(before), drawnWords(after))
    Row(
        Modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UntrustedText(before, style = mono, color = colors.text, maxLines = 3, modifier = Modifier.weight(1f, fill = false))
        Icon(Pock8sIcons.ChevronRight, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(14.dp))
        UntrustedText(after, style = mono, color = colors.text, maxLines = 3, modifier = Modifier.weight(1f, fill = false))
    }
}

/** One line of the line diff as it is drawn: highlighted like the YAML viewer, every cluster character escaped. */
@Composable
internal fun rememberDiffLine(text: String): AnnotatedString {
    val styles = tokenStyles()
    val colors = Pock8sTheme.colors
    val escape = Pock8sTheme.type.monoSmall.toSpanStyle().copy(color = colors.text, background = colors.escapeBackground)
    val maskedStyle = SpanStyle(color = colors.text, background = colors.escapeBackground, fontStyle = FontStyle.Italic)
    val parsed = remember(text) { MaskedLabel.parse(text) }
    val masked = when {
        parsed == null -> null
        parsed.length == null -> stringResource(Res.string.edit_value_masked_unknown)
        else -> pluralStringResource(Res.plurals.edit_value_masked, parsed.length, parsed.length)
    }
    return remember(text, styles, escape, maskedStyle, masked) {
        val line = render(YamlHighlighter.highlight(listOf(parsed?.head ?: text)).single(), styles, escape)
        if (masked == null) {
            line
        } else {
            buildAnnotatedString {
                append(line)
                withStyle(maskedStyle) { append(masked) }
            }
        }
    }
}

/** The unified line diff of the edit and the apply, a masked value drawn by its label. */
@Composable
internal fun UnifiedDiff(lines: List<DiffLine>, truncated: Int, modifier: Modifier = Modifier) {
    UnifiedLineDiff(lines, truncated, modifier) { rememberDiffLine(it) }
}

/** The side by side diff of the edit and the apply, a masked value drawn by its label. */
@Composable
internal fun SideBySideDiff(rows: List<SideBySide>, truncated: Int, modifier: Modifier = Modifier) {
    SideBySideLineDiff(rows, truncated, modifier) { rememberDiffLine(it) }
}
