package io.github.johnnycube.pock8s.domain.usecase.exec

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import io.github.johnnycube.pock8s.domain.model.ExecConnection
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import io.github.johnnycube.pock8s.domain.usecase.write.WriteSender
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/** Where opening a shell stands. The last value of the flow is one of the terminal states. */
sealed interface ExecProgress {
    /** Confirmed; the session is being opened. Cancelling the collection now opens nothing. */
    data object Connecting : ExecProgress

    /** Terminal: the shell runs. It lives in the scope passed to [OpenExecSession] and ends with it. */
    class Running(val connection: ExecConnection) : ExecProgress {
        override fun toString(): String = "Running"
    }

    /** Terminal: the server refused, or the session could not open. Nothing runs. */
    data class Failed(val failure: ExecFailure) : ExecProgress

    /** Terminal: the cluster is read-only right now. Open its write window and confirm again. Nothing was opened. */
    data object RequiresWriteWindow : ExecProgress

    /** Terminal: the confirmation does not answer the friction the guard asks for now. Nothing was opened. */
    data class Rejected(val reason: String) : ExecProgress

    /** Terminal: the guard refused at the last moment, for example because the window closed. Nothing was opened. */
    data class Refused(val reason: Redemption.Reason) : ExecProgress
}

/**
 * Opens a shell in a container (backlog M5-3). An exec can change anything in the container, so it is a write
 * (spec, "Production guard rails") and goes through [WriteGate] like every other: the guard confirms the request
 * ([ExecRequests.request], which `PlanWrite` plans the same way), the gate redeems the permit, logs a `STARTED` line,
 * hands the ticket to the session's exec port and logs the outcome (opened, refused or failed). Only this use case
 * reaches the exec port (`WriteGateArchitectureTest`), and the port opens nothing without a ticket.
 *
 * A request ends, a shell lasts. The session lives only as long as the ticket it was opened with would still be good: it
 * closes when the app locks or goes to the background ([ExecCloseReason.LOCKED]), and on a cluster behind a write window
 * when that window closes or runs out ([ExecCloseReason.WINDOW_CLOSED]). It also ends with [scope], so a screen that
 * leaves takes its shell with it, and with the cluster's session. Nothing reconnects by itself.
 */
@Inject
class OpenExecSession(private val gate: WriteGate) {
    operator fun invoke(
        cluster: ClusterId,
        target: ExecTarget,
        size: TerminalSize,
        confirmation: Confirmation,
        scope: CoroutineScope,
    ): Flow<ExecProgress> = flow {
        // Before the gate, so a name no server would return never reaches a request or the log.
        if (!target.hasValidContainer) return@flow emit(ExecProgress.Failed(ExecFailure.UnknownContainer))
        var opening: ExecOpening? = null
        var lease: WriteTicket? = null
        val sender = WriteSender { session, ticket ->
            val answer = session.exec.open(ticket, size, scope)
            opening = answer
            lease = ticket
            answer.result()
        }
        gate.send(cluster, ExecRequests.request(target), confirmation, sender).collect { step ->
            when (step) {
                is WriteProgress.Confirmed -> emit(ExecProgress.Connecting)
                WriteProgress.Sending -> Unit
                is WriteProgress.Finished -> {
                    val opened = opening as? ExecOpening.Opened
                    val ticket = lease
                    if (opened == null || ticket == null) {
                        emit(ExecProgress.Failed(failureOf(opening, step.result)))
                    } else {
                        val connection = LeasedConnection(opened.connection)
                        try {
                            watch(connection, ticket, scope)
                            emit(ExecProgress.Running(connection))
                        } catch (cancelled: CancellationException) {
                            connection.close()
                            throw cancelled
                        }
                    }
                }
                WriteProgress.RequiresWriteWindow -> emit(ExecProgress.RequiresWriteWindow)
                is WriteProgress.Rejected -> emit(ExecProgress.Rejected(step.reason))
                is WriteProgress.Refused -> emit(ExecProgress.Refused(step.reason))
            }
        }
    }

    /** Ends [connection] when its ticket's lock epoch or window ends, and stops watching when the session ended first. */
    private fun watch(connection: LeasedConnection, ticket: WriteTicket, scope: CoroutineScope) {
        val watcher = scope.launch { connection.closeFor(ticket.awaitLapse()) }
        scope.launch {
            connection.awaitEnd()
            watcher.cancel()
        }
    }

    private fun ExecOpening.result(): WriteResult = when (this) {
        is ExecOpening.Opened -> WriteResult.Accepted()
        is ExecOpening.Failed -> when (val failure = failure) {
            is ExecFailure.Kube -> WriteResult.Failed(failure.failure)
            // Logged as the server's answer, `SERVER_<code>`: refused, so not applied.
            is ExecFailure.Refused -> WriteResult.Failed(KubeFailure.Server(failure.code, null))
            // A gateway's 5xx: the upgrade may have reached the container, so it is not known whether a shell started.
            is ExecFailure.DidNotOpen -> WriteResult.Unknown(UnknownReason.SERVER_ERROR)
            // kube-kmp says the connection broke whenever the upgrade may have left, also for a failed connect it could not
            // prove came first, so the container may have started the shell (B1 review). Not known, as for a gateway's 5xx.
            ExecFailure.ConnectionLost -> WriteResult.Unknown(UnknownReason.CONNECTION_LOST)
            // Nothing left the device: logged FAILED with UNREACHABLE.
            ExecFailure.NotOpened -> WriteResult.Failed(KubeFailure.Unreachable(nothingSent = true))
            ExecFailure.ServerChanged -> WriteResult.ServerChanged
            else -> WriteResult.Failed(KubeFailure.Unexpected(detailOf(failure)), detail = detailOf(failure))
        }
        ExecOpening.TicketRefused -> WriteResult.TicketRefused
        ExecOpening.Lapsed -> WriteResult.Lapsed
        is ExecOpening.Interrupted -> WriteResult.Unknown(reason)
    }

    /** Why nothing runs: the port's answer when it gave one, else what the gate made of the send. */
    private fun failureOf(opening: ExecOpening?, result: WriteResult): ExecFailure = when {
        opening is ExecOpening.Failed -> opening.failure
        result == WriteResult.ServerChanged -> ExecFailure.ServerChanged
        opening == ExecOpening.Lapsed || result == WriteResult.Lapsed || result == WriteResult.LapsedAfterAttempt -> ExecFailure.Lapsed
        opening == ExecOpening.TicketRefused || result == WriteResult.TicketRefused -> ExecFailure.Kube(KubeFailure.SessionClosed)
        result is WriteResult.Failed -> ExecFailure.Kube(result.failure)
        result is WriteResult.Unknown && result.reason == UnknownReason.NO_ANSWER -> ExecFailure.Kube(KubeFailure.Timeout)
        result is WriteResult.Unknown && result.reason == UnknownReason.SESSION_CLOSED -> ExecFailure.Kube(KubeFailure.SessionClosed)
        else -> ExecFailure.ConnectionLost
    }

    internal companion object {
        /**
         * The action log's word for a failure of the shell's own: fixed words, as R8 renames the classes in the release
         * (`ContainerNotRunning` gives `CONTAINER_NOT_RUNNING`, as debug builds wrote it).
         */
        fun detailOf(failure: ExecFailure): String = when (failure) {
            is ExecFailure.Kube -> "KUBE"
            ExecFailure.ContainerNotRunning -> "CONTAINER_NOT_RUNNING"
            ExecFailure.UnknownContainer -> "UNKNOWN_CONTAINER"
            ExecFailure.NoShell -> "NO_SHELL"
            ExecFailure.ProtocolNotSupported -> "PROTOCOL_NOT_SUPPORTED"
            ExecFailure.ConnectionLost -> "CONNECTION_LOST"
            // Never logged as things are: the port gives it only for a shell that opened, and the log tells of the opening.
            ExecFailure.OutputTooFast -> "OUTPUT_TOO_FAST"
            is ExecFailure.Refused -> "REFUSED"
            is ExecFailure.DidNotOpen -> "DID_NOT_OPEN"
            ExecFailure.NotOpened -> "NOT_OPENED"
            ExecFailure.Unsupported -> "UNSUPPORTED"
            ExecFailure.ServerChanged -> "SERVER_CHANGED"
            ExecFailure.Lapsed -> "LAPSED"
        }
    }
}

/**
 * The connection as the screen gets it: the port's, plus the reason the app closed it. The port reports a close it was
 * asked for as [ExecCloseReason.USER]; when this use case closed it because the lock epoch or the window ended, the end
 * says so instead. An exit or a failure that came first stays what it was.
 */
private class LeasedConnection(private val inner: ExecConnection) : ExecConnection {
    private val reason = MutableStateFlow<ExecCloseReason?>(null)

    override val output: Flow<ByteArray> get() = inner.output

    override suspend fun write(bytes: ByteArray) = inner.write(bytes)

    override suspend fun resize(size: TerminalSize) = inner.resize(size)

    override suspend fun awaitEnd(): ExecEnd {
        val end = inner.awaitEnd()
        return if (end is ExecEnd.Closed) reason.value?.let { ExecEnd.Closed(it) } ?: end else end
    }

    fun closeFor(why: ExecCloseReason) {
        reason.compareAndSet(null, why)
        inner.close()
    }

    override fun close() = closeFor(ExecCloseReason.USER)
}
