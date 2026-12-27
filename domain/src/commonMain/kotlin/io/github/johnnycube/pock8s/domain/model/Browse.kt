package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.status.HealthState

/**
 * The three context values every screen shows: cluster, namespace and kind, plus the previous values a long press on
 * a chip jumps back to. The spec calls the cluster "active"; it is the one the dock shows, whether or not a session
 * to it is open right now.
 */
data class BrowseContext(
    val cluster: ClusterConfig,
    val namespace: NamespaceScope,
    val kind: GroupKind,
    val previousCluster: ClusterId? = null,
    val previousNamespace: NamespaceScope? = null,
    val previousKind: GroupKind? = null,
) {
    /**
     * The namespace My Access shows for this context. A rules review describes one namespace, so "all namespaces"
     * falls back the way `kubectl auth can-i --list` does without `-n`: the kubeconfig context's namespace, else
     * `default`.
     */
    val accessNamespace: String get() = (namespace as? NamespaceScope.Named)?.name ?: cluster.defaultNamespace ?: "default"

    companion object {
        /** Kind shown when a cluster has none remembered: pods, as k9s starts. */
        val DEFAULT_KIND: GroupKind = GroupKind.POD

        /** Namespace when none is remembered: the kubeconfig context's, else `default`. */
        fun defaultNamespace(cluster: ClusterConfig): NamespaceScope =
            NamespaceScope.Named(cluster.defaultNamespace ?: "default")
    }
}

/** The active cluster and the one before it. Switching to the active cluster again changes nothing. */
data class ClusterSelection(val active: ClusterId? = null, val previous: ClusterId? = null) {
    fun select(id: ClusterId): ClusterSelection = if (id == active) this else ClusterSelection(active = id, previous = active)

    /** After [id] was removed. */
    fun forget(id: ClusterId): ClusterSelection = when (id) {
        active -> ClusterSelection(active = previous, previous = null)
        previous -> copy(previous = null)
        else -> this
    }
}

/** Last namespace and kind of one cluster, persisted across restarts. */
data class ClusterNavState(
    val namespace: NamespaceScope? = null,
    val previousNamespace: NamespaceScope? = null,
    val kind: GroupKind? = null,
    val previousKind: GroupKind? = null,
) {
    fun withNamespace(scope: NamespaceScope): ClusterNavState =
        if (scope == namespace) this else copy(namespace = scope, previousNamespace = namespace ?: previousNamespace)

    fun withKind(next: GroupKind): ClusterNavState = if (next == kind) this else copy(kind = next, previousKind = kind ?: previousKind)
}

enum class HistoryType {
    NAMESPACE,
    KIND,

    /** Palette input, stored as typed and parsed again on every run. Favourites of this type are the pinned commands. */
    COMMAND,
}

/** Favourites and recents of one cluster for one picker or the palette, most recent first. */
data class PickerHistory(val favourites: List<String> = emptyList(), val recents: List<String> = emptyList())

enum class QuickFilter {
    /** Rows in state FAILED. */
    FAILING,

    /** Rows in state WARNING or FAILED; of a list of events, those of type Warning. */
    WARNINGS,
}

/**
 * What the quick filters mean in a list of [kind]: which of them it offers, and which rows each one keeps. An event has no
 * health, so nothing of it fails; the server says in the column Type whether it is a warning. A server whose events come
 * without that column gets no filter that could only say 0. [table] is null before the first rows.
 */
class QuickFilters(kind: GroupKind, private val table: ResourceTable?) {
    private val events = kind.kind == GroupKind.EVENT.kind && kind.group in EVENT_GROUPS

    val offered: Set<QuickFilter> = when {
        !events -> QuickFilter.entries.toSet()
        table == null || table.columnIndex(EVENT_TYPE) >= 0 -> setOf(QuickFilter.WARNINGS)
        else -> emptySet()
    }

    fun keeps(filter: QuickFilter, row: ResourceRow): Boolean {
        val state = row.health.state
        return when (filter) {
            QuickFilter.FAILING -> state == HealthState.FAILED
            QuickFilter.WARNINGS -> if (events) {
                table?.cell(row, EVENT_TYPE)?.display == EVENT_WARNING
            } else {
                state == HealthState.WARNING || state == HealthState.FAILED
            }
        }
    }

    fun count(filter: QuickFilter): Int = if (filter in offered) table?.rows.orEmpty().count { keeps(filter, it) } else 0

    private companion object {
        /** The same objects are served by both. */
        val EVENT_GROUPS = setOf(GroupKind.EVENT.group, "events.k8s.io")
        const val EVENT_TYPE = "Type"
        const val EVENT_WARNING = "Warning"
    }
}

sealed interface SortKey {
    data object Name : SortKey

    data object Age : SortKey

    /** Most attention first. */
    data object Health : SortKey

    data class Column(val name: String) : SortKey

    companion object {
        /**
         * The namespace of a list across all namespaces. The server sends no such column, so the app adds it; the key is
         * a column's, and none of the server's or a descriptor's, so it is stored like every other column sort.
         */
        val Namespace: Column = Column("pock8s:namespace")

        /** The usage metrics-server reports for a node or a pod, which no table holds either. */
        val Cpu: Column = Column("pock8s:cpu")
        val Memory: Column = Column("pock8s:memory")

        /** Whether [key] sorts by usage. Such a sort starts with the largest: it asks what uses most. */
        fun isUsage(key: SortKey): Boolean = key == Cpu || key == Memory
    }
}

data class SortOrder(val key: SortKey = SortKey.Name, val descending: Boolean = false)

/**
 * Sort and client-side filters of one kind in one cluster. Persisted, so a list looks the same after a restart. The
 * label filter is not here: it belongs to one list on the back stack (`Route.ResourceList.labelFilter`).
 */
data class ListPrefs(
    val sort: SortOrder = SortOrder(),
    val quickFilters: Set<QuickFilter> = emptySet(),
    val text: ListFilter.Text? = null,
    /** Show columns with priority above 0. Expanded layouts turn it on. */
    val wideColumns: Boolean = false,
)

/** Client-side filtering and sorting of a live table, shared by every list so they behave the same. */
object RowView {
    /**
     * [namespaces]: the list shows each row's namespace, so the text filter matches it too. [usage] is read for a sort by
     * [SortKey.Cpu] or [SortKey.Memory] only.
     */
    fun apply(
        table: ResourceTable,
        prefs: ListPrefs,
        namespaces: Boolean = false,
        usage: Map<UsageKey, Usage>? = null,
    ): List<ResourceRow> = sort(table, filter(table, prefs.text, prefs.quickFilters, namespaces), prefs.sort, usage)

    fun filter(
        table: ResourceTable,
        text: ListFilter.Text?,
        quick: Set<QuickFilter>,
        namespaces: Boolean = false,
    ): List<ResourceRow> {
        val matcher = text?.let { matcher(it, namespaces) }
        // A saved filter the list does not offer has no chip to turn it off with, so it hides nothing.
        val filters = QuickFilters(table.type.groupKind, table)
        val on = quick.filter { it in filters.offered }
        return table.rows.filter { row ->
            on.all { filters.keeps(it, row) } && (matcher == null || matcher(row) != text.inverse)
        }
    }

    fun sort(table: ResourceTable, rows: List<ResourceRow>, order: SortOrder, usage: Map<UsageKey, Usage>? = null): List<ResourceRow> {
        if (SortKey.isUsage(order.key)) return sortByUsage(rows, order, usage.orEmpty())
        val comparator: Comparator<ResourceRow> = when (val key = order.key) {
            SortKey.Name -> compareBy({ it.ref.name }, { it.ref.namespace.orEmpty() })
            SortKey.Namespace -> compareBy({ it.ref.namespace.orEmpty() }, { it.ref.name })
            // Oldest first ascending, as kubectl sorts by creation timestamp.
            SortKey.Age -> compareBy(nullsLast()) { it.createdAt }
            SortKey.Health -> compareByDescending<ResourceRow> { it.health.severity }.thenBy { it.ref.name }
            is SortKey.Column -> Comparator { a, b -> cellOrder.compare(table.cell(a, key.name), table.cell(b, key.name)) }
        }
        return rows.sortedWith(if (order.descending) comparator.reversed() else comparator)
    }

    /**
     * Rows without a value come last in both directions, never as zero, and equal ones go by name in both, so they do not
     * change places with each read.
     */
    private fun sortByUsage(rows: List<ResourceRow>, order: SortOrder, usage: Map<UsageKey, Usage>): List<ResourceRow> {
        val values = rows.associate { row ->
            val value = usage[UsageKey(row.ref.kind, row.ref.namespace, row.ref.name)]
            row.key to if (order.key == SortKey.Cpu) value?.cpuNanocores else value?.memoryBytes
        }
        val byValue: Comparator<Long> = if (order.descending) reverseOrder() else naturalOrder()
        return rows.sortedWith(
            compareBy<ResourceRow, Long?>(nullsLast(byValue)) {
                values[it.key]
            }.thenBy { it.ref.name }.thenBy { it.ref.namespace.orEmpty() },
        )
    }

    /**
     * A pattern that is not a valid regex is matched literally, so typing `[` does not empty the list. Matches the
     * name and every cell, as the k9s filter does.
     */
    private fun matcher(text: ListFilter.Text, namespaces: Boolean): (ResourceRow) -> Boolean {
        val regex = runCatching { Regex(text.pattern, RegexOption.IGNORE_CASE) }.getOrNull()
        return { row ->
            val namespace = if (namespaces) row.ref.namespace.orEmpty() else ""
            val haystack = sequenceOf(row.ref.name, namespace) + row.cells.asSequence().map { it.display } + row.health.reason.orEmpty()
            haystack.any { value -> regex?.containsMatchIn(value) ?: value.contains(text.pattern, ignoreCase = true) }
        }
    }

    /**
     * The order of a column's cells: by kind first (numbers, times, flags, text, missing), then within the kind. A
     * descriptor's number column may hold "1Gi" beside numbers; comparing a mixed pair as text while numbers compare as
     * numbers is not transitive, and the sort then throws. Numbers compare exactly, an integer beyond a double's
     * precision included, and a [CellValue.LargeInteger] by its value, not its characters.
     */
    internal val cellOrder: Comparator<CellValue> = Comparator { a, b ->
        val byKind = rank(a).compareTo(rank(b))
        if (byKind != 0) return@Comparator byKind
        when {
            a is CellValue.Integer && b is CellValue.Integer -> a.value.compareTo(b.value)
            a is CellValue.Decimal && b is CellValue.Decimal -> a.value.compareTo(b.value)
            a is CellValue.Integer && b is CellValue.Decimal -> compareExactly(a.value, b.value)
            a is CellValue.Decimal && b is CellValue.Integer -> -compareExactly(b.value, a.value)
            a is CellValue.LargeInteger -> compareLarge(a, b)
            b is CellValue.LargeInteger -> -compareLarge(b, a)
            a is CellValue.Time && b is CellValue.Time -> a.value.compareTo(b.value)
            a is CellValue.Flag && b is CellValue.Flag -> a.value.compareTo(b.value)
            a is CellValue.Text && b is CellValue.Text -> a.value.compareTo(b.value, ignoreCase = true).takeIf { it != 0 }
                ?: a.value.compareTo(b.value)
            else -> 0
        }
    }

    private fun rank(cell: CellValue): Int = when (cell) {
        is CellValue.Integer, is CellValue.Decimal, is CellValue.LargeInteger -> 0
        is CellValue.Time -> 1
        is CellValue.Flag -> 2
        is CellValue.Text -> 3
        CellValue.Missing -> 4
    }

    /** [whole] against [decimal] without rounding [whole] to a double; NaN sorts after every number, as `Double` does. */
    private fun compareExactly(whole: Long, decimal: Double): Int = when {
        decimal.isNaN() || decimal >= TWO_TO_63 -> -1
        decimal < -TWO_TO_63 -> 1
        else -> {
            val truncated = decimal.toLong()
            if (whole != truncated) whole.compareTo(truncated) else 0.0.compareTo(decimal - truncated.toDouble())
        }
    }

    /**
     * [large] against another number of the column. Two large ones compare by sign, then by the length and digits of
     * their magnitudes. A [Long] lies between the negative and the positive large ones. Against a double they compare as
     * doubles; on a tie the large one goes outward (after a positive double, before a negative one), which keeps the
     * order transitive with the exact comparison of a [Long] and a double. NaN sorts after every number.
     */
    private fun compareLarge(large: CellValue.LargeInteger, other: CellValue): Int {
        val outward = if (large.negative) -1 else 1
        return when (other) {
            is CellValue.LargeInteger -> when {
                large.negative != other.negative -> outward
                else -> outward * compareMagnitudes(large.magnitude, other.magnitude)
            }
            is CellValue.Decimal -> when {
                other.value.isNaN() -> -1
                else -> large.text.toDouble().compareTo(other.value).takeIf { it != 0 } ?: outward
            }
            else -> outward
        }
    }

    private fun compareMagnitudes(a: String, b: String): Int = a.length.compareTo(b.length).takeIf { it != 0 } ?: a.compareTo(b)

    private const val TWO_TO_63: Double = 9.223372036854775807E18
}

/** Tabs of the detail view. A drill to a pod's containers opens [CONTAINERS]. */
enum class DetailTab { OVERVIEW, CONTAINERS, EVENTS, YAML }

/**
 * Where an intent leads, independent of the navigation library. The `navigation` module maps each target to its
 * serialisable `Route`; the domain cannot see routes because `navigation` depends on the domain.
 */
sealed interface NavTarget {
    data object Home : NavTarget

    data object Clusters : NavTarget

    data object ImportCluster : NavTarget

    data object Settings : NavTarget

    /** Running logs, terminals and port-forwards. Empty in v0.1. */
    data object Activity : NavTarget

    data class ResourceList(
        val cluster: ClusterId,
        val kind: GroupKind,
        val scope: NamespaceScope,
        val filter: ListFilter? = null,
        val fieldSelector: String? = null,
        val ownerUid: String? = null,
    ) : NavTarget

    data class Detail(val cluster: ClusterId, val ref: ObjectRef, val tab: DetailTab = DetailTab.OVERVIEW) : NavTarget

    data class Events(val cluster: ClusterId, val scope: NamespaceScope) : NavTarget

    data class Logs(val cluster: ClusterId, val target: LogTarget, val options: LogOptions = LogOptions()) : NavTarget

    /** My Access: what the credential may do in [namespace], as `kubectl auth can-i --list` prints it. */
    data class Access(val cluster: ClusterId, val namespace: String) : NavTarget

    /** Applying a manifest on [cluster], with [namespace] for objects that name none; null for none. */
    data class Apply(val cluster: ClusterId, val namespace: String?) : NavTarget

    /** The Helm releases of [scope] on [cluster]. */
    data class HelmReleases(val cluster: ClusterId, val scope: NamespaceScope) : NavTarget
}

/** Values to set on the context dock. Null fields stay as they are. A change replaces the list in place. */
data class ContextChange(
    val cluster: ClusterId? = null,
    val namespace: NamespaceScope? = null,
    val kind: GroupKind? = null,
) {
    val isEmpty: Boolean get() = cluster == null && namespace == null && kind == null
}

enum class NamespaceSource {
    /** Listed from the cluster, live. */
    LISTED,

    /** Last listed values: the cluster is unreachable, or without a failure the list is read again. */
    STALE,

    /** The first list is on its way: until then the kubeconfig's namespace and the remembered ones. */
    LOADING,

    /** Listing namespaces is forbidden or failed: kubeconfig namespace, remembered namespaces and manual entry. */
    FALLBACK,
}

/** Rows of the namespace picker, ordered from the thumb upward by the UI: previous, favourites, recents, all. */
data class NamespaceChoices(
    val names: List<String>,
    val source: NamespaceSource,
    val current: NamespaceScope?,
    val previous: NamespaceScope?,
    val favourites: List<String>,
    val recents: List<String>,
    /** True when the list may be incomplete and the user can type a name. */
    val manualEntry: Boolean,
    /** Why listing failed, when [source] is not [NamespaceSource.LISTED]. */
    val failure: KubeFailure? = null,
)
