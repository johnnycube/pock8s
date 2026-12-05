package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.TableColumn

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

    fun columns(table: ResourceTable): List<ColumnModel> =
        table.columns.map { ColumnModel(it.name, it.priority, numeric = it.type == "integer" || it.type == "number") }

    fun build(table: ResourceTable, rows: List<ResourceRow>): List<RowModel> {
        val layout = LineLayout.of(table.columns)
        return rows.map { row -> toModel(row, layout) }
    }

    private fun toModel(row: ResourceRow, layout: LineLayout): RowModel {
        val cells = row.cells.map { it.display }
        val primary = layout.primary?.let { cells.getOrNull(it) }?.takeIf { it.isNotEmpty() }
        val secondary = layout.secondary.mapNotNull { index ->
            val value = row.cells.getOrNull(index) ?: return@mapNotNull null
            if (value is CellValue.Missing || value.display.isEmpty()) return@mapNotNull null
            val column = layout.columns[index]
            when {
                column.name.equals("age", ignoreCase = true) -> value.display
                value is CellValue.Integer || value is CellValue.Decimal -> "${value.display} ${column.name.lowercase()}"
                else -> value.display
            }
        }
        return RowModel(
            key = row.key.value,
            ref = row.ref,
            health = row.health.state,
            reason = row.health.reason,
            primary = primary,
            secondary = secondary,
            cells = cells,
        )
    }

    /** Which columns feed line one and line two; computed once per table, not per row. */
    private class LineLayout(val columns: List<TableColumn>, val primary: Int?, val secondary: List<Int>) {
        companion object {
            fun of(columns: List<TableColumn>): LineLayout {
                val candidates = columns.indices.filter { columns[it].priority == 0 && columns[it].name.lowercase() !in skippedForLines }
                val primary = candidates.firstOrNull { !columns[it].name.equals("age", ignoreCase = true) }
                return LineLayout(columns, primary, candidates.filter { it != primary })
            }
        }
    }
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
