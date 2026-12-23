package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * What a port-forward reaches: [podPort] of [pod], from [localPort] on `127.0.0.1` ([ANY_LOCAL_PORT] lets the system
 * choose one). A forward carries TCP to exactly one pod; a service is resolved to its pod before a target exists.
 */
data class PortForwardTarget(val pod: ObjectRef, val podPort: Int, val localPort: Int = ANY_LOCAL_PORT) {
    init {
        require(pod.kind == GroupKind.POD && pod.namespace != null) { "port-forward needs a namespaced pod, not $pod" }
        require(podPort in 1..MAX_PORT) { "pod port $podPort out of 1 to $MAX_PORT" }
        require(isLocalPort(localPort)) { "local port $localPort is neither $ANY_LOCAL_PORT nor in $MIN_LOCAL_PORT to $MAX_PORT" }
    }

    companion object {
        /** The system picks a free port. */
        const val ANY_LOCAL_PORT: Int = 0

        /** Android lets an app bind nothing below 1024, and a desktop needs privileges for it. */
        const val MIN_LOCAL_PORT: Int = 1024

        const val MAX_PORT: Int = 65_535

        fun isLocalPort(port: Int): Boolean = port == ANY_LOCAL_PORT || port in MIN_LOCAL_PORT..MAX_PORT

        fun isPodPort(port: Int): Boolean = port in 1..MAX_PORT
    }
}

/** The limits every forward runs under (spec, "Port-forward"). */
object PortForwardLimits {
    /** A forward ends after this at the latest, on the clock that counts deep sleep. */
    val maxDuration: Duration = 30.minutes

    /** Forwards that connect or run at once, on all clusters together. */
    const val MAX_RUNNING: Int = 5

    /** Local connections one forward carries at once; more wait in the listen backlog. */
    const val MAX_CONNECTIONS: Int = 16

    /** Bytes from the pod held per connection for a local client that is behind; past it that connection fails. */
    const val MAX_BUFFERED_BYTES: Int = 1024 * 1024
}

/**
 * Builds and reads the [ActionRequest] of a port-forward. A forward is a write (spec, "Production guard rails"), so it
 * travels to the gateway in a ticket of the guard: the ports are its body, and the permit binds the body's hash. The
 * adapter forwards exactly what the claimed request names ([target]), so a screen cannot confirm one port and open
 * another.
 */
object PortForwardRequests {
    /** The `portforward` subresource of a pod. */
    const val SUBRESOURCE: String = "portforward"

    fun request(target: PortForwardTarget): ActionRequest = ActionRequest(
        verb = ActionVerb.PORT_FORWARD,
        target = GroupKind.POD,
        namespace = target.pod.namespace,
        names = listOf(target.pod.name),
        subresource = SUBRESOURCE,
        body = "$POD_PORT${target.podPort}\n$LOCAL_PORT${target.localPort}",
    )

    /** The target [request] names, or null when it is not a port-forward of one pod with a body this module wrote. */
    fun target(request: ActionRequest): PortForwardTarget? {
        if (request.verb != ActionVerb.PORT_FORWARD || request.target != GroupKind.POD || request.subresource != SUBRESOURCE) return null
        val namespace = request.namespace ?: return null
        val name = request.names.singleOrNull() ?: return null
        val lines = request.body?.split('\n') ?: return null
        if (lines.size != 2) return null
        val podPort = lines[0].removePrefix(POD_PORT).takeIf { lines[0].startsWith(POD_PORT) }?.toPlainInt() ?: return null
        val localPort = lines[1].removePrefix(LOCAL_PORT).takeIf { lines[1].startsWith(LOCAL_PORT) }?.toPlainInt() ?: return null
        if (!PortForwardTarget.isPodPort(podPort) || !PortForwardTarget.isLocalPort(localPort)) return null
        return PortForwardTarget(ObjectRef(GroupKind.POD, namespace, name), podPort, localPort)
    }

    /** ASCII digits only, no sign, no leading zero: one spelling per number, so two bodies never mean the same ports. */
    private fun String.toPlainInt(): Int? =
        takeIf { it.length in 1..5 && it.all { c -> c in '0'..'9' } && (it == "0" || it[0] != '0') }?.toInt()

    private const val POD_PORT = "podPort="
    private const val LOCAL_PORT = "localPort="
}

/** Why a forward could not start, or why it ended on its own. */
sealed interface PortForwardFailure {
    /** A failure every request can have: forbidden, not found, unreachable, timeout, login. */
    data class Kube(val failure: KubeFailure) : PortForwardFailure

    /** The pod has no node yet, or it ended. */
    data object PodNotRunning : PortForwardFailure

    /** Another program listens on [port] on this device. */
    data class LocalPortInUse(val port: Int) : PortForwardFailure

    /** [port] could not be bound for another reason, for example one the system reserves. */
    data class LocalPortUnavailable(val port: Int) : PortForwardFailure

    /** The server does not speak WebSocket port-forward (`v4.channel.k8s.io`), for example behind a proxy. */
    data object ProtocolNotSupported : PortForwardFailure

    /** [PortForwardLimits.MAX_RUNNING] forwards run already. Nothing was confirmed or sent. */
    data object TooManyForwards : PortForwardFailure

    /** The port could not open this request: the ticket does not hold a port-forward. A defect, never a server answer. */
    data object Unsupported : PortForwardFailure

    /**
     * The confirmation lapsed between the claim and the listener: the app locked or went to the background, the window
     * closed, or the ticket ran out ([PortForwardOpening.Lapsed], or [PortForwardOpening.TicketRefused] when it had
     * lapsed already when the port took it). Nothing listened; a new start asks again.
     */
    data object TicketRefused : PortForwardFailure

    /** The forward would have gone to another server than the one the user confirmed ([WriteResult.ServerChanged]). */
    data object ServerChanged : PortForwardFailure

    /**
     * A connection of a running forward was refused by the ticket's check as a second attempt after its connect failed.
     * kube-kmp 0.5.0 never makes one (it opens each connection once and counts a failed connect as a failed connection
     * while the forward runs on), so this is defence in depth; kube-kmp ends the whole forward on any refusal. Neutral
     * words: the forward may have carried traffic before.
     */
    data object ConnectionNotOpened : PortForwardFailure

    /**
     * A connection of a running forward was refused by the ticket's check because it was not the request the user
     * confirmed (another pod, port or query): a fault of the app or of the library, never of the cluster. Nothing of that
     * connection left; kube-kmp ends the whole forward on any refusal. Neutral words, as for [ConnectionNotOpened]: the
     * forward may have carried traffic before. Before 2026-12-23 it stopped as if the app had locked.
     */
    data object ConnectionMismatch : PortForwardFailure
}

/** Why a forward was stopped. Nothing restarts by itself after any of them. */
enum class PortForwardStopReason {
    /** Stop in the tray or in the notification. */
    USER,

    /**
     * The app locked, or the lock's deadline in the background passed: no forward reaches a cluster with the user's
     * credentials while the app is locked. The write window a forward started in does not end it.
     */
    LOCKED,

    /** It ran for [PortForwardLimits.maxDuration]. */
    MAX_DURATION,

    /** Its cluster was removed. */
    CLUSTER_REMOVED,

    /** The cluster's session closed under it: a login, a new CA, changed safety settings, or eviction. */
    SESSION_CLOSED,

    /** The app left the screen while its notifications are off, so nothing would have shown the forward or stopped it. */
    NOT_VISIBLE,
}

/** Why the last local connection of a forward failed. The forward runs on; the next connection may work. */
enum class PortForwardConnectionFailure {
    /** Nothing listens on the port in the pod (yet). */
    PORT_NOT_LISTENING,

    /** The connection to the cluster broke, or a local client was too far behind. */
    CONNECTION_LOST,
    OTHER,
}

/** The local connections of a running forward. */
data class PortForwardTraffic(
    /** Open now. */
    val active: Int = 0,
    /** Accepted since the start. */
    val accepted: Long = 0,
    /** Ended with a failure since the start. */
    val failed: Long = 0,
    val lastFailure: PortForwardConnectionFailure? = null,
)

/** How a forward ended. */
sealed interface PortForwardEnd {
    data class Failed(val failure: PortForwardFailure) : PortForwardEnd

    data class Stopped(val reason: PortForwardStopReason) : PortForwardEnd
}

/** How [io.github.johnnycube.pock8s.domain.port.PortForwardPort.open] answered. */
sealed interface PortForwardOpening {
    /** The local port listens. Nothing reached the pod yet: each local connection opens its own. */
    class Opened(val handle: PortForwardHandle) : PortForwardOpening

    data class Failed(val failure: PortForwardFailure) : PortForwardOpening

    /** The ticket was used before, ran out, was confirmed before a lock or for a window that closed, or names another cluster. */
    data object TicketRefused : PortForwardOpening

    /**
     * The port took the ticket, and it lapsed before the listener opened ([WriteResult.Lapsed]): the app locked or went
     * to the background, the write window closed, or the confirmation ran out. Nothing listened.
     */
    data object Lapsed : PortForwardOpening
}

/**
 * One listening forward. It runs in the scope it was opened in, which `PortForwards` owns: it ends with that scope, with
 * [close], with the cluster's session, and on a failure that every further connection would repeat.
 */
interface PortForwardHandle {
    /** The local port it listens on, on `127.0.0.1`: the one asked for, or the one the system chose. */
    val localPort: Int

    val traffic: StateFlow<PortForwardTraffic>

    /** How it ended. Suspends until it has; may be called any number of times. */
    suspend fun awaitEnd(): PortForwardEnd

    /** Stops listening and closes every connection. Safe to call more than once, and after the end. */
    fun close()
}
