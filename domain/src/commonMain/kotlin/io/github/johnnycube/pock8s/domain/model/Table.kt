package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import kotlin.jvm.JvmInline
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Instant

/** Where a column comes from. A descriptor only ever adds columns after the server's (0.5 design, section 3). */
enum class ColumnSource { SERVER, DESCRIPTOR }

/**
 * A column of the server-side Table, so CRD printer columns appear without configuration, or one a descriptor adds after
 * them ([source]).
 */
data class TableColumn(
    val name: String,
    /** OpenAPI type: `string`, `integer`, `number`, `boolean`. */
    val type: String,
    val format: String? = null,
    val description: String? = null,
    /** 0 is always shown. Higher values only in wide layouts, as with `kubectl get -o wide`. */
    val priority: Int = 0,
    val source: ColumnSource = ColumnSource.SERVER,
    /** A server column a descriptor column replaces: the descriptor column's name. It moved to the wide set, never away. */
    val replacedBy: String? = null,
    /** A descriptor column that feeds line one of a row (`primary: true`). */
    val primary: Boolean = false,
    /** How a descriptor column's text is meant (its `as`); null for a server column. */
    val cellFormat: CellFormat? = null,
) {
    /**
     * What sorts and finds the column: `descriptor:<name>` for a descriptor's, the server's name for the server's, so a
     * saved sort never mixes up a server column and a descriptor column of the same name (0.5 design, section 3). A
     * server name that itself starts with `descriptor:` or `server:` (a CRD's printer column may be called anything) is
     * kept as `server:<name>`, so no server key ever equals a descriptor key (A2 re-review, item 5), and a saved sort by
     * any other server column keeps the key it had.
     */
    val key: String get() = keyOf(source, name)

    companion object {
        const val DESCRIPTOR_PREFIX: String = "descriptor:"
        const val SERVER_PREFIX: String = "server:"

        fun keyOf(source: ColumnSource, name: String): String = when {
            source == ColumnSource.DESCRIPTOR -> "$DESCRIPTOR_PREFIX$name"
            name.startsWith(DESCRIPTOR_PREFIX) || name.startsWith(SERVER_PREFIX) -> "$SERVER_PREFIX$name"
            else -> name
        }

        /** The column name a [key] stands for, whichever source it has. */
        fun nameOf(key: String): String = when {
            key.startsWith(DESCRIPTOR_PREFIX) -> key.removePrefix(DESCRIPTOR_PREFIX)
            key.startsWith(SERVER_PREFIX) -> key.removePrefix(SERVER_PREFIX)
            else -> key
        }
    }
}

/** One cell, typed so sorting compares numbers as numbers. */
sealed interface CellValue {
    val display: String

    data class Text(val value: String) : CellValue {
        override val display: String get() = value
    }

    data class Integer(val value: Long) : CellValue {
        override val display: String get() = value.toString()
    }

    /**
     * A whole number too large for a [Long], such as the free addresses of an IPv6 pool, kept as the digits the server
     * wrote: a double would show it rounded, in scientific notation.
     */
    data class LargeInteger(val text: String) : CellValue {
        override val display: String get() = text

        val negative: Boolean get() = text.startsWith('-')

        /** The digits without sign and leading zeros, so two magnitudes compare by length, then digit by digit. */
        val magnitude: String get() = text.trimStart('+', '-').trimStart('0')

        companion object {
            /** [text] as a [LargeInteger] if it is a whole number (digits, an optional sign) that no [Long] holds. */
            fun parse(text: String): LargeInteger? {
                val digits = if (text.startsWith('+') || text.startsWith('-')) text.drop(1) else text
                val whole = digits.isNotEmpty() && digits.all { it in '0'..'9' }
                return if (whole && text.toLongOrNull() == null) LargeInteger(text) else null
            }
        }
    }

    data class Decimal(val value: Double) : CellValue {
        override val display: String get() = value.toString()
    }

    data class Flag(val value: Boolean) : CellValue {
        override val display: String get() = value.toString()
    }

    /** A point in time (a descriptor's `age` column): shown as an age, sorted by the instant. */
    data class Time(val value: Instant) : CellValue {
        override val display: String get() = value.toString()
    }

    data object Missing : CellValue {
        override val display: String get() = ""
    }
}

/**
 * Stable identity of a row across watch events: the uid when the server sends one, else namespace and name. Stable
 * keys keep scroll position and selection while rows change.
 */
@JvmInline
value class RowKey(val value: String) {
    companion object {
        fun of(uid: String?, ref: ObjectRef): RowKey = RowKey(uid?.takeIf { it.isNotEmpty() } ?: "${ref.namespace.orEmpty()}/${ref.name}")
    }
}

data class ResourceRow(
    val key: RowKey,
    val ref: ObjectRef,
    /** `metadata.uid`. Owner filters and drill-downs to owned objects match on it. */
    val uid: String? = null,
    /** Same order as [ResourceTable.columns]. */
    val cells: List<CellValue>,
    val health: HealthVerdict,
    val labels: Map<String, String> = emptyMap(),
    val createdAt: Instant? = null,
    val owners: List<OwnerRef> = emptyList(),
    /** `metadata.resourceVersion`: with the uid, it tells whether the object changed since a row was last read. */
    val resourceVersion: String? = null,
    /**
     * What the list keeps of the object for a descriptor ([KeptFields]): null when the list kept nothing, always for a
     * Secret, whatever a descriptor asks.
     */
    val kept: FieldNode.Fields? = null,
    /** The kept part had more than [KeptFields.MAX_NODES] nodes, so the row was not kept and no descriptor reads it. */
    val keptTooLarge: Boolean = false,
    /**
     * When the ages in [cells] began, by column index: the server writes an age as text (`12s`, `3 (2m ago)`) that is true
     * only for the moment it answered. A mark on a clock that only runs forward, not a time of day: the phone's own time
     * may be wrong or be set while the list is open.
     */
    val since: Map<Int, ComparableTimeMark> = emptyMap(),
)

data class ResourceTable(
    val type: ResourceType,
    val columns: List<TableColumn>,
    val rows: List<ResourceRow>,
) {
    /** The cell of the column whose [TableColumn.key] is [column]: a server column's name, or `descriptor:<name>`. */
    fun cell(row: ResourceRow, column: String): CellValue {
        val index = columnIndex(column)
        return if (index < 0) CellValue.Missing else row.cells.getOrElse(index) { CellValue.Missing }
    }

    /** The index of the column whose [TableColumn.key] is [key], or -1. */
    fun columnIndex(key: String): Int = columns.indexOfFirst { it.key == key }

    /**
     * The table with the health its kind has. When the verdict of any object shows that the kind reports health
     * ([HealthVerdict.showsHealthOfKind]), an object without a verdict (its controller has not looked at it, or is down)
     * is Unknown and not without health. To be asked of the whole table, before a filter takes the siblings away.
     */
    fun withHealthOfKind(): ResourceTable {
        if (rows.all { it.health.judged } || rows.none { it.health.showsHealthOfKind }) return this
        return copy(rows = rows.map { if (it.health.judged) it else it.copy(health = HealthVerdict.Unknown) })
    }

    /** Counts per health state for the quick filter chips and Home. */
    val healthCounts: Map<HealthState, Int> get() = rows.groupingBy { it.health.state }.eachCount()
}

/**
 * State of a live list. Every state is distinct on screen; an empty [Ready] table is "empty", and "filtered empty" is
 * derived by the UI from a non-empty table and its filter. None of them ever stands in for another.
 */
sealed interface ListState {
    /** First load, or a relist after a gap. [previous] keeps rows on screen while it runs. */
    data class Syncing(val previous: ResourceTable? = null) : ListState

    /**
     * [refreshEvery] is set for a kind whose discovery verbs lack `watch` (metrics.k8s.io's PodMetrics and NodeMetrics,
     * ComponentStatus): the table is listed again at this interval while the list is on screen, not watched. Null for a
     * watched list, which updates by itself.
     */
    data class Ready(val table: ResourceTable, val refreshEvery: Duration? = null) : ListState

    data class Forbidden(val failure: KubeFailure.Forbidden) : ListState

    /**
     * The cluster cannot be reached. [stale] is the last good table, shown with the age from [since]. [reconnecting] is
     * true while the watch retries on its own (backoff waits included), false once it gave up and only a retry by the
     * user helps; the screen shows a busy indicator only for the first.
     */
    data class Unreachable(
        val stale: ResourceTable?,
        val since: Instant,
        val cause: KubeFailure,
        val reconnecting: Boolean = true,
    ) : ListState

    data class Failed(val failure: KubeFailure) : ListState
}
