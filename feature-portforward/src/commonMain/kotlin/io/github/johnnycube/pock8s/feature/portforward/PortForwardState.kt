package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortChoice
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardChoices
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import kotlin.time.Duration

/** The start screen of a forward from a pod or a service (`Route.PortForward`). */
@Immutable
data class PortForwardScreenState(
    /** The pod or service the forward was started from. */
    val ref: ObjectRef,
    val choices: ChoicesState = ChoicesState.Loading,
    /** The index of the chosen port in [ChoicesState.Ready.ports], or null for a port typed in [customPort]. */
    val selected: Int? = null,
    val customPort: String = "",
    /** Empty: the system picks a free port. */
    val localPort: String = "",
    val access: AccessState = AccessState.Checking,
    val step: StartStep = StartStep.Editing,
    /** The last change of a port field that this state knows of (`rememberFieldText`). */
    val typed: Int = 0,
) {
    private val ready: ChoicesState.Ready? get() = choices as? ChoicesState.Ready

    /** The chosen port of the pod, or null while none is chosen or the typed one is no port. */
    val podPort: Int?
        get() = when (val index = selected) {
            null -> customPort.trim().toIntOrNull()?.takeIf(PortForwardTarget::isPodPort)
            else -> ready?.ports?.getOrNull(index)?.takeIf { it.forwardable }?.podPort
        }

    val customPortInvalid: Boolean get() = selected == null && customPort.isNotBlank() && podPort == null

    /** The local port typed, [PortForwardTarget.ANY_LOCAL_PORT] when empty, null when it is no allowed port. */
    val localPortValue: Int?
        get() = if (localPort.isBlank()) {
            PortForwardTarget.ANY_LOCAL_PORT
        } else {
            localPort.trim().toIntOrNull()?.takeIf { it != PortForwardTarget.ANY_LOCAL_PORT && PortForwardTarget.isLocalPort(it) }
        }

    val localPortInvalid: Boolean get() = localPortValue == null

    /** Whether Start may be tapped: a port chosen, the inputs valid, the permission not known to be missing, idle. */
    val canStart: Boolean
        get() = ready != null && podPort != null && !localPortInvalid && access !is AccessState.Missing && step.idle

    /** The forward the inputs describe. */
    val target: PortForwardTarget?
        get() {
            val pod = ready?.pod ?: return null
            val port = podPort ?: return null
            val local = localPortValue ?: return null
            return PortForwardTarget(pod, port, local)
        }

    /** The chosen port as the resolver described it, for the URL's scheme. */
    val choice: PortChoice?
        get() = selected?.let { ready?.ports?.getOrNull(it) } ?: podPort?.let { PortChoice(it, null, null, PortChoice.TCP) }
}

@Immutable
sealed interface ChoicesState {
    data object Loading : ChoicesState

    data class Ready(val pod: ObjectRef, val via: ObjectRef?, val ports: List<PortChoice>) : ChoicesState

    data class Failed(val reason: PortForwardChoices.Reason) : ChoicesState
}

/** What RBAC says about `pods/portforward` of the pod: comfort only, the API server decides. */
@Immutable
sealed interface AccessState {
    data object Checking : AccessState

    /** Allowed, or not known: the server decides on the first connection. */
    data object Unknown : AccessState

    data class Missing(val missing: MissingPermission) : AccessState
}

@Immutable
sealed interface StartStep {
    /** Whether the inputs may change and Start be tapped: nothing asked, failed, or the started forward ended. */
    val idle: Boolean get() = this is Editing || this is Failed || (this is Started && !running)

    data object Editing : StartStep

    data object Planning : StartStep

    data class Confirm(val target: WriteTarget, val friction: Friction, val forward: PortForwardTarget) : StartStep

    data class NeedsWindow(val target: WriteTarget) : StartStep

    data object Connecting : StartStep

    /** Confirmed and in the tray under [id]; [state] follows the registry, so it says when the forward ends. */
    data class Started(val id: String, val podPort: Int, val url: String?, val state: PortForwardState) : StartStep {
        val running: Boolean get() = state is PortForwardState.Connecting || state is PortForwardState.Active
    }

    data class Failed(val failure: StartFailure) : StartStep
}

@Immutable
sealed interface StartFailure {
    data class Forward(val failure: PortForwardFailure) : StartFailure

    /** The guard refused the request before a confirmation; [reason] is its sentence. */
    data class Refused(val reason: String) : StartFailure

    data object Rejected : StartFailure

    data class TicketRefused(val reason: Redemption.Reason) : StartFailure
}

sealed interface PortForwardIntent {
    data class SelectPort(val index: Int?) : PortForwardIntent

    /** [edit] is the field's number of the change, here and in [LocalPort]. */
    data class CustomPort(val text: String, val edit: Int = 0) : PortForwardIntent

    data class LocalPort(val text: String, val edit: Int = 0) : PortForwardIntent

    data object Start : PortForwardIntent

    data class Confirm(val confirmation: Confirmation) : PortForwardIntent

    data object CancelConfirm : PortForwardIntent

    data object OpenWriteWindow : PortForwardIntent

    data object Stop : PortForwardIntent

    data object ShowActivity : PortForwardIntent

    data object Retry : PortForwardIntent

    /** Opens the screen that resolves [failure]: the phone's prompt or the missing credential. */
    data class Resolve(val failure: KubeFailure) : PortForwardIntent

    data object Back : PortForwardIntent
}

/** The activity tray: every forward of the app, running or ended and not dismissed. */
@Immutable
data class ActivityScreenState(
    val rows: List<ForwardRow> = emptyList(),
    /** Whether the notification of running forwards can show; it decides whether they survive the background. */
    val notifications: NotificationPermission = NotificationPermission.GRANTED,
) {
    val notificationsOff: Boolean get() = notifications != NotificationPermission.GRANTED

    /** The notice about notifications shows while one is off and anything is listed, running or not. */
    val showNotificationNotice: Boolean get() = notificationsOff && rows.isNotEmpty()

    /** Android shows its dialog again for these; after the final denial only the app's settings help. */
    val notificationsAskable: Boolean
        get() = notifications == NotificationPermission.NOT_ASKED || notifications == NotificationPermission.DENIED
}

/** One forward as the tray shows it. Names come from the cluster and are drawn as untrusted text. */
@Immutable
data class ForwardRow(
    val id: String,
    /** Null while the clusters are being read, and once the cluster was removed. */
    val clusterCode: String?,
    val environment: Environment?,
    val namespace: String,
    val pod: String,
    /** The service it was started from, or null. */
    val via: String?,
    val podPort: Int,
    /** The local port asked for, 0 for any. */
    val requestedLocalPort: Int,
    val url: String?,
    val state: PortForwardState,
    /** How long it has run; zero once it ended. */
    val elapsed: Duration,
    /** How long it may still run; zero once it ended. */
    val remaining: Duration,
) {
    val running: Boolean get() = state is PortForwardState.Connecting || state is PortForwardState.Active
}

sealed interface ActivityIntent {
    data class Stop(val id: String) : ActivityIntent

    data class Dismiss(val id: String) : ActivityIntent

    data object AllowNotifications : ActivityIntent

    /** The screen came back, for example from the system's settings: the permission may have changed. */
    data object Refresh : ActivityIntent
}
