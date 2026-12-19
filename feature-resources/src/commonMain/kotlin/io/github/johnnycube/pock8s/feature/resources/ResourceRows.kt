package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.actions_hint
import io.github.johnnycube.pock8s.feature.resources.generated.details_hint
import io.github.johnnycube.pock8s.feature.resources.generated.drill_containers
import io.github.johnnycube.pock8s.feature.resources.generated.drill_hint_containers
import io.github.johnnycube.pock8s.feature.resources.generated.drill_hint_jobs
import io.github.johnnycube.pock8s.feature.resources.generated.drill_hint_namespace
import io.github.johnnycube.pock8s.feature.resources.generated.drill_hint_pods
import io.github.johnnycube.pock8s.feature.resources.generated.drill_jobs
import io.github.johnnycube.pock8s.feature.resources.generated.drill_namespace
import io.github.johnnycube.pock8s.feature.resources.generated.drill_pods
import io.github.johnnycube.pock8s.feature.resources.generated.header_status
import io.github.johnnycube.pock8s.feature.resources.generated.sort_ascending
import io.github.johnnycube.pock8s.feature.resources.generated.sort_descending
import io.github.johnnycube.pock8s.feature.resources.generated.sort_not_sorted
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.status.statusWord
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Callbacks of one row, created once per list so rows can skip recomposition. */
internal class RowCallbacks(
    val onBody: (RowModel) -> Unit,
    val onInfo: (RowModel) -> Unit,
    val onActions: (RowModel) -> Unit,
)

internal fun rowTag(key: String): String = "row:$key"

/** Spoken and shown names of where a body tap leads, per kind (spec, "Row interaction" table). */
internal fun drillWords(kind: GroupKind): Pair<StringResource, StringResource> = when (kind) {
    GroupKind.POD -> Res.string.drill_containers to Res.string.drill_hint_containers
    GroupKind.CRON_JOB -> Res.string.drill_jobs to Res.string.drill_hint_jobs
    GroupKind.NAMESPACE -> Res.string.drill_namespace to Res.string.drill_hint_namespace
    else -> Res.string.drill_pods to Res.string.drill_hint_pods
}

/**
 * The phone row: 56dp, two lines. Line one: status glyph, monospace name, primary value. Line two: the status word,
 * then restarts, age, node. The word is never left out, so status does not depend on colour.
 */
@Composable
internal fun TwoLineRow(row: RowModel, drills: Boolean, selected: Boolean, callbacks: RowCallbacks, modifier: Modifier = Modifier) {
    val (_, drillHint) = drillWords(row.ref.kind)
    RowTargets(
        drills = drills,
        selected = selected,
        height = 56.dp,
        drillLabel = stringResource(drillHint),
        detailsLabel = stringResource(Res.string.details_hint),
        actionsLabel = stringResource(Res.string.actions_hint),
        onBody = { callbacks.onBody(row) },
        onInfo = { callbacks.onInfo(row) },
        onActions = { callbacks.onActions(row) },
        modifier = modifier.testTag(rowTag(row.key)),
    ) {
        Spacer(Modifier.width(12.dp))
        StatusGlyph(row.health)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                UntrustedText(
                    row.ref.name,
                    modifier = Modifier.weight(1f),
                    style = Pock8sTheme.type.mono,
                )
                row.primary?.let {
                    Spacer(Modifier.width(8.dp))
                    UntrustedText(it, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                UntrustedText(
                    row.reason ?: statusWord(row.health),
                    style = MaterialTheme.typography.bodySmall,
                    // On the tint of the selected row a status colour falls under 4.5:1; the glyph beside it keeps the colour.
                    color = if (selected) Pock8sTheme.colors.text else Pock8sTheme.colors.status(row.health),
                )
                if (row.secondary.isNotEmpty()) {
                    UntrustedText(
                        row.secondary.joinToString(prefix = " · ", separator = " · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                }
            }
        }
    }
}

/** Width weights of table columns: the name gets room, numbers stay narrow. */
private fun weightOf(column: ColumnModel): Float = when {
    column.name.equals("name", ignoreCase = true) -> 2.4f
    column.numeric -> 0.8f
    else -> 1.2f
}

/** The Age column from the server is text (`14d`); sorting it means sorting by creation time. */
internal fun sortKeyOf(column: ColumnModel): SortKey = when {
    column.name.equals("name", ignoreCase = true) -> SortKey.Name
    column.name.equals("age", ignoreCase = true) -> SortKey.Age
    else -> column.sortKey
}

private val StatusWeight = 1.6f

/** Sortable headers (spec, "Adaptive layout": full table with sortable headers on expanded windows). */
@Composable
internal fun TableHeader(
    columns: List<ColumnModel>,
    visible: List<Int>,
    sort: SortOrder,
    drills: Boolean,
    onSort: (SortKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().height(40.dp).padding(start = 12.dp, end = if (drills) InfoZoneWidth + 1.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderCell(stringResource(Res.string.header_status), SortKey.Health, sort, onSort, Modifier.weight(StatusWeight))
        visible.forEach { index ->
            val column = columns[index]
            HeaderCell(column.name, sortKeyOf(column), sort, onSort, Modifier.weight(weightOf(column)), column.numeric)
        }
    }
}

@Composable
private fun RowScope.HeaderCell(
    name: String,
    key: SortKey,
    sort: SortOrder,
    onSort: (SortKey) -> Unit,
    modifier: Modifier,
    numeric: Boolean = false,
) {
    val active = sort.key == key
    val state = stringResource(
        when {
            !active -> Res.string.sort_not_sorted
            sort.descending -> Res.string.sort_descending
            else -> Res.string.sort_ascending
        },
    )
    Box(
        modifier
            .fillMaxHeight()
            .clickable(role = Role.Button) { onSort(key) }
            .semantics { stateDescription = state }
            .padding(horizontal = 6.dp),
        contentAlignment = if (numeric) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        val color = if (active) Pock8sTheme.colors.text else Pock8sTheme.colors.textMuted
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp, if (numeric) Alignment.End else Alignment.Start),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UntrustedText(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = color)
            // The state description already says the direction; the chevron shows it without relying on the colour.
            if (active) SortDirectionIcon(sort.descending, contentDescription = null, tint = color)
        }
    }
}

/**
 * Up for ascending, down for descending. A vector, not a triangle character: the bundled fonts have none, and a system
 * font's triangle differs per platform (BundledGlyphsTest in ui-kit).
 */
@Composable
internal fun SortDirectionIcon(descending: Boolean, contentDescription: String?, tint: Color, modifier: Modifier = Modifier) {
    Icon(if (descending) Pock8sIcons.ChevronDown else Pock8sIcons.ChevronUp, contentDescription, modifier.size(16.dp), tint)
}

/** One table row on wide windows. Same two targets and the same sheet as the phone row. */
@Composable
internal fun TableRow(
    row: RowModel,
    columns: List<ColumnModel>,
    visible: List<Int>,
    drills: Boolean,
    selected: Boolean,
    callbacks: RowCallbacks,
    modifier: Modifier = Modifier,
) {
    val (_, drillHint) = drillWords(row.ref.kind)
    RowTargets(
        drills = drills,
        selected = selected,
        height = 48.dp,
        drillLabel = stringResource(drillHint),
        detailsLabel = stringResource(Res.string.details_hint),
        actionsLabel = stringResource(Res.string.actions_hint),
        onBody = { callbacks.onBody(row) },
        onInfo = { callbacks.onInfo(row) },
        onActions = { callbacks.onActions(row) },
        modifier = modifier.testTag(rowTag(row.key)),
    ) {
        Spacer(Modifier.width(12.dp))
        StatusBadge(
            row.health,
            reason = row.reason,
            modifier = Modifier.weight(StatusWeight).padding(horizontal = 6.dp),
            style = MaterialTheme.typography.bodySmall,
        )
        visible.forEach { index ->
            val column = columns[index]
            val isName = column.name.equals("name", ignoreCase = true)
            Box(
                Modifier.weight(weightOf(column)).padding(horizontal = 6.dp),
                contentAlignment = if (column.numeric) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                UntrustedText(
                    if (isName) row.ref.name else row.cells.getOrElse(index) { "" },
                    style = if (isName) {
                        Pock8sTheme.type.mono
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                )
            }
        }
    }
}

/** A status glyph that stands alone, for headers of states. Spoken as the state's word. */
@Composable
internal fun StateGlyph(state: HealthState) {
    val word = statusWord(state)
    StatusGlyph(state, Modifier.semantics { contentDescription = word }, size = 32.dp)
}

/** Centred text block for empty, syncing and failure states. */
@Composable
internal fun StateText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
}
