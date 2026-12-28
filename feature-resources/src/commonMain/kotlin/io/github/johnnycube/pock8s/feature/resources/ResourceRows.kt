package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import io.github.johnnycube.pock8s.feature.resources.generated.sort_no_usage
import io.github.johnnycube.pock8s.feature.resources.generated.sort_not_sorted
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.metrics.UsageFormat
import io.github.johnnycube.pock8s.ui.metrics.usageCellText
import io.github.johnnycube.pock8s.ui.metrics.usageShortText
import io.github.johnnycube.pock8s.ui.speech.keptWhileRead
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenCpu
import io.github.johnnycube.pock8s.ui.speech.spokenMemory
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.status.stateBeside
import io.github.johnnycube.pock8s.ui.status.statusWord
import io.github.johnnycube.pock8s.ui.text.NAME_LINES
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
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

/** For a row that draws no running time. One object: [Instant.DISTANT_PAST] is a new one each time, for which no row was skipped. */
internal val NoTick: Instant = Instant.DISTANT_PAST

internal fun rowTag(key: String): String = "row:$key"

/** Spoken and shown names of where a body tap leads, per kind (spec, "Row interaction" table). */
internal fun drillWords(kind: GroupKind): Pair<StringResource, StringResource> = when (kind) {
    GroupKind.POD -> Res.string.drill_containers to Res.string.drill_hint_containers
    GroupKind.CRON_JOB -> Res.string.drill_jobs to Res.string.drill_hint_jobs
    GroupKind.NAMESPACE -> Res.string.drill_namespace to Res.string.drill_hint_namespace
    else -> Res.string.drill_pods to Res.string.drill_hint_pods
}

/** Row heights at the normal font size; larger text makes a row taller. */
internal val TwoLineRowHeight = 56.dp
internal val TableRowHeight = 48.dp
internal val TableHeaderHeight = Dimensions.MinTouchTarget

/** Between a row's edge and its text, where the text decides the height. */
internal val RowTextPadding = 4.dp

/**
 * A row of the list, with the same two targets and the same sheet as a phone's row and as a table's. The targets are one
 * control in both, so a row keeps the keyboard's focus when the table gives way to the phone's rows beside an opened object.
 *
 * It gets what it draws and not the list's state, which changes with every tick: a row that stays as it was is skipped.
 */
@Composable
internal fun ListRow(
    row: RowModel,
    columns: List<ColumnModel>,
    presentation: Presentation,
    drills: Boolean,
    selected: Boolean,
    callbacks: RowCallbacks,
    modifier: Modifier = Modifier,
    now: Instant = NoTick,
    usageColumn: Boolean = false,
    usage: Usage? = null,
    health: Boolean = true,
) {
    val (_, drillHint) = drillWords(row.ref.kind)
    RowTargets(
        drills = drills,
        selected = selected,
        minHeight = if (presentation is Presentation.Table) TableRowHeight else TwoLineRowHeight,
        drillLabel = stringResource(drillHint),
        detailsLabel = stringResource(Res.string.details_hint),
        actionsLabel = stringResource(Res.string.actions_hint),
        onBody = { callbacks.onBody(row) },
        onInfo = { callbacks.onInfo(row) },
        onActions = { callbacks.onActions(row) },
        modifier = modifier.testTag(rowTag(row.key)),
        place = rowTag(row.key),
    ) {
        when (presentation) {
            Presentation.TwoLine -> TwoLineCells(row, selected, usage, health)
            is Presentation.Table -> TableCells(row, columns, presentation.fit, now, usageColumn, usage, health)
        }
    }
}

/**
 * The phone row: 56dp, two lines. Line one: status glyph, monospace name, primary value. Line two: the status word,
 * then restarts, age, node. The word is never left out, so status does not depend on colour. A row without health has
 * neither; [health] false says that no row of the list has it, so none keeps room for a glyph.
 *
 * At a large font size a phone's line holds half as much, so the name wraps, the status has a line of its own, and the
 * columns follow under it.
 */
@Composable
private fun RowScope.TwoLineCells(row: RowModel, selected: Boolean, usage: Usage?, health: Boolean) {
    if (health) {
        Spacer(Modifier.width(12.dp))
        Box(Modifier.width(16.dp.scaledLikeText())) { row.health?.let { StateMark(it, row.reason) } }
        Spacer(Modifier.width(8.dp))
    } else {
        Spacer(Modifier.width(16.dp))
    }
    Column(Modifier.weight(1f).padding(end = if (largeFont()) 2.dp else 8.dp, top = RowTextPadding, bottom = RowTextPadding)) {
        if (largeFont()) WrappedLines(row, selected, usage) else TwoLines(row, selected, usage)
    }
}

/** The row's glyph. Beside another [reason] of the server it says the state's word to a screen reader, as [StatusBadge] does. */
@Composable
private fun StateMark(health: HealthState, reason: String?) {
    val beside = reason?.let { stateBeside(it, statusWord(health)) }
    StatusGlyph(health, if (beside != null) Modifier.semantics { stateDescription = beside } else Modifier)
}

@Composable
private fun TwoLines(row: RowModel, selected: Boolean, usage: Usage?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        UntrustedText(
            row.ref.name,
            modifier = Modifier.weight(1f),
            style = Pock8sTheme.type.mono,
        )
        if (row.primary != null) {
            Spacer(Modifier.width(8.dp))
            RunningText(
                rowTag(row.key),
                runs = row.primarySince != null,
                parts = { tick -> listOfNotNull(row.primaryNow(tick != null)) },
                columns = listOf(row.primaryColumn),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            )
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The cluster's words give way first, and the state before them only after that, so the usage is never cut.
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            row.health?.let { StatusLine(it, row.reason, selected) }
            if (row.secondary.isNotEmpty()) {
                RunningText(
                    rowTag(row.key),
                    runs = row.secondarySince.isNotEmpty(),
                    parts = { tick -> row.secondaryNow(tick != null) },
                    columns = row.secondaryColumns,
                    prefix = if (row.health == null) "" else " · ",
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                )
            }
        }
        usage?.let { UsageLine(rowTag(row.key), it, prefix = if (row.health == null && row.secondary.isEmpty()) "" else " · ") }
    }
}

/** metrics-server's usage: numbers the app formats, after the cluster's words. */
@Composable
private fun UsageLine(row: String, usage: Usage, prefix: String) {
    val spoken = keptWhileRead(row, usageCellText(usage))
    Text(
        prefix + usageShortText(usage),
        modifier = Modifier.testTag(USAGE_CELL_TAG).semantics { contentDescription = spoken },
        style = MaterialTheme.typography.bodySmall,
        color = Pock8sTheme.colors.textMuted,
        maxLines = 1,
        softWrap = false,
    )
}

/** Lines the columns may take under a wrapped name. */
private const val COLUMN_LINES = 3

@Composable
private fun WrappedLines(row: RowModel, selected: Boolean, usage: Usage?) {
    UntrustedText(row.ref.name, style = Pock8sTheme.type.mono, maxLines = NAME_LINES)
    row.health?.let { StatusLine(it, row.reason, selected, maxLines = 2) }
    if (row.primary != null || row.secondary.isNotEmpty()) {
        RunningText(
            rowTag(row.key),
            runs = row.primarySince != null || row.secondarySince.isNotEmpty(),
            parts = { tick -> listOfNotNull(row.primaryNow(tick != null)) + row.secondaryNow(tick != null) },
            columns = listOfNotNull(row.primaryColumn.takeIf { row.primary != null }) + row.secondaryColumns,
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
            maxLines = COLUMN_LINES,
        )
    }
    // A line of its own, so that no column of the cluster cuts it.
    usage?.let { UsageLine(rowTag(row.key), it, prefix = "") }
}

@Composable
private fun StatusLine(health: HealthState, reason: String?, selected: Boolean, maxLines: Int = 1) {
    UntrustedText(
        reason ?: statusWord(health),
        style = MaterialTheme.typography.bodySmall,
        // On the tint of the selected row a status colour falls under 4.5:1; the glyph beside it keeps the colour.
        color = if (selected) Pock8sTheme.colors.text else Pock8sTheme.colors.status(health),
        maxLines = maxLines,
        // Never within: `Crash…BackOff` could be another state.
        overflow = TextOverflow.Ellipsis,
    )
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

internal const val USAGE_CELL_TAG = "usage-cell"

/** Sortable headers (spec, "Adaptive layout": full table with sortable headers on expanded windows). */
@Composable
internal fun TableHeader(
    columns: List<ColumnModel>,
    fit: TableFit,
    sort: SortOrder,
    drills: Boolean,
    onSort: (SortKey) -> Unit,
    modifier: Modifier = Modifier,
    usageColumn: Boolean = false,
    /** False while there are no values to sort by: the usage headers then say so instead of sorting. */
    usageSorts: Boolean = true,
    health: Boolean = true,
) {
    Row(
        modifier.fillMaxWidth().padding(start = TableStart, end = if (drills) InfoZoneWidth + 1.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (health) {
            HeaderCell(stringResource(Res.string.header_status), SortKey.Health, sort, onSort, Modifier.weight(fit.health))
        }
        fit.visible.forEachIndexed { place, index ->
            val column = columns[index]
            // By the column: the wide ones go when the detail opens, and what stands in a place is then another cell.
            key(index, column.key) {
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
                    Modifier.weight(fit.weights[place]),
                    column.numeric,
                    marker,
                    muted =
                    column.replacedBy != null,
                )
            }
        }
        if (usageColumn) {
            val onUsageSort = onSort.takeIf { usageSorts }
            HeaderCell(stringResource(Res.string.header_cpu), SortKey.Cpu, sort, onUsageSort, Modifier.weight(fit.cpu), numeric = true)
            HeaderCell(
                stringResource(Res.string.header_memory),
                SortKey.Memory,
                sort,
                onUsageSort,
                Modifier.weight(fit.memory),
                numeric = true,
            )
        }
    }
}

/**
 * A column name from a cluster or a descriptor as it may be spoken in a state description, which `UntrustedText` does
 * not draw: capped as a descriptor's names are, with bidi and control characters spelled out as on screen.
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
    /** Null for a usage header while there is nothing to sort by. */
    onSort: ((SortKey) -> Unit)?,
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
    val cannotSort = stringResource(Res.string.sort_no_usage)
    Box(
        modifier
            .heightIn(min = TableHeaderHeight)
            .then(
                if (onSort == null) {
                    Modifier.semantics(mergeDescendants = true) {
                        stateDescription = cannotSort
                        disabled()
                    }
                } else {
                    Modifier
                        .clickable(role = Role.Button) { onSort(key) }
                        .semantics { stateDescription = if (marker == null) state else "$state, $marker" }
                },
            )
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
                Icon(
                    Pock8sIcons.Kind,
                    contentDescription = null,
                    tint = Pock8sTheme.colors.textMuted,
                    modifier = Modifier.size(14.dp.scaledLikeText()),
                )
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
    Icon(
        if (descending) Pock8sIcons.ChevronDown else Pock8sIcons.ChevronUp,
        contentDescription,
        modifier.size(16.dp.scaledLikeText()),
        tint,
    )
}

/**
 * The one column whose cell the badge of the row, which shows its reason, has said already: the column the reason names, as
 * "Ready True" does, or else the first that holds the same word. Another column with that word says something of its own.
 */
private fun RowModel.columnOfReason(columns: List<ColumnModel>): Int? {
    if (reason == null) return null
    val cells = columns.indices.filter { !columns[it].isName }
    return cells.firstOrNull { reason == "${columns[it].name} ${cellNow(it, false)}" } ?: cells.firstOrNull { reason == cellNow(it, false) }
}

/** One table row on wide windows. Same two targets and the same sheet as the phone row. */
@Composable
private fun RowScope.TableCells(
    row: RowModel,
    columns: List<ColumnModel>,
    fit: TableFit,
    now: Instant,
    usageColumn: Boolean,
    usage: Usage?,
    health: Boolean,
) {
    Spacer(Modifier.width(TableStart))
    if (health) {
        Box(Modifier.weight(fit.health).padding(horizontal = 6.dp)) {
            // The state's own word as a reason, which stays on one line and is cut: a wrapped word made its row taller.
            row.health?.let {
                StatusBadge(it, reason = row.reason ?: statusWord(it), style = MaterialTheme.typography.bodySmall, ownStop = false)
            }
        }
    }
    val said = if (health && row.health != null) row.columnOfReason(columns) else null
    fit.visible.forEachIndexed { place, index ->
        val column = columns[index]
        val isName = column.isName
        Box(
            Modifier.weight(fit.weights[place]).padding(horizontal = 6.dp)
                .then(if (index == said) Modifier.clearAndSetSemantics {} else Modifier),
            contentAlignment = if (column.numeric) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            val time = row.times[index]
            val style = if (isName) Pock8sTheme.type.mono else MaterialTheme.typography.bodyMedium
            // A descriptor's status column shows its word only: whether True is good depends on the condition
            // (`Stalled=True` is not), and the row's own glyph already says the state.
            RunningText(
                rowTag(row.key),
                runs = !isName && (time != null || index in row.since),
                parts = { tick ->
                    listOf(
                        when {
                            isName -> row.ref.name
                            time != null -> formatAge(time, tick ?: now)
                            else -> row.cellNow(index, tick != null)
                        },
                    )
                },
                columns = listOf(CellColumn(column.name, column.holdsAges)),
                spoken = !isName,
                style = style,
            )
        }
    }
    if (usageColumn) {
        val cells = listOf(
            Triple(fit.cpu, usage?.let { UsageFormat.cpu(it.cpuNanocores) }, usage?.let { spokenCpu(it.cpuNanocores) }),
            Triple(fit.memory, usage?.let { UsageFormat.memory(it.memoryBytes) }, usage?.let { spokenMemory(it.memoryBytes) }),
        )
        cells.forEach { (weight, value, spoken) ->
            Box(Modifier.weight(weight).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterEnd) {
                // No value is an empty cell, never a zero.
                Text(
                    value.orEmpty(),
                    modifier = Modifier.testTag(USAGE_CELL_TAG).spokenAs(keptWhileRead(rowTag(row.key), spoken)),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    softWrap = false,
                    // The column has room for it; a value longer than any seen shows that it was cut.
                    overflow = TextOverflow.Ellipsis,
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
    // It names the kind, and a kind's name is the cluster's text.
    UntrustedText(
        text,
        modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.Center),
        allowLineBreaks = true,
        maxLines = Int.MAX_VALUE,
        overflow = TextOverflow.Clip,
    )
}
