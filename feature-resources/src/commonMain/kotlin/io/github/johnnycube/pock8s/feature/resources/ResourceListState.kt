package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FilterLine
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.QuickFilter
import io.github.johnnycube.pock8s.domain.model.QuickFilters
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.rbac.KubectlCommand
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.action.ActionEvent
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.speech.Connection
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Everything the list screen draws. Rows are already filtered, sorted and turned into display strings off the main
 * thread, so the screen only lays out what it gets and 5,000 rows scroll without work per frame.
 */
@Immutable
data class ResourceListState(
    /** Which cluster it is, also when its code changes. The id is never drawn or read out. */
    val clusterId: ClusterId,
    /** Lower-case plural from discovery, for example `pods`; the kind name until discovery answered. */
    val kindLabel: String,
    val scope: NamespaceScope,
    val phase: ListPhase = ListPhase.Syncing,
    /** True while a relist runs and the previous rows stay on screen. */
    val refreshing: Boolean = false,
    /**
     * Set for a kind the server lists but does not watch (PodMetrics, NodeMetrics, ComponentStatus): the list is listed
     * again at this interval while it is on screen, and says so in a quiet note with a Refresh. Null for a watched list.
     */
    val refreshEvery: Duration? = null,
    val columns: List<ColumnModel> = emptyList(),
    val rows: List<RowModel> = emptyList(),
    /** Rows the server sent before the client-side filters. */
    val totalRows: Int = 0,
    val sort: SortOrder = SortOrder(),
    val filter: FilterModel = FilterModel(),
    /** Healthy rows drill on a tap on the body; the info zone exists only when they do (spec, "Row interaction"). */
    val drills: Boolean = false,
    /** False when no object of the list has health: the rows then keep no room for a glyph and the table no Health column. */
    val health: Boolean = true,
    val now: Instant = Instant.DISTANT_PAST,
    val sheet: ActionSheetModel? = null,
    /** The standard action on screen, from the sheet: its input, confirmation, countdown or outcome. */
    val action: ActionFlowState = ActionFlowState(),
    val message: ListMessage? = null,
    /** Short code or name of the cluster, for "Reconnecting to lab"; null while it is not known, as after a restore. */
    val cluster: String? = null,
    /**
     * What a descriptor does for the kind: the badge names the one at work; a broken or mismatched one is a row above
     * the generic list, which never shows without it.
     */
    val comfort: KindComfort = KindComfort.None,
    /** Rows of the table the descriptor could not read: a counter row at the end, nothing hidden silently. */
    val unread: Int = 0,
    /** The saved sort's column, which this table does not have: sorted by name instead, and said so ([ListMessage.SortLost]). */
    val lostSort: String? = null,
    /** The app's descriptors could not be loaded, so the list shows the server's columns only ([ListMessage.DescriptorsNotLoaded]). */
    val descriptorsFailed: Boolean = false,
    /** Node and pod usage from metrics-server, while the list is on screen; null for other kinds or where none is wired. */
    val usage: UsageState? = null,
) {
    /** The usage metrics-server reported for [ref]'s row; null before the first read, when unavailable, or for a row it has none for. */
    fun usageOf(ref: ObjectRef): Usage? = (usage as? UsageState.Ready)?.usage?.get(UsageKey(ref.kind, ref.namespace, ref.name))

    /** Rows that the text or quick filters hide. Shown as a counter row: nothing is hidden silently. */
    val hiddenByFilter: Int get() = totalRows - rows.size

    /**
     * What the list does or waits for, for the activity bar: a first sync, a relist, discovery and the session opening
     * (all [ListPhase.Syncing]), or a watch that reconnects on its own. An established watch is [ListPhase.Ready] and
     * idle, however long it runs; a watch that gave up waits for the user's Retry, not for the cluster.
     */
    val activity: ListActivity?
        get() = when (val phase = phase) {
            ListPhase.Syncing -> ListActivity.LOADING
            is ListPhase.Unreachable -> if (phase.reconnecting) ListActivity.RECONNECTING else null
            else -> null
        }

    /** For a screen reader, with rows on the screen: what the cluster last sent, or what it sends now. */
    val connection: Connection?
        get() = when (phase) {
            ListPhase.Ready -> Connection.LIVE
            is ListPhase.Unreachable -> Connection.LOST.takeIf { totalRows > 0 }
            else -> null
        }

    /** What the body shows. Empty, filtered empty, syncing, forbidden and unreachable never stand in for each other. */
    val content: ListContent
        get() = when (val phase = phase) {
            ListPhase.Syncing -> if (totalRows > 0) rowsOrFilteredEmpty() else ListContent.Syncing
            ListPhase.Ready -> if (totalRows == 0) ListContent.Empty else rowsOrFilteredEmpty()
            is ListPhase.Unreachable -> if (totalRows > 0) rowsOrFilteredEmpty() else ListContent.UnreachableNoData(phase.cause)
            is ListPhase.Forbidden -> ListContent.Forbidden(phase.failure)
            is ListPhase.Failed -> ListContent.Failed(phase.failure)
        }

    private fun rowsOrFilteredEmpty(): ListContent = if (rows.isEmpty()) ListContent.FilteredEmpty else ListContent.Rows
}

/** Where the live list stands, independent of what the filters leave over. */
sealed interface ListPhase {
    data object Syncing : ListPhase

    data object Ready : ListPhase

    data class Forbidden(val failure: KubeFailure.Forbidden) : ListPhase

    /** Rows, if any, are the last good ones; [since] is when the cluster stopped answering. */
    data class Unreachable(val since: Instant, val cause: KubeFailure, val reconnecting: Boolean = true) : ListPhase

    data class Failed(val failure: KubeFailure) : ListPhase
}

/** See [ResourceListState.activity]. */
enum class ListActivity { LOADING, RECONNECTING }

sealed interface ListContent {
    data object Rows : ListContent

    data object Syncing : ListContent

    data object Empty : ListContent

    data object FilteredEmpty : ListContent

    data class Forbidden(val failure: KubeFailure.Forbidden) : ListContent

    data class UnreachableNoData(val cause: KubeFailure) : ListContent

    data class Failed(val failure: KubeFailure) : ListContent
}

/**
 * One column: the server's, or one a descriptor added after them ([descriptor]). [priority] above 0 is shown on expanded
 * layouts only, like `kubectl get -o wide`. [name] is what the header shows, cluster or descriptor text; [key] what sorts
 * it (`descriptor:<name>` for a descriptor's, so a saved sort never takes one for the other).
 */
@Immutable
data class ColumnModel(
    val name: String,
    val priority: Int,
    val numeric: Boolean,
    val key: String = name,
    val descriptor: Boolean = false,
    /** A server column a descriptor column replaces: that column's name. It is kept in the wide set, marked. */
    val replacedBy: String? = null,
    /** Its short values are ages, not amounts ([CellColumn]). */
    val holdsAges: Boolean = false,
) {
    val sortKey: SortKey get() = SortKey.Column(key)
}

/**
 * The column a value of a row comes from, for what a screen reader says of it. [holdsAges] tells `5m`, five minutes, from
 * `5m`, five thousandths of a core. [name] is empty for a value that names itself.
 */
@Immutable
data class CellColumn(val name: String, val holdsAges: Boolean = false)

/**
 * One row, display-ready. [key] is the stable row key from the table, so scroll position and selection survive live
 * updates. [cells] follow [ResourceListState.columns].
 */
@Immutable
data class RowModel(
    val key: String,
    val ref: ObjectRef,
    /** Null for an object without health (a ConfigMap): the row then shows neither a glyph nor a word for it. */
    val health: HealthState?,
    /** Reason from the health verdict; the screen shows the state's own word when it is null. */
    val reason: String?,
    /** Line one, trailing: the most telling column, for example `3/3` ready. */
    val primary: String?,
    /** Line two after the reason: restarts, age, node. */
    val secondary: List<String>,
    val cells: List<String>,
    /** Cells that are points in time (a descriptor's `age` column), by column index: shown as an age that ticks. */
    val times: Map<Int, Instant> = emptyMap(),
    /** The server's cells that hold an age (`12s`, `3 (2m ago)`), by column index: what it counts from ([RunningAges]). */
    val since: Map<Int, ComparableTimeMark> = emptyMap(),
    /** The same for the parts of [secondary], by their index there. */
    val secondarySince: Map<Int, ComparableTimeMark> = emptyMap(),
    /** The same for [primary]. */
    val primarySince: ComparableTimeMark? = null,
    /** The column [primary] comes from, for what a screen reader says of a short value. Empty when it names itself. */
    val primaryColumn: CellColumn = CellColumn(""),
    /** The same for each of [secondary]. */
    val secondaryColumns: List<CellColumn> = emptyList(),
) {
    /** [primary] as it reads now when its age [runs], and as the server wrote it otherwise. */
    fun primaryNow(runs: Boolean): String? = primary?.let { running(it, primarySince, runs) }

    fun secondaryNow(runs: Boolean): List<String> = secondary.mapIndexed { index, text -> running(text, secondarySince[index], runs) }

    fun cellNow(index: Int, runs: Boolean): String = running(cells.getOrElse(index) { "" }, since[index], runs)

    private fun running(text: String, since: ComparableTimeMark?, runs: Boolean): String =
        if (since == null || !runs) text else RunningAges.at(text, since.elapsedNow())
}

@Immutable
data class FilterModel(
    /** What the filter field shows. A line with `-l` stays a draft until submitted ([FilterLine]). */
    val draft: String = "",
    /** The last change of the field that [draft] knows of (`rememberFieldText`). */
    val typed: Int = 0,
    val text: String? = null,
    val inverse: Boolean = false,
    /** Selector that came with the drill, for example the pods of a Deployment. Part of the route, not removable. */
    val routeSelector: String? = null,
    val fieldSelector: String? = null,
    /**
     * The list's label filter: a label tapped in a detail or a selector typed in the field or the palette. Sent to the
     * server with the route's selector. Back drops it first, and so does its chip.
     */
    val labelFilter: LabelSelector? = null,
    /** Why the `-l` part of the submitted draft was refused; nothing was sent. The next edit clears it. */
    val selectorProblem: SelectorProblem? = null,
    val quick: Set<QuickFilter> = emptySet(),
    /** The quick filters this kind has ([QuickFilters]): a list of events has no Failing. */
    val offered: Set<QuickFilter> = QuickFilter.entries.toSet(),
    val failing: Int = 0,
    val warnings: Int = 0,
) {
    val active: Boolean get() = text != null || labelFilter != null || quick.isNotEmpty()

    val draftHasSelector: Boolean get() = FilterLine.hasSelector(draft)
}

/** The read-only action sheet of one row (long press, right click). */
@Immutable
data class ActionSheetModel(
    val row: RowModel,
    /** The cluster's short code; null while it is not known, as after a restore. */
    val cluster: String?,
    val drill: Boolean,
    val writes: List<WriteActionModel>,
    /** The log of a pod or a workload's pods; null for kinds without logs. */
    val logs: LogsActionModel? = null,
    /** True while the access review of the write actions runs. */
    val checking: Boolean = false,
    /** A row of the demo cluster, which applies no manifests: "Apply YAML here" is then disabled and says so. */
    val demo: Boolean = false,
) {
    /** A Namespace row offers "Apply YAML here", which opens the apply screen in it. */
    val applyHere: Boolean get() = row.ref.kind == GroupKind.NAMESPACE

    val applyHereEnabled: Boolean get() = applyHere && !demo

    /**
     * `kubectl get pod api-1 -n shop`, for people who continue in a terminal. Null when the name or the namespace is not
     * a plain word (`KubectlCommand`): they are the cluster's text, and the command is pasted into a shell. The sheet
     * then offers "Copy name" alone.
     */
    val kubectl: String? = KubectlCommand.get(row.ref.kind.toString(), row.ref.name, row.ref.namespace)
}

/**
 * A write action of the sheet: a standard action, or the YAML edit ([action] null). [missing] is the permission the
 * cluster would deny: the action stays visible and disabled, and the sheet words the permission and offers its command
 * when there is one. [checked] is false while the access review is pending: the action is listed and disabled until the
 * cluster answered, so a tap in that time sends nothing the cluster would deny.
 */
@Immutable
data class WriteActionModel(val action: StandardAction?, val missing: MissingPermission? = null, val checked: Boolean = true) {
    /** A null action is Edit YAML, which opens the edit screen instead of a standard action. */
    val enabled: Boolean get() = missing == null && checked
}

/** A read, enabled unless the log is known to be denied; then it stays visible with the missing permission. */
@Immutable
data class LogsActionModel(val missing: MissingPermission? = null) {
    val enabled: Boolean get() = missing == null
}

enum class ReadAction { DETAILS, DRILL, LOGS, YAML, EVENTS }

sealed interface ListMessage {
    data class DrillFailed(val failure: KubeFailure) : ListMessage

    data object NameCopied : ListMessage

    /** "Apply YAML" on the demo cluster: it applies no manifests, so nothing opened. */
    data object NoApplyInDemo : ListMessage

    /** The saved sort's column is not in this list (a descriptor gone or changed): sorted by name, said once. */
    data class SortLost(val column: String) : ListMessage

    /** The descriptors could not be loaded: said once per list, so the generic columns are not taken for all there is. */
    data object DescriptorsNotLoaded : ListMessage
}

sealed interface ListIntent {
    /** [edit] is the field's number of the change. */
    data class FilterChanged(val text: String, val edit: Int = 0) : ListIntent

    /** Enter in the filter field: the `-l` part becomes the list's label filter, the rest the text filter. */
    data object FilterSubmitted : ListIntent

    data object RemoveTextFilter : ListIntent

    /** The chip of the label filter: the same as Back, the list without the filter. */
    data object RemoveLabelFilter : ListIntent

    data class ToggleQuickFilter(val filter: QuickFilter) : ListIntent

    data object ClearFilters : ListIntent

    /** The same key again flips the direction, as a header click does in every table. */
    data class SortBy(val key: SortKey) : ListIntent

    /** Tap on a row body. */
    data class Drill(val key: String) : ListIntent

    /** Tap on the info zone, or on a leaf row, without a detail pane. */
    data class OpenDetail(val key: String) : ListIntent

    data class ShowActions(val key: String) : ListIntent

    data object DismissActions : ListIntent

    data class Read(val key: String, val action: ReadAction) : ListIntent

    /** A write of the sheet: starts the standard action on the row's object; a null action opens it in the YAML editor. */
    data class Act(val key: String, val action: StandardAction?) : ListIntent

    /** A step of the standard action on screen. */
    data class Action(val event: ActionEvent) : ListIntent

    /** The screen came on the display or left it: while it is away the shell shows its confirmed writes. */
    data class OnScreen(val shown: Boolean) : ListIntent

    data object NameCopied : ListIntent

    /** A finger rests on the list: live updates change content but keep the order until it lifts. */
    data class HoldOrder(val held: Boolean) : ListIntent

    data object Retry : ListIntent

    /** List a kind that cannot be watched again now ([ResourceListState.refreshEvery]). */
    data object Refresh : ListIntent

    /** Opens the screen that resolves the failure shown: the login or the server trust. */
    data object Resolve : ListIntent

    data object DismissMessage : ListIntent

    /** "Apply YAML": the apply screen on this cluster, with the list's namespace as its default. Only navigates. */
    data object ApplyYaml : ListIntent

    /** "Apply YAML here" on a Namespace row: the apply screen with that namespace as its default. Only navigates. */
    data class ApplyHere(val key: String) : ListIntent
}
