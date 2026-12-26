package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContent
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.LeftWriteEvent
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
    /** What another app's request to open a cluster asks or says; drawn over everything else. */
    val openCluster: OpenClusterPrompt? = null,
    /** The cluster a request opened without a question: said in the notice bar until dismissed, a lock or a new request. */
    val openedByRequest: ClusterBadge? = null,
) {
    /** True while Back has something to do here: close an overlay, pop a level or go Home. False lets the app close. */
    val consumesBack: Boolean
        get() = hasOverlay || stack.canPop || stack.top != Route.Home

    /** The palette, a picker or another app's request is open: Back and Esc close it before a screen's own handler. */
    val hasOverlay: Boolean get() = openCluster != null || palette != null || picker != null

    /** A screen whose typed or picked input a switch of the context would lose is on the stack. */
    val holdsInput: Boolean get() = stack.routes.any { it.holdsInput }
}

/** A screen whose typed or picked input a switch of the cluster would lose: what a request never closes unasked. */
internal val Route.holdsInput: Boolean
    get() = when (this) {
        is Route.Edit, is Route.Apply, is Route.Terminal, is Route.PortForward, is Route.ClusterSettings, is Route.ClusterLogin,
        is Route.ServerTrust, is Route.ClusterCredential, Route.ImportCluster,
        -> true
        Route.Home, Route.Clusters, Route.Settings, Route.Licences, is Route.LicenceText, Route.Descriptors, Route.Lock, Route.Activity,
        is Route.ResourceList, is Route.Detail, is Route.Events, is Route.Logs, is Route.HelmReleases, is Route.HelmRelease,
        is Route.ConfirmIdentity, is Route.Access,
        -> false
    }

/**
 * What the shell shows for another app's request to open a cluster (spec, "Open from another app"). The addresses come
 * from that app and the names from the user's clusters: both are drawn as untrusted text. Held in memory only.
 */
@Immutable
sealed interface OpenClusterPrompt {
    /**
     * One cluster matched, and the request did not bring a locked pock8s to the front, or a screen that holds input is open:
     * open it only on a yes. [closesWork]: such a screen on the stack would close.
     */
    data class Question(val cluster: OpenClusterChoice, val closesWork: Boolean) : OpenClusterPrompt

    /** Several clusters use the server, or the one that does has a base path: the user picks one or none. */
    data class Chooser(val servers: List<String>, val clusters: List<OpenClusterChoice>, val closesWork: Boolean) : OpenClusterPrompt

    /** No cluster uses [servers]. Nothing else happens; pock8s adds no cluster from a request. */
    data class NotFound(val servers: List<String>) : OpenClusterPrompt
}

/** A cluster the request matched: its badge, its server with any base path, and how it signs in. */
@Immutable
data class OpenClusterChoice(val badge: ClusterBadge, val server: String, val credential: CredentialKind)

/** How a cluster signs in, as the chooser names it: two registrations of one server often differ only by it. */
enum class CredentialKind { TOKEN, CERTIFICATE, OIDC, NONE, UNSUPPORTED }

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

    /** Android refused a text as too large for its clipboard: nothing was copied, and the clipboard is as it was. */
    COPY_REFUSED,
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

    /** The Helm releases of the active cluster and namespace (all of them with all namespaces chosen), from the pickers. */
    data object OpenHelm : ShellIntent

    /** System back, Esc, the back arrow: closes an overlay first, then pops one level, then goes Home. */
    data object Back : ShellIntent

    /** A breadcrumb level, 0 being the list root. */
    data class PopTo(val level: Int) : ShellIntent

    data class Navigate(val route: Route) : ShellIntent

    data object DismissNotice : ShellIntent

    /** A copy of any screen was refused by the platform. */
    data object CopyRefused : ShellIntent

    /** A button of a write whose screen is not on the display: its Cancel while it counts down, Dismiss or Check. */
    data class Write(val event: LeftWriteEvent) : ShellIntent

    /** Authenticates again and opens the cluster's write window for ten minutes (spec, "Production guard rails"). */
    data class OpenWriteWindow(val cluster: ClusterId) : ShellIntent

    /** Closes the write window before its time; the cluster is read-only again at once. */
    data class CloseWriteWindow(val cluster: ClusterId) : ShellIntent

    /** The user's yes to another app's request, or the cluster picked in its chooser. Only a cluster the prompt names opens. */
    data class OpenRequestedCluster(val cluster: ClusterId) : ShellIntent

    /** Stay here, OK, Back, Esc or a tap outside: the request ends and nothing opens. */
    data object DismissOpenCluster : ShellIntent

    /**
     * The shell came on the screen or left it (its lifecycle started or stopped). Another app's request is taken only
     * while the shell is on the screen, so nothing opens behind the QR scanner, a login's browser tab or another app.
     */
    data class ShellOnScreen(val onScreen: Boolean) : ShellIntent
}
