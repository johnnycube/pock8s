package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeFenceRefusedException
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.core.SizeLimit
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.stream.ExecFailureReason
import io.github.johnnycube.kubekmp.stream.ExecOptions
import io.github.johnnycube.kubekmp.stream.ExecSession
import io.github.johnnycube.kubekmp.stream.execFailureReason
import io.github.johnnycube.kubekmp.writes.WriteKind
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import io.github.johnnycube.pock8s.domain.model.ExecConnection
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecSpec
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.port.ExecPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import io.github.johnnycube.kubekmp.stream.TerminalSize as KubeTerminalSize

/**
 * The only place in the app that opens an exec (`WritesArchitectureTest`). It opens what a [WriteTicket] carries and
 * nothing else: a ticket another guard issued opens nothing, the request is taken from the ticket once, so a used,
 * expired or outdated one (the app locked, the window closed) opens nothing, and one for another cluster opens nothing
 * either. The container and the command come from the taken request ([ExecRequests.spec]), never from the caller. The
 * upgrade goes out on the client's writer with a [TicketCheck] ([writerFor]), which kube-kmp asks right before it: a
 * ticket that lapsed meanwhile, an upgrade to another server than the confirmed one, or one with another command,
 * container or terminal setting opens nothing ([ExecOpening.Lapsed], [ExecFailure.ServerChanged],
 * [ExecOpening.TicketRefused]).
 *
 * The session runs in the caller's scope, with a terminal (stdin, tty, the first size with the request), and ends with
 * that scope, with [ExecConnection.close], when the shell exits or fails, and when the cluster's session closes. Output
 * bytes are handed on and never logged, kept or put into a failure.
 */
internal class KubeExecPort(
    private val cluster: ClusterId,
    private val connection: WriteConnection,
    /** The app's one write authority, from its graph: a ticket another guard issued opens nothing here. */
    private val guard: ActionGuard,
) : ExecPort {
    override suspend fun open(ticket: WriteTicket, size: TerminalSize, scope: CoroutineScope): ExecOpening {
        if (!ticket.issuedBy(guard)) return ExecOpening.TicketRefused
        val request = ticket.takeSend() ?: return ExecOpening.TicketRefused
        // Taken first, so a ticket that reached the wrong session is spent and cannot be tried on the right one later.
        if (ticket.cluster != cluster) return ExecOpening.TicketRefused
        val spec = ExecRequests.spec(request) ?: return ExecOpening.Failed(ExecFailure.Unsupported)
        val target = ExecRequests.target(request) ?: return ExecOpening.Failed(ExecFailure.Unsupported)
        val subject = RequestSubject("create", "", "pods", target.pod.namespace, target.pod.name, ExecRequests.SUBRESOURCE, target.pod)
        val client = when (val opened = withTimeoutOrNull(PREPARE_WAIT) { connection.outcomeOf(subject) { connection.client() } }) {
            null -> return ExecOpening.Failed(ExecFailure.Kube(KubeFailure.Timeout))
            is Outcome.Failure -> return ExecOpening.Failed(ExecFailure.Kube(opened.failure))
            is Outcome.Success -> opened.value
        }
        // A screen that left before this point gets nothing started, and the log says failed: nothing went out.
        if (!scope.isActive) return ExecOpening.Failed(ExecFailure.Kube(KubeFailure.SessionClosed))
        val shell = KubeExecConnection(subject, connection)
        val job = scope.launch { shell.run(client, target, spec, size, ticket) }
        shell.job = job
        // The scope may end before the session's coroutine starts or before the server answers; the answer comes anyway.
        job.invokeOnCompletion { shell.finish(ExecEnd.Closed(ExecCloseReason.USER)) }
        // detekt: the cancellation goes on, after what was opened is closed.
        @Suppress("SuspendFunSwallowedCancellation")
        return try {
            shell.opened.await()
        } catch (cancelled: CancellationException) {
            // The caller gave up before the server answered (the gate's bound, a closed scope): nothing may keep running.
            shell.close()
            throw cancelled
        }
    }

    private class KubeExecConnection(private val subject: RequestSubject, private val connection: WriteConnection) : ExecConnection {
        /** The port's answer: opened, failed, or interrupted after the upgrade request went out. */
        val opened = CompletableDeferred<ExecOpening>()

        /** The upgrade request was handed to the client; from here on, an end without an answer may have opened a shell. */
        @Volatile
        private var upgradeSent = false
        private val end = CompletableDeferred<ExecEnd>()
        private val out = Channel<ByteArray>(OUTPUT_PIECES)

        @Volatile
        private var session: ExecSession? = null

        @Volatile
        var job: Job? = null

        override val output: Flow<ByteArray> = out.receiveAsFlow()

        override suspend fun write(bytes: ByteArray) {
            val open = session ?: return
            if (end.isCompleted) return
            quietly { open.write(bytes) }
        }

        override suspend fun resize(size: TerminalSize) {
            val open = session ?: return
            if (end.isCompleted) return
            quietly { open.resize(KubeTerminalSize(size.columns, size.rows)) }
        }

        override suspend fun awaitEnd(): ExecEnd = end.await()

        override fun close() {
            finish(ExecEnd.Closed(ExecCloseReason.USER))
        }

        suspend fun run(client: KubeClient, target: ExecTarget, spec: ExecSpec, size: TerminalSize, ticket: WriteTicket) {
            // detekt: the cancellation goes on, after the end is told.
            @Suppress("SuspendFunSwallowedCancellation")
            try {
                coroutineScope {
                    val sessionClosed = launch {
                        connection.closed.first { it }
                        finish(ExecEnd.Closed(ExecCloseReason.SESSION_CLOSED))
                    }
                    try {
                        // Opening the client took time after the take: a lock or a closed window in it sends nothing (M4-2
                        // review M4). Asked here without taking the ticket again, and by kube-kmp right before the upgrade.
                        if (!ticket.stillAllowed()) {
                            opened.complete(ExecOpening.Lapsed)
                            finish(ExecEnd.Closed(ExecCloseReason.USER))
                            return@coroutineScope
                        }
                        val expected = expected(target, spec)
                        val writer = client.writerFor(ticket, expected).also { armed = it }.writer
                        // From here on, an end without an answer may have opened a shell; a refusal of the check is certain.
                        upgradeSent = true
                        val exit = writer.exec(PODS.obj(target.pod.name, target.pod.namespace), options(spec, size)) { open ->
                            session = open
                            opened.complete(ExecOpening.Opened(this@KubeExecConnection))
                            coroutineScope {
                                val pump = launch { open.output.collect { piece -> out.send(piece.data) } }
                                val exit = open.awaitExit()
                                // The output completes when the session ends: the last bytes before the exit still arrive.
                                pump.join()
                                exit
                            }
                        }
                        finish(ExecEnd.Exited(exit.code))
                    } finally {
                        sessionClosed.cancel()
                    }
                }
            } catch (cancelled: CancellationException) {
                finish(ExecEnd.Closed(ExecCloseReason.USER))
                throw cancelled
            } catch (@Suppress("SwallowedException") notSent: KubeException.NotSent) {
                // Certain: no upgrade went out. Another server is said as such; else the ticket lapsed or the upgrade
                // was not the confirmed one, and the shell was not opened. detekt: the check says why, the exception no more.
                refused(
                    when (armed?.check?.refusal) {
                        TicketCheck.Refusal.SERVER -> ExecOpening.Failed(ExecFailure.ServerChanged)
                        // An upgrade is asked with attempt 1 only (below), so an earlier one was never allowed.
                        TicketCheck.Refusal.LAPSED, TicketCheck.Refusal.LAPSED_AFTER_ATTEMPT -> ExecOpening.Lapsed
                        // Defence only: kube-kmp 0.5.0 asks the check for an upgrade with attempt 1 alone and never
                        // tries an upgrade again, so this cannot occur today. Were it to, nothing of it left.
                        TicketCheck.Refusal.RETRY -> ExecOpening.Failed(ExecFailure.NotOpened)
                        TicketCheck.Refusal.MISMATCH, null -> ExecOpening.TicketRefused
                    },
                )
            } catch (closed: KubeClientClosedException) {
                // The session closed the client. Under the call, the upgrade may have opened a shell, so the opening is
                // interrupted (finish says so once the upgrade was out); before, nothing was sent.
                if (closed.maybeSent) {
                    finish(ExecEnd.Closed(ExecCloseReason.SESSION_CLOSED))
                } else {
                    refused(ExecOpening.Failed(ExecFailure.Kube(KubeFailure.SessionClosed)))
                }
            } catch (@Suppress("SwallowedException") fault: KubeFenceRefusedException) {
                // kube-kmp's run-time fence refused the call: a fault of the library, nothing was sent. detekt: its text is for the
                // library's developers.
                refused(ExecOpening.Failed(ExecFailure.Kube(LIBRARY_REFUSED)))
            } catch (fault: IllegalStateException) {
                // Neither of kube-kmp's typed faults: nothing in it says whether the upgrade left. Once it was handed to
                // the client the shell may have opened, so the opening is interrupted, unknown, as the write channel
                // takes such an exception (SENDER_ERROR), never failed with nothing sent. A shell already open ends failed.
                if (upgradeSent) opened.complete(ExecOpening.Interrupted(UnknownReason.SENDER_ERROR))
                finish(ExecEnd.Failed(failureOf(fault)))
            } catch (error: Exception) {
                finish(ExecEnd.Failed(failureOf(error)))
            }
        }

        private fun expected(target: ExecTarget, spec: ExecSpec): ExpectedWrite = ExpectedWrite(
            WriteKind.EXEC,
            "",
            "v1",
            "pods",
            ExecRequests.SUBRESOURCE,
            target.pod.namespace,
            target.pod.name,
            query = spec.command.map { "command" to it } + listOf("container" to spec.container) +
                listOf("stdin" to "true", "stdout" to "true", "tty" to "true"),
        )

        /** The writer and its check, once built: the check says why it refused the upgrade. */
        @Volatile
        private var armed: Armed? = null

        /** Answers the opening with [answer] before anything went out: never interrupted, as nothing was sent. */
        private fun refused(answer: ExecOpening) {
            opened.complete(answer)
            finish(ExecEnd.Closed(ExecCloseReason.USER))
        }

        /**
         * Settles the end once, closes the output and stops the session's coroutine, which closes the WebSocket. Before the
         * server answered it also answers the opening: the failure, or, for any other end, interrupted once the upgrade
         * request was out and failed before.
         */
        fun finish(how: ExecEnd) {
            val first = end.complete(how)
            opened.complete(
                when {
                    how is ExecEnd.Failed -> ExecOpening.Failed(how.failure)
                    upgradeSent -> ExecOpening.Interrupted(UnknownReason.SESSION_CLOSED)
                    else -> ExecOpening.Failed(ExecFailure.Kube(KubeFailure.SessionClosed))
                },
            )
            if (first) {
                out.close()
                job?.cancel()
            }
        }

        /** Input and resizes after a failure throw it; the end reports the failure, so the screen does not see it twice. */
        private suspend fun quietly(block: suspend () -> Unit) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                // The session's end says what happened.
            }
        }

        /**
         * The failure of [error]. Only before the shell opened ([session] null): an answer of the server that says no
         * more is the upgrade's refusal, nothing started ([ExecFailure.Refused]; also a code outside 4xx and 5xx, which no
         * server that started a shell gives), except a 5xx other than 501 and 505, after which the upgrade may have been
         * passed on ([ExecFailure.DidNotOpen], unknown); a failed connect that kube-kmp proved sent nothing
         * ([ExecFailure.NotOpened]); a lost connection, which kube-kmp reports whenever the upgrade may have left, is
         * unknown too (`OpenExecSession` logs it so). Once the shell opened, a
         * status on its error channel is the session's failure, never a refusal.
         */
        private suspend fun failureOf(error: Exception): ExecFailure = when ((error as? KubeException)?.execFailureReason) {
            ExecFailureReason.CONTAINER_NOT_RUNNING -> ExecFailure.ContainerNotRunning
            ExecFailureReason.UNKNOWN_CONTAINER, ExecFailureReason.CONTAINER_NAME_REQUIRED -> ExecFailure.UnknownContainer
            ExecFailureReason.COMMAND_NOT_FOUND -> ExecFailure.NoShell
            ExecFailureReason.PROTOCOL_NOT_SUPPORTED -> ExecFailure.ProtocolNotSupported
            ExecFailureReason.CONNECTION_LOST -> ExecFailure.ConnectionLost
            ExecFailureReason.FORBIDDEN, ExecFailureReason.POD_NOT_FOUND -> ExecFailure.Kube(connection.failure(error, subject))
            null -> when {
                // Not the size of an answer, as everywhere else: the shell printed faster than the screen took it.
                session != null && error.isBacklog -> ExecFailure.OutputTooFast
                session != null -> ExecFailure.Kube(connection.failure(error, subject))
                error is KubeException.Api && !error.isTooManyRequests && !error.isUnauthorized ->
                    if (error.code in MAYBE_PASSED_ON) ExecFailure.DidNotOpen(error.code) else ExecFailure.Refused(error.code)
                neverLeft(error) != null -> ExecFailure.NotOpened
                else -> ExecFailure.Kube(connection.failure(error, subject).ofWrite())
            }
        }
    }

    private companion object {
        /** kube-kmp ended the session because too much of its output waited to be read. */
        val Exception.isBacklog: Boolean
            get() = ((this as? KubeException.Transport)?.failure as? TransportFailure.ResponseTooLarge)?.limit == SizeLimit.STREAM_BACKLOG

        val PODS = ResourceRef(GroupVersionResource("", "v1", "pods"), namespaced = true)

        /** Opening the client; the upgrade itself is bounded by the client's own timeouts. */
        val PREPARE_WAIT = 40.seconds

        /**
         * Answers to an upgrade after which it is not known whether the container started the shell: a server error
         * other than 501 and 505, as the write channel takes them ([unknownReason]). A 502, 503 or 504 may come from a
         * proxy that passed the upgrade on; only 501 and 505 refuse the request as such.
         */
        val MAYBE_PASSED_ON = (500..599).toSet() - setOf(501, 505)

        /**
         * Pieces of output waiting for the screen. Few: the library buffers what the screen has not read (16 MiB at most,
         * then the session fails), so this adds no second unbounded buffer.
         */
        const val OUTPUT_PIECES = 16

        fun options(spec: ExecSpec, size: TerminalSize) = ExecOptions(
            command = spec.command,
            container = spec.container,
            stdin = true,
            tty = true,
            terminalSize = KubeTerminalSize(size.columns, size.rows),
        )
    }
}
