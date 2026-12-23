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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.model.Usage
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
import io.github.johnnycube.pock8s.feature.resources.generated.header_cpu
import io.github.johnnycube.pock8s.feature.resources.generated.header_from_descriptor
import io.github.johnnycube.pock8s.feature.resources.generated.header_memory
import io.github.johnnycube.pock8s.feature.resources.generated.header_replaced
import io.github.johnnycube.pock8s.feature.resources.generated.header_status
import io.github.johnnycube.pock8s.feature.resources.generated.sort_ascending
import io.github.johnnycube.pock8s.feature.resources.generated.sort_descending
import io.github.johnnycube.pock8s.feature.resources.generated.sort_not_sorted
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.metrics.UsageFormat
import io.github.johnnycube.pock8s.ui.metrics.usageCellText
import io.github.johnnycube.pock8s.ui.metrics.usageShortText
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.status.statusWord
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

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
internal fun TwoLineRow(
    row: RowModel,
    drills: Boolean,
    selected: Boolean,
    callbacks: RowCallbacks,
    modifier: Modifier = Modifier,
    usage: Usage? = null,
) {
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
                        // The cluster's words give way first, so the usage after them is never cut.
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                }
                // metrics-server's usage (M7-3): numbers the app formats, after the cluster's words.
                usage?.let {
                    val spoken = usageCellText(it)
                    Text(
                        " · " + usageShortText(it),
                        modifier = Modifier.testTag(USAGE_CELL_TAG).semantics { contentDescription = spoken },
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                        maxLines = 1,
                        softWrap = false,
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

/**
 * The Age column from the server is text (`14d`); sorting it means sorting by creation time. A descriptor's column sorts
 * by its own typed cells, whatever its name.
 */
internal fun sortKeyOf(column: ColumnModel): SortKey = when {
    column.descriptor -> column.sortKey
    column.name.equals("name", ignoreCase = true) -> SortKey.Name
    column.name.equals("age", ignoreCase = true) -> SortKey.Age
    else -> column.sortKey
}

private val StatusWeight = 1.6f
private val UsageWeight = 0.9f

internal const val USAGE_CELL_TAG = "usage-cell"

/** Sortable headers (spec, "Adaptive layout": full table with sortable headers on expanded windows). */
@Composable
internal fun TableHeader(
    columns: List<ColumnModel>,
    visible: List<Int>,
    sort: SortOrder,
    drills: Boolean,
    onSort: (SortKey) -> Unit,
    modifier: Modifier = Modifier,
    usageColumn: Boolean = false,
) {
    Row(
        modifier.fillMaxWidth().height(40.dp).padding(start = 12.dp, end = if (drills) InfoZoneWidth + 1.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderCell(stringResource(Res.string.header_status), SortKey.Health, sort, onSort, Modifier.weight(StatusWeight))
        visible.forEach { index ->
            val column = columns[index]
            val marker = when {
                column.descriptor -> stringResource(Res.string.header_from_descriptor)
                column.replacedBy != null -> stringResource(Res.string.header_replaced, spokenName(column.replacedBy))
                else -> null
            }
            HeaderCell(
                column.name,
                sortKeyOf(column),
                sort,
                onSort,
                Modifier.weight(weightOf(column)),
                column.numeric,
                marker,
                muted =
                column.replacedBy != null,
            )
        }
        if (usageColumn) {
            // Not sortable: metrics-server's values come and go with each read, and a sort on them would reorder the rows
            // every 20 seconds under the finger.
            listOf(Res.string.header_cpu, Res.string.header_memory).forEach { name ->
                Text(
                    stringResource(name),
                    modifier = Modifier.weight(UsageWeight).padding(horizontal = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = Pock8sTheme.colors.textMuted,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/**
 * A column name from a cluster or a descriptor as it may be spoken in a state description, which `UntrustedText` does
 * not draw: capped as a descriptor's names are, with bidi and control characters spelled out as on screen (A2 review L4).
 */
internal fun spokenName(name: String): String =
    UntrustedString.of(name, maxLength = SPOKEN_NAME_LIMIT).let { if (it.omitted > 0) it.visibleText + "…" else it.visibleText }

/** A descriptor's column names are at most 40 characters; a server's may be longer, and are cut here. */
private const val SPOKEN_NAME_LIMIT = 40

@Composable
private fun RowScope.HeaderCell(
    name: String,
    key: SortKey,
    sort: SortOrder,
    onSort: (SortKey) -> Unit,
    modifier: Modifier,
    numeric: Boolean = false,
    /** Where a column comes from when it is not simply the server's: said in words, and marked with the descriptor's icon. */
    marker: String? = null,
    muted: Boolean = false,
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
            .semantics { stateDescription = if (marker == null) state else "$state, $marker" }
            .padding(horizontal = 6.dp),
        contentAlignment = if (numeric) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        val color = if (active) Pock8sTheme.colors.text else Pock8sTheme.colors.textMuted
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp, if (numeric) Alignment.End else Alignment.Start),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The descriptor's icon, as on its badge; the words are in the state description, so the icon is not alone.
            if (marker !=
                null
            ) {
                Icon(Pock8sIcons.Kind, contentDescription = null, tint = Pock8sTheme.colors.textMuted, modifier = Modifier.size(14.dp))
            }
            UntrustedText(
                name,
                Modifier.weight(1f, fill = false),
                style = if (muted) {
                    MaterialTheme.typography.labelLarge.copy(
                        fontStyle = FontStyle.Italic,
                    )
                } else {
                    MaterialTheme.typography.labelLarge
                },
                color = color,
            )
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
    now: Instant = Instant.DISTANT_PAST,
    usageColumn: Boolean = false,
    usage: Usage? = null,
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
            val isName = !column.descriptor && column.name.equals("name", ignoreCase = true)
            Box(
                Modifier.weight(weightOf(column)).padding(horizontal = 6.dp),
                contentAlignment = if (column.numeric) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                val time = row.times[index]
                val text = when {
                    isName -> row.ref.name
                    time != null -> formatAge(time, now)
                    else -> row.cells.getOrElse(index) { "" }
                }
                val style = if (isName) Pock8sTheme.type.mono else MaterialTheme.typography.bodyMedium
                // A descriptor's status column shows its word only: whether True is good depends on the condition
                // (`Stalled=True` is not), and the row's own glyph already says the state (A2 review L1).
                UntrustedText(text, style = style)
            }
        }
        if (usageColumn) {
            listOf(usage?.let { UsageFormat.cpu(it.cpuNanocores) }, usage?.let { UsageFormat.memory(it.memoryBytes) }).forEach { value ->
                Box(Modifier.weight(UsageWeight).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterEnd) {
                    // No value is an empty cell, never a zero.
                    Text(
                        value.orEmpty(),
                        modifier = Modifier.testTag(USAGE_CELL_TAG),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                    )
                }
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
