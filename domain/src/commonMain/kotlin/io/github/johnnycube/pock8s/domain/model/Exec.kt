package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import kotlinx.coroutines.flow.Flow

/** The container a terminal opens a shell in. Exec reaches one container of one pod. */
data class ExecTarget(val pod: ObjectRef, val container: String) {
    init {
        require(pod.kind == GroupKind.POD && pod.namespace != null) { "exec needs a namespaced pod, not $pod" }
    }

    /**
     * Whether [container] is a name Kubernetes allows: an RFC 1123 label. The API server never returns another, so any
     * other name came from a broken or hostile source; it is never put into a request, and a screen says so instead of
     * failing on [ExecRequests.request]'s checks.
     */
    val hasValidContainer: Boolean get() = CONTAINER_NAME.matches(container)

    private companion object {
        val CONTAINER_NAME = Regex("[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?")
    }
}

/** The size of a terminal in cells. The view sets it from the window, never a program in the pod. */
data class TerminalSize(val columns: Int, val rows: Int) {
    init {
        require(columns in 1..MAX && rows in 1..MAX) { "terminal size ${columns}x$rows out of 1 to $MAX" }
    }

    private companion object {
        /** The library's bound; the terminal core's own bound (1,000 by 500) is lower. */
        const val MAX = 65_535
    }
}

/**
 * What an exec runs: the [command] in [container], with a terminal. The app chooses the command (a shell, see
 * [ExecRequests.SHELL]); nothing the user or the cluster typed is in it.
 *
 * An exec is a write (spec, "Production guard rails"), so it travels to the gateway as an [ActionRequest] in a ticket of
 * the guard: the container and the command are its body, and the permit binds the body's hash. The adapter opens exactly
 * the exec the ticket's request names ([ExecRequests.spec]), so a screen cannot confirm one container and open another.
 */
data class ExecSpec(val container: String, val command: List<String>)

/** Builds and reads the [ActionRequest] of an exec. One place, so the use case and the gateway agree on the body. */
object ExecRequests {
    /** The `exec` subresource of a pod. */
    const val SUBRESOURCE: String = "exec"

    /**
     * Shell detection: bash when the image has it, else `sh`. `TERM` is set when the runtime did not set it, so `vi` and
     * `less` know what draws: the terminal core is an xterm subset with 256 colours (decision 0004). An image without
     * `/bin/sh` (distroless) fails with "no shell" instead of a terminal that never answers.
     */
    val SHELL: List<String> = listOf(
        "/bin/sh",
        "-c",
        "TERM=\"\${TERM:-xterm-256color}\"; export TERM; if command -v bash >/dev/null 2>&1; then exec bash; fi; exec sh",
    )

    fun request(target: ExecTarget, command: List<String> = SHELL): ActionRequest = ActionRequest(
        verb = ActionVerb.EXEC,
        target = GroupKind.POD,
        namespace = target.pod.namespace,
        names = listOf(target.pod.name),
        subresource = SUBRESOURCE,
        body = encode(ExecSpec(target.container, command)),
    )

    /**
     * The exec [request] names, or null when it is not an exec of one pod with a body this module wrote. The gateway
     * calls this on the request it claimed from the ticket.
     */
    fun spec(request: ActionRequest): ExecSpec? {
        if (request.verb != ActionVerb.EXEC || request.target != GroupKind.POD || request.subresource != SUBRESOURCE) return null
        if (request.namespace == null || request.names.size != 1) return null
        return decode(request.body ?: return null)
    }

    /** The target of an exec request, for the screens and the log. */
    fun target(request: ActionRequest): ExecTarget? {
        val spec = spec(request) ?: return null
        return ExecTarget(ObjectRef(GroupKind.POD, request.namespace, request.names.single()), spec.container)
    }

    /**
     * One line per field, `container` first, then one `command` line per word. A word or a container name with a line
     * break cannot be written, so a body never reads as more words than it was made of.
     */
    private fun encode(spec: ExecSpec): String {
        val fields = listOf(spec.container) + spec.command
        require(spec.container.isNotEmpty() && spec.command.isNotEmpty()) { "exec needs a container and a command" }
        require(fields.none { '\n' in it || '\r' in it }) { "exec fields hold no line breaks" }
        return (listOf("$CONTAINER${spec.container}") + spec.command.map { "$COMMAND$it" }).joinToString("\n")
    }

    private fun decode(body: String): ExecSpec? {
        val lines = body.split('\n')
        val container =
            lines.first().takeIf { it.startsWith(CONTAINER) }?.removePrefix(CONTAINER)?.takeIf { it.isNotEmpty() } ?: return null
        val command = lines.drop(1).map { line -> if (line.startsWith(COMMAND)) line.removePrefix(COMMAND) else return null }
        if (command.isEmpty() || command.any { '\r' in it }) return null
        return ExecSpec(container, command)
    }

    private const val CONTAINER = "container="
    private const val COMMAND = "command="
}

/** Why an exec could not open, or ended without an exit code. */
sealed interface ExecFailure {
    /** A failure every request can have: forbidden, not found, unreachable, timeout, login. */
    data class Kube(val failure: KubeFailure) : ExecFailure

    /** The container is not running: it waits, it ended, or the pod has no node yet. */
    data object ContainerNotRunning : ExecFailure

    /** The pod has no container of that name (any more). */
    data object UnknownContainer : ExecFailure

    /** The image has no `/bin/sh`, as a distroless image. */
    data object NoShell : ExecFailure

    /** The server speaks no exec protocol the app knows (WebSocket `v5` or `v4`), for example behind a proxy that drops upgrades. */
    data object ProtocolNotSupported : ExecFailure

    /**
     * The connection broke, or the server stopped answering its pings. Before the shell opened, kube-kmp says so whenever
     * the upgrade may have left (also for a failed connect or a connect timeout it could not prove happened before), so
     * whether the container started a shell is not known: the action log says unknown (`CONNECTION_LOST`).
     */
    data object ConnectionLost : ExecFailure

    /**
     * The open shell printed faster than the app took it in, until kube-kmp's buffer was full (16 MiB), and the session was
     * ended. Nothing can hold the shell back: the server sends as fast as the network carries.
     */
    data object OutputTooFast : ExecFailure

    /**
     * The server answered the upgrade with [code] and opened no shell, so nothing started: a 4xx that says no more, a 501
     * or 505, which refuse the request as such, or an answer outside 4xx and 5xx that is no upgrade (a proxy's redirect,
     * a 200 page): a server that started a shell answers 101, and a proxy that passed the upgrade on and then failed
     * answers a 5xx. kube-kmp sends the upgrade once (0.5.0), so no second upgrade follows the answer. Answers that say
     * more have their own failure (forbidden, not found, a container that does not run, 429, 401); any other 5xx is
     * [DidNotOpen].
     */
    data class Refused(val code: Int) : ExecFailure

    /**
     * The server, or a proxy in front of it, answered the upgrade with [code] (a 5xx other than 501 and 505: a 502, 503
     * or 504 of a gateway, for one) and opened no shell for the user. The upgrade may have been passed on before the answer, so
     * whether the container started the shell is not known: the action log says unknown. pock8s only ever starts a shell.
     */
    data class DidNotOpen(val code: Int) : ExecFailure

    /**
     * The upgrade's connect failed, so nothing of it left the device and nothing started (kube-kmp's `Unreachable` or
     * connect timeout before the upgrade); opening it again sends it.
     */
    data object NotOpened : ExecFailure

    /** The port could not open this request: the ticket does not hold an exec. A defect, never a server answer. */
    data object Unsupported : ExecFailure

    /** The shell would have opened on another server than the one the user confirmed ([WriteResult.ServerChanged]). */
    data object ServerChanged : ExecFailure

    /** The confirmation lapsed before the upgrade went out ([ExecOpening.Lapsed]): nothing was sent. */
    data object Lapsed : ExecFailure
}

/** Why the app closed an exec session itself. Nothing reconnects by itself after any of them. */
enum class ExecCloseReason {
    /** The user ended it, or the screen went away. */
    USER,

    /** The app locked or went to the background: no exec runs behind the user's back. */
    LOCKED,

    /** The write window the exec was opened in closed or ran out. */
    WINDOW_CLOSED,

    /** The cluster's session closed under it: the cluster was removed, its credentials renewed or the session evicted. */
    SESSION_CLOSED,
}

/** How an exec session ended. */
sealed interface ExecEnd {
    /** The shell exited with [code]. */
    data class Exited(val code: Int) : ExecEnd

    data class Failed(val failure: ExecFailure) : ExecEnd

    data class Closed(val reason: ExecCloseReason) : ExecEnd
}

/** How [io.github.johnnycube.pock8s.domain.port.ExecPort.open] answered. */
sealed interface ExecOpening {
    class Opened(val connection: ExecConnection) : ExecOpening

    data class Failed(val failure: ExecFailure) : ExecOpening

    /** The ticket was used before, ran out, was confirmed before a lock or for a window that closed, or names another cluster. */
    data object TicketRefused : ExecOpening

    /**
     * The port took the ticket, and it lapsed before the upgrade went out ([WriteResult.Lapsed]): the app locked or went
     * to the background, the write window closed, or the confirmation ran out. No shell opened.
     */
    data object Lapsed : ExecOpening

    /**
     * The opening broke off after the upgrade request went out and before the server answered: the caller's scope ended,
     * the session closed, or the client failed in a way that does not say whether the upgrade left. The shell may have
     * started on the server and ended with the connection, so the log says unknown with [reason], not failed (at most
     * once: nothing sends the request again).
     */
    data class Interrupted(val reason: UnknownReason) : ExecOpening
}

/**
 * One open exec session with a terminal: the shell's output in, keys and size out. It lives in the coroutine scope it was
 * opened in, so it ends when that scope ends: a screen's ViewModel, never the app.
 *
 * Everything the shell prints is untrusted bytes for the terminal core; nothing here reads it.
 */
interface ExecConnection {
    /**
     * The shell's output in arrival order (a terminal has no separate error stream). Collect it once; it completes when
     * the session ends, after the last byte.
     */
    val output: Flow<ByteArray>

    /** Sends input. Waits while the connection holds too much unsent; dropped once the session ended. */
    suspend fun write(bytes: ByteArray)

    /** Tells the shell the new size. Dropped once the session ended. */
    suspend fun resize(size: TerminalSize)

    /** How the session ended. Suspends until it has; may be called any number of times. */
    suspend fun awaitEnd(): ExecEnd

    /** Ends the session: the shell gets a hangup. Safe to call more than once, and after the end. */
    fun close()
}
