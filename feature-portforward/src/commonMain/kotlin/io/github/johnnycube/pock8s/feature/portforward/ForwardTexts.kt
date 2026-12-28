package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardConnectionFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardChoices
import io.github.johnnycube.pock8s.feature.portforward.generated.Res
import io.github.johnnycube.pock8s.feature.portforward.generated.connection_lost
import io.github.johnnycube.pock8s.feature.portforward.generated.connection_other
import io.github.johnnycube.pock8s.feature.portforward.generated.connection_refused
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_connection_mismatch
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_connection_not_opened
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_local_port_in_use
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_local_port_unavailable
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_pod_not_running
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_protocol
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_rejected
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_server_changed
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_ticket
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_too_many
import io.github.johnnycube.pock8s.feature.portforward.generated.failure_unsupported
import io.github.johnnycube.pock8s.feature.portforward.generated.resolve_no_ready_pod
import io.github.johnnycube.pock8s.feature.portforward.generated.resolve_no_selector
import io.github.johnnycube.pock8s.feature.portforward.generated.resolve_not_forwardable
import io.github.johnnycube.pock8s.feature.portforward.generated.stop_cluster_removed
import io.github.johnnycube.pock8s.feature.portforward.generated.stop_locked
import io.github.johnnycube.pock8s.feature.portforward.generated.stop_max_duration
import io.github.johnnycube.pock8s.feature.portforward.generated.stop_not_visible
import io.github.johnnycube.pock8s.feature.portforward.generated.stop_session
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_active
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_connecting
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_failed
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_stopped
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.saysTheServersWords
import org.jetbrains.compose.resources.stringResource

/** Why a forward did not start or stopped working, as a sentence. */
@Composable
internal fun forwardFailureText(failure: PortForwardFailure): String = when (failure) {
    is PortForwardFailure.Kube -> failureText(failure.failure)
    PortForwardFailure.PodNotRunning -> stringResource(Res.string.failure_pod_not_running)
    is PortForwardFailure.LocalPortInUse -> stringResource(Res.string.failure_local_port_in_use, failure.port)
    is PortForwardFailure.LocalPortUnavailable -> stringResource(Res.string.failure_local_port_unavailable, failure.port)
    PortForwardFailure.ProtocolNotSupported -> stringResource(Res.string.failure_protocol)
    PortForwardFailure.TooManyForwards -> stringResource(Res.string.failure_too_many)
    PortForwardFailure.Unsupported -> stringResource(Res.string.failure_unsupported)
    PortForwardFailure.TicketRefused -> stringResource(Res.string.failure_ticket)
    PortForwardFailure.ServerChanged -> stringResource(Res.string.failure_server_changed)
    PortForwardFailure.ConnectionNotOpened -> stringResource(Res.string.failure_connection_not_opened)
    PortForwardFailure.ConnectionMismatch -> stringResource(Res.string.failure_connection_mismatch)
}

/** Whether the sentence of the failure carries words of the server: shown, never announced (`KubeFailure.saysTheServersWords`). */
internal fun PortForwardFailure.saysTheServersWords(): Boolean = this is PortForwardFailure.Kube && failure.saysTheServersWords()

internal fun StartFailure.saysTheServersWords(): Boolean = this is StartFailure.Forward && failure.saysTheServersWords()

internal fun PortForwardChoices.Reason.saysTheServersWords(): Boolean =
    this is PortForwardChoices.Reason.Kube && failure.saysTheServersWords()

@Composable
internal fun startFailureText(failure: StartFailure): String = when (failure) {
    is StartFailure.Forward -> forwardFailureText(failure.failure)
    is StartFailure.Refused -> failure.reason
    StartFailure.Rejected -> stringResource(Res.string.failure_rejected)
    is StartFailure.TicketRefused -> when (failure.reason) {
        Redemption.Reason.MISMATCH, Redemption.Reason.RISK_CHANGED -> stringResource(Res.string.failure_rejected)
        else -> stringResource(Res.string.failure_ticket)
    }
}

@Composable
internal fun resolveFailureText(reason: PortForwardChoices.Reason): String = when (reason) {
    is PortForwardChoices.Reason.Kube -> failureText(reason.failure)
    PortForwardChoices.Reason.NoSelector -> stringResource(Res.string.resolve_no_selector)
    PortForwardChoices.Reason.NoReadyPod -> stringResource(Res.string.resolve_no_ready_pod)
    PortForwardChoices.Reason.NotForwardable -> stringResource(Res.string.resolve_not_forwardable)
}

/** Why a forward stopped, or null when the user stopped it: [stateWord] says that it did, and there is no more to say. */
@Composable
internal fun stopText(reason: PortForwardStopReason): String? = stringResource(
    when (reason) {
        PortForwardStopReason.USER -> return null
        PortForwardStopReason.LOCKED -> Res.string.stop_locked
        PortForwardStopReason.MAX_DURATION -> Res.string.stop_max_duration
        PortForwardStopReason.CLUSTER_REMOVED -> Res.string.stop_cluster_removed
        PortForwardStopReason.SESSION_CLOSED -> Res.string.stop_session
        PortForwardStopReason.NOT_VISIBLE -> Res.string.stop_not_visible
    },
)

@Composable
internal fun connectionFailureText(failure: PortForwardConnectionFailure): String = stringResource(
    when (failure) {
        PortForwardConnectionFailure.PORT_NOT_LISTENING -> Res.string.connection_refused
        PortForwardConnectionFailure.CONNECTION_LOST -> Res.string.connection_lost
        PortForwardConnectionFailure.OTHER -> Res.string.connection_other
    },
)

/** The state's glyph: never colour alone. */
internal fun PortForwardState.health(): HealthState = when (this) {
    PortForwardState.Connecting -> HealthState.PROGRESSING
    is PortForwardState.Active -> HealthState.HEALTHY
    is PortForwardState.Failed -> HealthState.FAILED
    is PortForwardState.Stopped -> HealthState.SUSPENDED
}

@Composable
internal fun stateWord(state: PortForwardState): String = when (state) {
    PortForwardState.Connecting -> stringResource(Res.string.tray_connecting)
    is PortForwardState.Active -> stringResource(Res.string.tray_active, state.traffic.active)
    is PortForwardState.Failed -> stringResource(Res.string.tray_failed)
    is PortForwardState.Stopped -> stringResource(Res.string.tray_stopped)
}

/** Why it ended, or null while it runs and when the user stopped it. */
@Composable
internal fun endText(state: PortForwardState): String? = when (state) {
    is PortForwardState.Failed -> forwardFailureText(state.failure)
    is PortForwardState.Stopped -> stopText(state.reason)
    PortForwardState.Connecting, is PortForwardState.Active -> null
}

/** The failure's server side when the phone's prompt or a credential resolves it, for the button under the text. */
internal fun toResolve(reason: PortForwardChoices.Reason): KubeFailure? =
    (reason as? PortForwardChoices.Reason.Kube)?.failure?.byPromptOrCredential()

internal fun toResolve(failure: StartFailure): KubeFailure? =
    ((failure as? StartFailure.Forward)?.failure as? PortForwardFailure.Kube)?.failure?.byPromptOrCredential()

private fun KubeFailure.byPromptOrCredential(): KubeFailure? =
    takeIf { it.resolution == FailureResolution.CONFIRM_IDENTITY || it.resolution == FailureResolution.ADD_CREDENTIAL }
