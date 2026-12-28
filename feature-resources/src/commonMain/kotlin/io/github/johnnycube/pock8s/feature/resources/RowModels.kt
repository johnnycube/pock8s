package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ColumnSource
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.ui.speech.isAgeColumn
import kotlin.time.ComparableTimeMark
import kotlin.time.Instant

/**
 * Turns server Table rows into display rows. Pure and allocation-light, because it runs for every watch event of
 * lists with thousands of rows; the ViewModel calls it off the main thread.
 *
 * The two-line row of the spec is derived from the columns alone, so a CRD's printer columns get the same treatment as
 * a Pod's: line one carries the first telling column (`Ready` for pods and deployments), line two the reason and the
 * remaining short columns.
 */
internal object RowModels {
    private val skippedForLines = setOf("name", "namespace", "status")

    /** Columns whose number names one of a row of things and counts none. */
    private val numbered = setOf("revision", "generation")

    /**
     * The table's columns for the screen. A descriptor column whose name a server column it does not replace has too gets
     * a suffix, so the two are told apart (a clash is never dropped); its marker says where it comes from. A column
     * that replaces its namesake keeps the name: the replaced one is marked and italic.
     */
    fun columns(table: ResourceTable, namespaces: Boolean = false): List<ColumnModel> {
        val serverNames = table.columns.filter {
            it.source == ColumnSource.SERVER && it.replacedBy == null
        }.map { it.name.lowercase() }.toSet()
        val columns = table.columns.map { column ->
            val descriptor = column.source == ColumnSource.DESCRIPTOR
            ColumnModel(
                name = if (descriptor && column.name.lowercase() in serverNames) "${column.name} $CLASH_SUFFIX" else column.name,
                priority = column.priority,
                numeric = column.type == "integer" || column.type == "number",
                key = column.key,
                descriptor = descriptor,
                replacedBy = column.replacedBy,
                holdsAges = column.holdsAges,
            )
        }
        return if (namespaces) listOf(NamespaceColumn) + columns else columns
    }

    /** [namespaces]: a list across all namespaces, whose rows and [columns] name the namespace first. */
    fun build(table: ResourceTable, rows: List<ResourceRow>, namespaces: Boolean = false): List<RowModel> {
        val layout = LineLayout.of(table.columns)
        return rows.map { row -> toModel(row, layout).let { if (namespaces) it.withNamespace() else it } }
    }

    private fun RowModel.withNamespace(): RowModel {
        val namespace = ref.namespace.orEmpty()
        return copy(
            secondary = if (namespace.isEmpty()) secondary else listOf(namespace) + secondary,
            secondaryColumns = if (namespace.isEmpty()) secondaryColumns else listOf(CellColumn(NamespaceColumn.name)) + secondaryColumns,
            cells = listOf(namespace) + cells,
            times = if (times.isEmpty()) times else times.mapKeys { it.key + 1 },
            since = since.mapKeys { it.key + 1 },
            secondarySince = if (namespace.isEmpty()) secondarySince else secondarySince.mapKeys { it.key + 1 },
        )
    }

    private fun toModel(row: ResourceRow, layout: LineLayout): RowModel {
        val cells = row.cells.map { it.display }
        val primary = layout.primary?.let { index ->
            cells.getOrNull(index)?.takeIf {
                it.isNotEmpty()
            }?.let { value -> if (layout.labelPrimary) "${layout.columns[index].name}: $value" else value }
        }
        val since = row.since.filter { (index, _) -> cells.getOrNull(index)?.let(RunningAges::runs) == true }
        val secondarySince = mutableMapOf<Int, ComparableTimeMark>()
        val secondary = mutableListOf<String>()
        val secondaryColumns = mutableListOf<CellColumn>()
        layout.secondary.forEach { index ->
            val value = row.cells.getOrNull(index) ?: return@forEach
            if (value is CellValue.Missing || value is CellValue.Time || value.display.isEmpty()) return@forEach
            val column = layout.columns[index]
            since[index]?.let { secondarySince[secondary.size] = it }
            val number = value is CellValue.Integer || value is CellValue.Decimal || value is CellValue.LargeInteger
            if (number && !column.name.equals("age", ignoreCase = true)) {
                secondaryColumns += Unnamed
                val name = column.name.lowercase()
                // "3 desired" counts; "revision 3" is the third, and "3 revision" was neither.
                secondary += if (name in numbered) "$name ${value.display}" else "${value.display} $name"
            } else {
                secondaryColumns += column.forCells
                secondary += value.display
            }
        }
        var times: Map<Int, Instant> = emptyMap()
        row.cells.forEachIndexed { index, value -> if (value is CellValue.Time) times = times + (index to value.value) }
        return RowModel(
            key = row.key.value,
            ref = row.ref,
            health = row.health.shown,
            reason = row.health.reason,
            primary = primary,
            secondary = secondary,
            cells = cells,
            times = times,
            since = since,
            secondarySince = secondarySince,
            primarySince = layout.primary?.let(since::get),
            primaryColumn = layout.primary?.takeIf { !layout.labelPrimary }?.let { layout.columns[it].forCells } ?: Unnamed,
            secondaryColumns = secondaryColumns,
        )
    }

    /** A CRD declares a printer column of ages as a `date`, whatever its name; the server's own tables have them by name. */
    private val TableColumn.holdsAges: Boolean
        get() = type == "date" || cellFormat == CellFormat.AGE || isAgeColumn(name)

    private val TableColumn.forCells: CellColumn get() = CellColumn(name, holdsAges)

    /** For a value drawn with its column's name, as "2 size" and "Ready: True": the name is not said twice. */
    private val Unnamed = CellColumn("")

    /**
     * Which columns feed line one and line two; computed once per table, not per row. A descriptor's `primary` column
     * takes line one; a column the descriptor replaced is in the wide set and so on neither line. A descriptor's status
     * column on line one carries its name, as "Ready: True": a bare "True" says nothing of what is true.
     */
    private class LineLayout(val columns: List<TableColumn>, val primary: Int?, val secondary: List<Int>, val labelPrimary: Boolean) {
        companion object {
            fun of(columns: List<TableColumn>): LineLayout {
                val candidates = columns.indices.filter { columns[it].priority == 0 && columns[it].name.lowercase() !in skippedForLines }
                val primary = columns.indices.firstOrNull { columns[it].primary && columns[it].priority == 0 }
                    ?: candidates.firstOrNull { !columns[it].name.equals("age", ignoreCase = true) }
                val labelled =
                    primary != null && columns[primary].source == ColumnSource.DESCRIPTOR &&
                        columns[primary].cellFormat == CellFormat.STATUS
                return LineLayout(columns, primary, candidates.filter { it != primary }, labelled)
            }
        }
    }

    /**
     * The namespace of each row, which the server's table leaves out. Named like the server's own columns, which come in
     * English in every language ("Name", "Age").
     */
    private val NamespaceColumn = ColumnModel("Namespace", priority = 0, numeric = false, key = SortKey.Namespace.name)

    /** A digit, not a word: column names are the cluster's and the descriptor's, in no language of ours. */
    private const val CLASH_SUFFIX = "(2)"
}

/**
 * Keeps the visible order while a finger rests on the list (spec, "Lists and drill-down": reordering waits). Rows
 * that are still there keep their place, new rows go to the end, removed rows disappear.
 */
internal object RowOrder {
    fun hold(previousKeys: List<String>, rows: List<RowModel>): List<RowModel> {
        if (previousKeys.isEmpty()) return rows
        val position = HashMap<String, Int>(previousKeys.size * 2).apply { previousKeys.forEachIndexed { index, key -> put(key, index) } }
        return rows.sortedBy { position[it.key] ?: Int.MAX_VALUE }
    }
}
