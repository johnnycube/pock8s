package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ColumnSource
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.TableColumn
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

    /**
     * The table's columns for the screen. A descriptor column whose name a server column it does not replace has too gets
     * a suffix, so the two are told apart (0.5 design, section 3: a clash is never dropped); its marker says where it
     * comes from. A column that replaces its namesake keeps the name: the replaced one is marked and italic.
     */
    fun columns(table: ResourceTable): List<ColumnModel> {
        val serverNames = table.columns.filter {
            it.source == ColumnSource.SERVER && it.replacedBy == null
        }.map { it.name.lowercase() }.toSet()
        return table.columns.map { column ->
            val descriptor = column.source == ColumnSource.DESCRIPTOR
            ColumnModel(
                name = if (descriptor && column.name.lowercase() in serverNames) "${column.name} $CLASH_SUFFIX" else column.name,
                priority = column.priority,
                numeric = column.type == "integer" || column.type == "number",
                key = column.key,
                descriptor = descriptor,
                replacedBy = column.replacedBy,
            )
        }
    }

    fun build(table: ResourceTable, rows: List<ResourceRow>): List<RowModel> {
        val layout = LineLayout.of(table.columns)
        return rows.map { row -> toModel(row, layout) }
    }

    private fun toModel(row: ResourceRow, layout: LineLayout): RowModel {
        val cells = row.cells.map { it.display }
        val primary = layout.primary?.let { index ->
            cells.getOrNull(index)?.takeIf {
                it.isNotEmpty()
            }?.let { value -> if (layout.labelPrimary) "${layout.columns[index].name}: $value" else value }
        }
        val secondary = layout.secondary.mapNotNull { index ->
            val value = row.cells.getOrNull(index) ?: return@mapNotNull null
            if (value is CellValue.Missing || value is CellValue.Time || value.display.isEmpty()) return@mapNotNull null
            val column = layout.columns[index]
            when {
                column.name.equals("age", ignoreCase = true) -> value.display
                value is CellValue.Integer || value is CellValue.Decimal || value is CellValue.LargeInteger ->
                    "${value.display} ${column.name.lowercase()}"
                else -> value.display
            }
        }
        var times: Map<Int, Instant> = emptyMap()
        row.cells.forEachIndexed { index, value -> if (value is CellValue.Time) times = times + (index to value.value) }
        return RowModel(
            key = row.key.value,
            ref = row.ref,
            health = row.health.state,
            reason = row.health.reason,
            primary = primary,
            secondary = secondary,
            cells = cells,
            times = times,
        )
    }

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
