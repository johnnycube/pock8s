package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import kotlin.jvm.JvmInline
import kotlin.time.Instant

/** A column of the server-side Table, so CRD printer columns appear without configuration. */
data class TableColumn(
    val name: String,
    /** OpenAPI type: `string`, `integer`, `number`, `boolean`. */
    val type: String,
    val format: String? = null,
    val description: String? = null,
    /** 0 is always shown. Higher values only in wide layouts, as with `kubectl get -o wide`. */
    val priority: Int = 0,
)

/** One cell, typed so sorting compares numbers as numbers. */
sealed interface CellValue {
    val display: String

    data class Text(val value: String) : CellValue {
        override val display: String get() = value
    }

    data class Integer(val value: Long) : CellValue {
        override val display: String get() = value.toString()
    }

    data class Decimal(val value: Double) : CellValue {
        override val display: String get() = value.toString()
    }

    data class Flag(val value: Boolean) : CellValue {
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
)

data class ResourceTable(
    val type: ResourceType,
    val columns: List<TableColumn>,
    val rows: List<ResourceRow>,
) {
    fun cell(row: ResourceRow, column: String): CellValue {
        val index = columns.indexOfFirst { it.name == column }
        return if (index < 0) CellValue.Missing else row.cells.getOrElse(index) { CellValue.Missing }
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

    data class Ready(val table: ResourceTable) : ListState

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
