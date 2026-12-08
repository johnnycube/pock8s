package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContent
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextBarState
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.context.RailState

/** Everything the shell draws. One state for every size class, so a resize changes placement, never content. */
@Immutable
data class ShellState(
    /** False until the first browse context arrived, so the chrome does not flash "Add a cluster" on start. */
    val ready: Boolean = false,
    val bar: ContextBarState = ContextBarState(),
    val rail: RailState = RailState(),
    /** Every configured cluster, for Home. */
    val clusters: List<ClusterRow> = emptyList(),
    val stack: DrillStack = DrillStack(Route.Home),
    val picker: PickerContent? = null,
    /** Set while the palette is open; [PaletteRequest.id] tells a new opening from a recomposition. */
    val palette: PaletteRequest? = null,
    val notice: ShellNotice? = null,
) {
    /** True while Back has something to do here: close an overlay, pop a level or go Home. False lets the app close. */
    val consumesBack: Boolean get() = palette != null || picker != null || stack.canPop || stack.top != Route.Home
}

/** A cluster on Home: its badge and the server it talks to, so two clusters with similar names can be told apart. */
@Immutable
data class ClusterRow(val badge: ClusterBadge, val server: String, val active: Boolean)

/** An opening of the palette. [prefill] is `/` when it was opened with the filter key. */
@Immutable
data class PaletteRequest(val id: Long, val prefill: String = "")

/** A short message about the last intent. Only failures the user can act on; everything else shows in place. */
enum class ShellNotice {
    /** A long press found no previous value. */
    NO_PREVIOUS,

    /** The cluster, namespace or kind could not be set, for example an invalid namespace typed in the picker. */
    SWITCH_FAILED,

    /** The authentication for a write window failed or its proof was refused; the cluster stays read-only. */
    WRITE_WINDOW_NOT_OPENED,
}

sealed interface ShellIntent {
    data object GoHome : ShellIntent

    data class OpenPicker(val slot: ContextSlot) : ShellIntent

    data object ClosePicker : ShellIntent

    data class SelectCluster(val id: ClusterId) : ShellIntent

    /** Ctrl or Cmd with 1 to 9: the cluster at that position in the rail and on Home. */
    data class SelectClusterAt(val index: Int) : ShellIntent

    data class SelectNamespace(val scope: NamespaceScope) : ShellIntent

    data class SelectKind(val kind: GroupKind) : ShellIntent

    /** Long press or right click on a chip. */
    data class Previous(val slot: ContextSlot) : ShellIntent

    /** The star of a picker row or of a cluster on Home. For a cluster, [value] is its id and the star is its pin. */
    data class ToggleFavourite(val slot: ContextSlot, val value: String, val favourite: Boolean) : ShellIntent

    /**
     * A row of Home's "Needs attention": makes the object's cluster, namespace and kind the context and opens the
     * object one level above Home, so Back returns to the feed.
     */
    data class OpenObject(val cluster: ClusterId, val ref: ObjectRef) : ShellIntent

    data class OpenPalette(val prefill: String = "") : ShellIntent

    data object ClosePalette : ShellIntent

    /**
     * The `l` key: the log of the object on screen, as the detail's Logs action opens it. Without such an object the
     * palette opens with `logs`, so its preview says what the verb needs instead of the key doing nothing.
     */
    data object OpenLogs : ShellIntent

    /**
     * My Access of the active cluster and namespace, from the row in the namespace and kind pickers. With all
     * namespaces chosen it shows the namespace of the kubeconfig context, as `kubectl auth can-i --list` does.
     */
    data object OpenAccess : ShellIntent

    /** System back, Esc, the back arrow: closes an overlay first, then pops one level, then goes Home. */
    data object Back : ShellIntent

    /** A breadcrumb level, 0 being the list root. */
    data class PopTo(val level: Int) : ShellIntent

    data class Navigate(val route: Route) : ShellIntent

    data object DismissNotice : ShellIntent

    /** Authenticates again and opens the cluster's write window for ten minutes (spec, "Production guard rails"). */
    data class OpenWriteWindow(val cluster: ClusterId) : ShellIntent

    /** Closes the write window before its time; the cluster is read-only again at once. */
    data class CloseWriteWindow(val cluster: ClusterId) : ShellIntent
}
