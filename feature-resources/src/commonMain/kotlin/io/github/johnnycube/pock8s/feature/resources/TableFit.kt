package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.SortKey

/** What a list's table has to show, whatever its width. */
internal data class TableContent(
    val columns: List<ColumnModel>,
    val health: Boolean,
    /** The app's own CPU and memory columns after the server's. */
    val usage: Boolean,
    /** Rows with an info zone at their end. */
    val drills: Boolean,
)

/**
 * The columns a table shows at its width and their shares of it. [visible] are indices of [TableContent.columns]; the
 * weights add up to the room the cells have.
 */
@Immutable
internal data class TableFit(
    val visible: List<Int>,
    val weights: List<Float>,
    /** The weight of the Health column; zero without one. */
    val health: Float,
    val cpu: Float,
    val memory: Float,
)

/**
 * Chooses a table's columns by the width there is, so that a header can be read and no number loses a digit.
 *
 * The columns `kubectl get` prints, health and usage stand in every table; where they do not fit, the list has a phone's
 * rows, which name all of them. The columns of `kubectl get -o wide` follow one by one while there is room.
 */
internal object TableColumns {
    /** Null when [width] is too narrow for the table. [fontScale] is the body text's, so large text needs a wider table. */
    fun fit(content: TableContent, width: Dp, fontScale: Float, wide: Boolean): TableFit? {
        val room = width.value - edges(content)
        val base = content.columns.indices.filter { content.columns[it].priority == 0 }
        var needed = needed(content, base) * fontScale
        if (needed > room) return null
        val more = if (!wide) {
            emptyList()
        } else {
            content.columns.indices.filter { content.columns[it].priority > 0 }.takeWhile { index ->
                needed += leastWidth(content.columns[index]) * fontScale
                needed <= room
            }
        }
        return share(content, (base + more).sorted(), room, fontScale)
    }

    /** The width at which nothing is left out, with the wide columns when the table shows them. */
    fun wholeWidth(content: TableContent, fontScale: Float, wide: Boolean): Dp {
        val all = content.columns.indices.filter { wide || content.columns[it].priority == 0 }
        return (needed(content, all) * fontScale + edges(content)).dp
    }

    private fun edges(content: TableContent): Float = TableStart.value + if (content.drills) InfoZoneWidth.value + 1f else 0f

    private fun needed(content: TableContent, columns: List<Int>): Float =
        columns.sumOf { leastWidth(content.columns[it]).toDouble() }.toFloat() +
            (if (content.health) HEALTH_LEAST else 0f) + (if (content.usage) CPU_LEAST + MEMORY_LEAST else 0f)

    /** Shares by weight; a column whose share is less than it needs gets what it needs, and the others share the rest. */
    private fun share(content: TableContent, visible: List<Int>, room: Float, fontScale: Float): TableFit {
        val cells = buildList {
            if (content.health) add(HEALTH_WEIGHT to HEALTH_LEAST)
            visible.forEach { add(weightOf(content.columns[it]) to leastWidth(content.columns[it])) }
            if (content.usage) {
                add(CPU_WEIGHT to CPU_LEAST)
                add(MEMORY_WEIGHT to MEMORY_LEAST)
            }
        }
        val widths = FloatArray(cells.size)
        val open = cells.indices.toMutableSet()
        do {
            val rest = room - widths.sum()
            val weights = open.sumOf { cells[it].first.toDouble() }.toFloat()
            val short = open.filter { rest * cells[it].first / weights < cells[it].second * fontScale }
            short.forEach { widths[it] = cells[it].second * fontScale }
            open -= short.toSet()
            if (short.isEmpty()) open.forEach { widths[it] = rest * cells[it].first / weights }
        } while (short.isNotEmpty() && open.isNotEmpty())
        val first = if (content.health) 1 else 0
        return TableFit(
            visible,
            weights = widths.drop(first).take(visible.size),
            health = if (content.health) widths.first() else 0f,
            cpu = if (content.usage) widths[widths.size - 2] else 0f,
            memory = if (content.usage) widths.last() else 0f,
        )
    }

    /** The name gets room, numbers stay narrow. */
    private fun weightOf(column: ColumnModel): Float = when {
        column.isName -> 2.4f
        column.key == SortKey.Namespace.name -> 1.6f
        column.numeric -> 0.8f
        else -> 1.2f
    }

    /** In dp at the normal font size: room for the header with the arrow of the sort, and for a usual value. */
    private fun leastWidth(column: ColumnModel): Float {
        val header =
            column.name.length * HEADER_CHARACTER + HEADER_EXTRA + if (column.descriptor || column.replacedBy != null) MARKER else 0f
        val value = when {
            column.isName -> NAME_LEAST
            column.key == SortKey.Namespace.name -> NAMESPACE_LEAST
            column.priority > 0 && !column.numeric -> WIDE_LEAST
            else -> VALUE_LEAST
        }
        return maxOf(value, minOf(header, HEADER_MOST))
    }

    private const val HEALTH_WEIGHT = 1.6f
    private const val CPU_WEIGHT = 0.9f
    private const val MEMORY_WEIGHT = 1.3f

    private const val HEALTH_LEAST = 112f
    private const val NAME_LEAST = 150f
    private const val NAMESPACE_LEAST = 104f

    /** An address, a node's name. */
    private const val WIDE_LEAST = 104f

    /** `10/10`, `365d`. */
    private const val VALUE_LEAST = 56f

    /** `12345m`; the header with its arrow. */
    private const val CPU_LEAST = 64f
    private const val MEMORY_LEAST = 92f

    /** A character of a header, and the cell's padding with the arrow beside it. */
    private const val HEADER_CHARACTER = 7.6f
    private const val HEADER_EXTRA = 32f

    /** The descriptor's icon before a header. */
    private const val MARKER = 16f

    /** A longer header is cut, with an ellipsis. */
    private const val HEADER_MOST = 144f
}

/** From the table's edge to its first cell. */
internal val TableStart: Dp = 12.dp

/** The columns of pods, the kind opened most: what a table is taken to have before its first rows. */
internal val AssumedColumns: List<ColumnModel> =
    listOf("Name", "Ready", "Status", "Restarts", "Age").map { ColumnModel(it, priority = 0, numeric = false) } +
        listOf("IP", "Node", "Nominated Node", "Readiness Gates").map { ColumnModel(it, priority = 1, numeric = false) }

/** The server's own column of names. */
internal val ColumnModel.isName: Boolean get() = !descriptor && name.equals("name", ignoreCase = true)
