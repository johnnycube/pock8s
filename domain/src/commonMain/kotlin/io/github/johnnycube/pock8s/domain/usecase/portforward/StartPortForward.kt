package io.github.johnnycube.pock8s.domain.usecase.portforward

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.forward.UrlScheme
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import io.github.johnnycube.pock8s.domain.usecase.write.WriteSender
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Where starting a forward stands. The last value of the flow is one of the terminal states. */
sealed interface PortForwardStart {
    /** Confirmed; the forward is in the tray under [id] and connecting. Cancelling the collection now starts nothing. */
    data class Connecting(val id: String) : PortForwardStart

    /** Terminal: the local port listens. The forward runs in `PortForwards`, whatever the collector does from here. */
    data class Active(val id: String, val localPort: Int) : PortForwardStart

    /** Terminal: the forward could not start. Nothing listens; a forward that was confirmed stays in the tray as failed. */
    data class Failed(val failure: PortForwardFailure) : PortForwardStart

    /** Terminal: the cluster is read-only right now. Open its write window and confirm again. Nothing was confirmed. */
    data object RequiresWriteWindow : PortForwardStart

    /** Terminal: the confirmation does not answer the friction the guard asks for now. Nothing was confirmed. */
    data class Rejected(val reason: String) : PortForwardStart

    /** Terminal: the guard refused at the last moment, for example because the window closed. Nothing was started. */
    data class Refused(val reason: Redemption.Reason) : PortForwardStart
}

/**
 * Starts a port-forward (backlog M5-4). Through a forward every app on the device reaches the pod with the user's
 * credentials, so it is a write (spec, "Production guard rails") and goes through [WriteGate] like every other: the
 * guard confirms the request ([PortForwardRequests.request], which `PlanWrite` plans the same way), the gate redeems the
 * permit, logs a `STARTED` line, hands the ticket to the session's port-forward port and logs the outcome. Only this use
 * case reaches that port (`WriteGateArchitectureTest`), and the port forwards nothing without a ticket.
 *
 * A forward outlives the screen: it runs in [forwards], which takes it over inside the gate's send, a step no cancel
 * interrupts, so a screen that leaves at any moment never leaves a forward running that the registry does not know.
 *
 * A write window guards the start only: the port claims the ticket, and asks it
 * again right before it listens, while the window the forward was confirmed in is open. Once it listens, the forward
 * outlives that window, also its close when the app leaves the screen; it ends on the lock, its Stop, its maximum
 * duration or the removal of its cluster ([PortForwards]). [via] is the service it was resolved from, shown in the tray;
 * [scheme] only shapes the address to open.
 */
@Inject
class StartPortForward(private val gate: WriteGate, private val forwards: PortForwards) {
    operator fun invoke(
        cluster: ClusterId,
        target: PortForwardTarget,
        confirmation: Confirmation,
        via: ObjectRef? = null,
        scheme: UrlScheme = UrlScheme.HTTP,
    ): Flow<PortForwardStart> = flow {
        // Before the gate, so a forward that cannot run is never confirmed or logged.
        val begun = forwards.begin(cluster, target, via, scheme)
            ?: return@flow emit(PortForwardStart.Failed(PortForwardFailure.TooManyForwards))
        var sent = false
        var finished = false
        var failure: PortForwardFailure? = null
        var localPort: Int? = null
        val sender = WriteSender { session, ticket ->
            sent = true
            val answer = try {
                session.portForward.open(ticket, begun.scope)
            } catch (gaveUp: Throwable) {
                // The gate's bound ran out, or the port threw: the gate logs the outcome, the tray must not wait for ever.
                forwards.failed(begun.id, PortForwardFailure.Kube(KubeFailure.SessionClosed))
                throw gaveUp
            }
            when (answer) {
                is PortForwardOpening.Opened -> {
                    val handle = answer.handle
                    if (forwards.opened(begun.id, handle)) {
                        localPort = handle.localPort
                    } else {
                        failure = PortForwardFailure.Kube(KubeFailure.SessionClosed)
                    }
                    WriteResult.Accepted()
                }
                is PortForwardOpening.Failed -> {
                    failure = answer.failure
                    forwards.failed(begun.id, answer.failure)
                    resultOf(answer.failure)
                }
                PortForwardOpening.TicketRefused -> {
                    // Not "the session closed" (M5-4 review L2): the session may be fine, the confirmation lapsed.
                    val refused = PortForwardFailure.TicketRefused
                    failure = refused
                    forwards.failed(begun.id, refused)
                    WriteResult.TicketRefused
                }
                PortForwardOpening.Lapsed -> {
                    // The tray's words for a lapsed confirmation; the log says LAPSED, apart from a refused ticket.
                    val refused = PortForwardFailure.TicketRefused
                    failure = refused
                    forwards.failed(begun.id, refused)
                    WriteResult.Lapsed
                }
            }
        }
        try {
            gate.send(cluster, PortForwardRequests.request(target), confirmation, sender).collect { step ->
                when (step) {
                    is WriteProgress.Confirmed -> emit(PortForwardStart.Connecting(begun.id))
                    WriteProgress.Sending -> Unit
                    is WriteProgress.Finished -> {
                        finished = true
                        val port = localPort
                        if (port != null) {
                            emit(PortForwardStart.Active(begun.id, port))
                        } else {
                            val why = failure ?: failureOf(step.result)
                            // A send the gate gave up on, or a session that failed to open, never reached the port.
                            if (failure == null) forwards.failed(begun.id, why)
                            emit(PortForwardStart.Failed(why))
                        }
                    }
                    WriteProgress.RequiresWriteWindow -> emit(PortForwardStart.RequiresWriteWindow)
                    is WriteProgress.Rejected -> emit(PortForwardStart.Rejected(step.reason))
                    is WriteProgress.Refused -> emit(PortForwardStart.Refused(step.reason))
                }
            }
        } finally {
            // Never confirmed or cancelled before the send: the guard refused, the window was closed, the collector left.
            if (!sent && !finished) forwards.discard(begun.id)
        }
    }

    private fun resultOf(failure: PortForwardFailure): WriteResult = when (failure) {
        is PortForwardFailure.Kube -> WriteResult.Failed(failure.failure)
        PortForwardFailure.ServerChanged -> WriteResult.ServerChanged
        else -> WriteResult.Failed(KubeFailure.Unexpected(detailOf(failure)), detail = detailOf(failure))
    }

    /** Why nothing listens when the port gave no answer of its own: what the gate made of the send. */
    private fun failureOf(result: WriteResult): PortForwardFailure = when {
        result is WriteResult.Failed -> PortForwardFailure.Kube(result.failure)
        result == WriteResult.ServerChanged -> PortForwardFailure.ServerChanged
        result is WriteResult.Unknown && result.reason == UnknownReason.NO_ANSWER -> PortForwardFailure.Kube(KubeFailure.Timeout)
        else -> PortForwardFailure.Kube(KubeFailure.SessionClosed)
    }

    internal companion object {
        /**
         * The action log's word for a failure of the forward's own: fixed words, as R8 renames the classes in the release
         * (`LocalPortInUse` gives `LOCAL_PORT_IN_USE`, as debug builds wrote it).
         */
        fun detailOf(failure: PortForwardFailure): String = when (failure) {
            is PortForwardFailure.Kube -> "KUBE"
            PortForwardFailure.PodNotRunning -> "POD_NOT_RUNNING"
            is PortForwardFailure.LocalPortInUse -> "LOCAL_PORT_IN_USE"
            is PortForwardFailure.LocalPortUnavailable -> "LOCAL_PORT_UNAVAILABLE"
            PortForwardFailure.ProtocolNotSupported -> "PROTOCOL_NOT_SUPPORTED"
            PortForwardFailure.TooManyForwards -> "TOO_MANY_FORWARDS"
            PortForwardFailure.Unsupported -> "UNSUPPORTED"
            PortForwardFailure.TicketRefused -> "TICKET_REFUSED"
            PortForwardFailure.ServerChanged -> "SERVER_CHANGED"
            PortForwardFailure.ConnectionNotOpened -> "CONNECTION_NOT_OPENED"
            PortForwardFailure.ConnectionMismatch -> "CONNECTION_MISMATCH"
        }
    }
}
