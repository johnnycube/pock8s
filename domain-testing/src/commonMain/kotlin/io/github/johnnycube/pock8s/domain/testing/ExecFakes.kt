package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import io.github.johnnycube.pock8s.domain.model.ExecConnection
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecSpec
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.port.ExecPort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update

/**
 * Stands in for the gateway's exec adapter and treats tickets as it does: it claims each one first, so a ticket that was
 * used, ran out, or was confirmed before a lock or in a window that closed opens nothing ([ExecOpening.TicketRefused]).
 * Every exec it opens is a [FakeExecProcess] the test plays, or a [FakeShell] when [shell] makes one.
 */
class FakeExecPort : ExecPort {
    /** Every ticket handed in, used or not. */
    val tickets: MutableList<WriteTicket> = mutableListOf()

    /** What reached the cluster: the requests of the execs that were opened or refused by the server, in order. */
    val sent: MutableList<ActionRequest> = mutableListOf()

    /** The server's answer instead of a session, for example a 403 or a container that does not run. */
    var refusal: (ExecSpec) -> ExecFailure? = { null }

    /** Makes a scripted shell for each new session; null leaves the session to the test. */
    var shell: ((FakeExecProcess) -> Unit)? = null

    /** A real adapter to hand the tickets to, for an adapter's tests behind the gate. Then this fake only records them. */
    var delegate: ExecPort? = null

    private val processes = MutableStateFlow<List<FakeExecProcess>>(emptyList())

    val opened: List<FakeExecProcess> get() = processes.value

    /** The next session opened after [seen] sessions. Suspends until there is one. */
    suspend fun awaitProcess(seen: Int = 0): FakeExecProcess = processes.first { it.size > seen }[seen]

    override suspend fun open(ticket: WriteTicket, size: TerminalSize, scope: CoroutineScope): ExecOpening {
        tickets += ticket
        delegate?.let { return it.open(ticket, size, scope) }
        val request = ticket.claimForTests() ?: return ExecOpening.TicketRefused
        val target = ExecRequests.target(request) ?: return ExecOpening.Failed(ExecFailure.Unsupported)
        val spec = checkNotNull(ExecRequests.spec(request))
        sent += request
        refusal(spec)?.let { return ExecOpening.Failed(it) }
        val process = FakeExecProcess(target, spec, size)
        // The session lives in the caller's scope, as the adapter's does.
        scope.coroutineContext[Job]?.invokeOnCompletion { process.connection.close() }
        processes.update { it + process }
        shell?.invoke(process)
        return ExecOpening.Opened(process.connection)
    }
}

/**
 * The container's side of one fake exec: the test prints output, reads what the terminal typed, sees the resizes and
 * ends the command, as the cluster would. The connection the code under test holds is [connection].
 */
class FakeExecProcess(val target: ExecTarget, val spec: ExecSpec, initialSize: TerminalSize) {
    private val toTerminal = Channel<ByteArray>(Channel.UNLIMITED)
    private val fromTerminal = Channel<ByteArray>(Channel.UNLIMITED)
    private val end = CompletableDeferred<ExecEnd>()
    private val sizes = MutableStateFlow(listOf(initialSize))
    private val typed = MutableStateFlow(ByteArray(0))

    /** Every size the terminal sent, the initial one first. */
    val resizes: StateFlow<List<TerminalSize>> = sizes.asStateFlow()

    /** Called with each piece of input as it arrives, before it is queued for [readInput]. A scripted shell answers here. */
    var onInput: ((ByteArray) -> Unit)? = null

    /** Holds each write until it returns, as a connection does whose other side does not read. */
    var beforeWrite: suspend () -> Unit = {}

    /** Called with each new size. */
    var onResize: ((TerminalSize) -> Unit)? = null

    val isOpen: Boolean get() = !end.isCompleted

    /** All input so far, as UTF-8. */
    val input: String get() = typed.value.decodeToString()

    val connection: ExecConnection = object : ExecConnection {
        override val output: Flow<ByteArray> = toTerminal.receiveAsFlow()

        override suspend fun write(bytes: ByteArray) {
            if (end.isCompleted) return
            beforeWrite()
            typed.update { it + bytes }
            onInput?.invoke(bytes)
            fromTerminal.trySend(bytes)
        }

        override suspend fun resize(size: TerminalSize) {
            if (end.isCompleted) return
            sizes.update { it + size }
            onResize?.invoke(size)
        }

        override suspend fun awaitEnd(): ExecEnd = end.await()

        override fun close() {
            finish(ExecEnd.Closed(ExecCloseReason.USER))
        }
    }

    fun print(text: String) {
        print(text.encodeToByteArray())
    }

    fun print(bytes: ByteArray) {
        if (!end.isCompleted) toTerminal.trySend(bytes)
    }

    /** The next piece of input the terminal sent. */
    suspend fun readInput(): ByteArray = fromTerminal.receive()

    /** Suspends until the input so far contains [text]. */
    suspend fun awaitInput(text: String) {
        typed.first { it.decodeToString().contains(text) }
    }

    /** The command exits with [code]; the output sent so far still arrives. */
    fun exit(code: Int) {
        finish(ExecEnd.Exited(code))
    }

    fun fail(failure: ExecFailure) {
        finish(ExecEnd.Failed(failure))
    }

    private fun finish(how: ExecEnd) {
        if (end.complete(how)) {
            toTerminal.close()
            fromTerminal.close()
        }
    }
}
