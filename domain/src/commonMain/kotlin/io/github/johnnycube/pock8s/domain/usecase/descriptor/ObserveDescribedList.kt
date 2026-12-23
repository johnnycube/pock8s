package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ColumnSource
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlin.time.Instant

/**
 * A live list with what a descriptor adds to it (0.5 design, section 3). [state] is the list as [ObserveResourceList]
 * gives it, with the descriptor's columns added after the server's and its health merged in while [comfort] is
 * [KindComfort.Applied]; for a broken or mismatched descriptor it is the generic list, and [comfort] says why, so the
 * screen never shows the generic list without that word.
 */
data class DescribedList(
    val state: ListState,
    val comfort: KindComfort = KindComfort.None,
    /** Rows of the table shown that the descriptor could not read: past the node budget or too large to keep. */
    val unread: Int = 0,
    /** False until the app's descriptors are loaded: until then a missing descriptor column is not a lost one. */
    val catalogLoaded: Boolean = true,
    /** The app's descriptors could not be loaded: the list is generic, and the screen says so once (A2 review L6). */
    val catalogFailed: Boolean = false,
)

/**
 * The generic list of [ObserveResourceList] with the descriptor of its kind applied (backlog M6-2): the paths' subtrees
 * kept in each row, each row read by the descriptor only when its uid or resourceVersion changed, and the reading joined
 * as typed cells and health. Every feature works on unknown kinds first: without a descriptor, and with a broken one,
 * the rows are exactly the generic ones.
 *
 * The readings are worked out where the flow is collected: the list's ViewModel collects it on its computation
 * dispatcher, never on the main thread. The memo lives in the collection, keyed by the row, its resourceVersion and the
 * catalog's revision, and goes with it; nothing of an object is stored.
 */
@Inject
class ObserveDescribedList(
    private val sessions: ClusterSessions,
    private val runtime: DescriptorRuntime,
    private val observeResourceList: ObserveResourceList,
) {
    /** What the list needs from the catalog and discovery; a new one starts the list again with a new memo. */
    private data class Setup(
        val comfort: KindComfort,
        val kind: GroupKind,
        val version: String?,
        val keep: Set<ObjectPath>,
        val revision: Int,
        val failed: Boolean = false,
    )

    /** [refreshes] as [ObserveResourceList] takes them: the user's refresh of a kind that cannot be watched. */
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(cluster: ClusterId, query: ListQuery, refreshes: Flow<Unit> = emptyFlow()): Flow<DescribedList> {
        val generic = Setup(KindComfort.None, query.kind, null, emptySet(), 0)
        val setups = sessions.flowIn(cluster, { generic }) { session ->
            combine(session.discovery.catalog(), runtime.catalog) { discovery, catalog ->
                val type = (discovery as? DiscoveryState.Ready)?.catalog?.find(query.kind)
                if (type == null) {
                    generic.copy(revision = catalog.revision, failed = catalog.loadFailed)
                } else {
                    val version = type.gvk.version
                    val keep = runtime.keep(type.groupKind, version)
                    Setup(catalog.comfortFor(type.groupKind, version), type.groupKind, version, keep, catalog.revision, catalog.loadFailed)
                }
            }
        }.distinctUntilChanged()
        return setups.flatMapLatest { setup ->
            val description = ListDescription(runtime, setup.kind, setup.version, setup.comfort)
            observeResourceList(cluster, query, setup.keep, refreshes).map { state ->
                description.describe(state, loaded = setup.revision > 0).copy(catalogFailed = setup.failed)
            }
        }
    }
}

/**
 * The descriptor of one kind applied to a list's tables, with the memo of one collection. Not thread-safe: one flow
 * collects it, one table at a time.
 */
internal class ListDescription(
    private val runtime: DescriptorRuntime,
    private val kind: GroupKind,
    private val version: String?,
    private val comfort: KindComfort,
) {
    /** A row as described, with the [reading] it came from; null when the descriptor could not read the row. */
    private class Memo(val resourceVersion: String?, val source: ResourceRow, val described: ResourceRow, val reading: ComfortReading?) {
        val unread: Boolean get() = reading == null
    }

    private var memo: Map<RowKey, Memo> = emptyMap()

    fun describe(state: ListState, loaded: Boolean): DescribedList {
        val entry = (comfort as? KindComfort.Applied)?.entry
        if (entry == null || version == null) return DescribedList(state, comfort, catalogLoaded = loaded)
        var unread = 0
        fun ResourceTable.described(): ResourceTable = describe(this, entry, version).also { unread = it.second }.first
        val next = when (state) {
            is ListState.Ready -> state.copy(table = state.table.described())
            is ListState.Syncing -> ListState.Syncing(state.previous?.described())
            is ListState.Unreachable -> state.copy(stale = state.stale?.described())
            is ListState.Forbidden, is ListState.Failed -> state
        }
        return DescribedList(next, comfort, unread, loaded)
    }

    private fun describe(table: ResourceTable, entry: ComfortEntry, version: String): Pair<ResourceTable, Int> {
        val columns = columns(table.columns, entry)
        val next = HashMap<RowKey, Memo>(table.rows.size * 2)
        var unread = 0
        val rows = table.rows.map { row ->
            val known = memo[row.key]
            val result = when {
                known != null && known.source === row -> known
                // The same object at the same version reads the same; only the server's cells may be newer (a relist), and
                // the generic health, whose rules depend on the time, is judged again on the new row (A2 re-review, item 6).
                known != null && row.resourceVersion != null && known.resourceVersion == row.resourceVersion ->
                    described(row, entry, known.reading)
                else -> read(row, entry, version)
            }
            next[row.key] = result
            if (result.unread) unread++
            result.described
        }
        memo = next
        return ResourceTable(table.type, columns, rows) to unread
    }

    private fun read(row: ResourceRow, entry: ComfortEntry, version: String): Memo {
        val reading = if (row.keptTooLarge) null else runtime.read(kind, version, row.kept ?: FieldNode.Fields.Empty)
        return described(row, entry, reading?.takeUnless { it.overBudget })
    }

    private fun described(row: ResourceRow, entry: ComfortEntry, reading: ComfortReading?): Memo {
        val described = if (reading == null) {
            joined(row, List(entry.columns.size) { CellValue.Missing }, row.health)
        } else {
            joined(row, cells(reading, entry), health(reading, row.health))
        }
        return Memo(row.resourceVersion, row, described, reading)
    }

    private fun joined(row: ResourceRow, descriptorCells: List<CellValue>, health: HealthVerdict): ResourceRow =
        row.copy(cells = row.cells + descriptorCells, health = health)

    private fun cells(reading: ComfortReading, entry: ComfortEntry): List<CellValue> =
        entry.columns.mapIndexed { index, column -> cellOf(reading.cells.getOrElse(index) { "" }, column.format) }

    companion object {
        /**
         * A rule of the descriptor wins over the generic verdict (0.5 design, section 3). The generic reason stays only
         * where both agree; a reason for another state would contradict the word beside it.
         */
        internal fun health(reading: ComfortReading, generic: HealthVerdict): HealthVerdict {
            val state = reading.health ?: return generic
            return HealthVerdict(state, generic.reason.takeIf { generic.state == state })
        }

        /**
         * The server's columns first, in their order, then the descriptor's. A server column a descriptor column replaces
         * moves to the wide set, where expanded layouts still show it; Name is never replaced, it is how a row is known.
         */
        internal fun columns(server: List<TableColumn>, entry: ComfortEntry): List<TableColumn> {
            val serverOnly = server.filter { it.source == ColumnSource.SERVER }
            val demoted = serverOnly.map { column ->
                val by = entry.columns.firstOrNull {
                    it.replaces != null && it.replaces == column.name &&
                        !column.name.equals(NAME, ignoreCase = true)
                }
                if (by == null) column else column.copy(priority = maxOf(1, column.priority), replacedBy = by.name)
            }
            return demoted + entry.columns.map { column ->
                TableColumn(
                    name = column.name,
                    type = when (column.format) {
                        CellFormat.NUMBER -> "number"
                        CellFormat.FLAG -> "boolean"
                        else -> "string"
                    },
                    source = ColumnSource.DESCRIPTOR,
                    primary = column.primary,
                    cellFormat = column.format,
                )
            }
        }

        /**
         * A descriptor's text as a typed cell, so numbers sort as numbers and ages by their instant. A whole number too
         * large for a Long (an operator writes some counts from a big integer) is a [CellValue.LargeInteger]: as a double
         * it would show rounded, in scientific notation.
         */
        internal fun cellOf(text: String, format: CellFormat): CellValue {
            if (text.isEmpty()) return CellValue.Missing
            return when (format) {
                CellFormat.NUMBER -> text.toLongOrNull()?.let(CellValue::Integer)
                    ?: CellValue.LargeInteger.parse(text)
                    ?: text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let(CellValue::Decimal)
                    ?: CellValue.Text(text)
                CellFormat.FLAG -> when (text) {
                    "true" -> CellValue.Flag(true)
                    "false" -> CellValue.Flag(false)
                    else -> CellValue.Text(text)
                }
                CellFormat.AGE -> try {
                    CellValue.Time(Instant.parse(text))
                } catch (_: IllegalArgumentException) {
                    CellValue.Text(text)
                }
                CellFormat.TEXT, CellFormat.STATUS -> CellValue.Text(text)
            }
        }

        private const val NAME = "name"
    }
}
