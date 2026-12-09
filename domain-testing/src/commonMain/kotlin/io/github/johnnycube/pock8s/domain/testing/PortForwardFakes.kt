package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.PortForwardConnectionFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardEnd
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardHandle
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import io.github.johnnycube.pock8s.domain.port.NotificationAccess
import io.github.johnnycube.pock8s.domain.port.PortForwardPort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.TimeSource

/**
 * Stands in for the gateway's port-forward adapter and treats tickets as it does: it claims each one first, so a ticket
 * that was used, ran out, or was confirmed before a lock or in a window that closed forwards nothing
 * ([PortForwardOpening.TicketRefused]). Every forward it opens is a [FakeForward] the test plays; nothing listens.
 */
class FakePortForwardPort : PortForwardPort {
    /** Every ticket handed in, used or not. */
    val tickets: MutableList<WriteTicket> = mutableListOf()

    /** What was forwarded: the requests of the forwards that were opened or refused, in order. */
    val sent: MutableList<ActionRequest> = mutableListOf()

    /** The answer instead of a forward, for example a 403, a pod that does not run or a local port in use. */
    var refusal: (PortForwardTarget) -> PortForwardFailure? = { null }

    /** A real adapter to hand the tickets to, for an adapter's tests behind the gate. Then this fake only records them. */
    var delegate: PortForwardPort? = null

    /** The port "the system picks" for a target that leaves the choice to it; each forward gets the next one. */
    var nextLocalPort: Int = 41_000

    private val forwards = MutableStateFlow<List<FakeForward>>(emptyList())

    val opened: List<FakeForward> get() = forwards.value

    /** The forward opened after [seen] forwards. Suspends until there is one. */
    suspend fun awaitForward(seen: Int = 0): FakeForward = forwards.first { it.size > seen }[seen]

    override suspend fun open(ticket: WriteTicket, scope: CoroutineScope): PortForwardOpening {
        tickets += ticket
        delegate?.let { return it.open(ticket, scope) }
        val request = ticket.claimForTests() ?: return PortForwardOpening.TicketRefused
        val target = PortForwardRequests.target(request) ?: return PortForwardOpening.Failed(PortForwardFailure.Unsupported)
        sent += request
        refusal(target)?.let { return PortForwardOpening.Failed(it) }
        val localPort = if (target.localPort == PortForwardTarget.ANY_LOCAL_PORT) nextLocalPort++ else target.localPort
        val forward = FakeForward(target, localPort)
        // The forward lives in the caller's scope, as the adapter's does.
        scope.coroutineContext[Job]?.invokeOnCompletion { forward.handle.close() }
        forwards.update { it + forward }
        return PortForwardOpening.Opened(forward.handle)
    }
}

/** One fake forward: the test plays the connections and the end, as the cluster and the local clients would. */
class FakeForward(val target: PortForwardTarget, val localPort: Int) {
    private val end = CompletableDeferred<PortForwardEnd>()
    private val endState = MutableStateFlow<PortForwardEnd?>(null)
    private val counts = MutableStateFlow(PortForwardTraffic())

    val isOpen: Boolean get() = endState.value == null

    /** How it ended, once it has. */
    val ended: PortForwardEnd? get() = endState.value

    val handle: PortForwardHandle = object : PortForwardHandle {
        override val localPort: Int get() = this@FakeForward.localPort
        override val traffic: StateFlow<PortForwardTraffic> = counts.asStateFlow()

        override suspend fun awaitEnd(): PortForwardEnd = end.await()

        override fun close() {
            finish(PortForwardEnd.Stopped(PortForwardStopReason.USER))
        }
    }

    /** A local client connects. */
    fun connect() {
        counts.update { it.copy(active = it.active + 1, accepted = it.accepted + 1) }
    }

    /** A local connection ends, with [failure] or cleanly. */
    fun disconnect(failure: PortForwardConnectionFailure? = null) {
        counts.update {
            it.copy(
                active = (it.active - 1).coerceAtLeast(0),
                failed = it.failed + if (failure != null) 1 else 0,
                lastFailure = failure ?: it.lastFailure,
            )
        }
    }

    /** A failure every connection would repeat ends the forward, as a 403 or a pod that ended does. */
    fun fail(failure: PortForwardFailure) {
        finish(PortForwardEnd.Failed(failure))
    }

    /** The cluster's session closed under it. */
    fun sessionClosed() {
        finish(PortForwardEnd.Stopped(PortForwardStopReason.SESSION_CLOSED))
    }

    private fun finish(how: PortForwardEnd) {
        endState.compareAndSet(null, how)
        end.complete(how)
    }
}

/** Notifications as the test says; [requests] and [settingsOpened] count what the user was asked. */
class FakeNotificationAccess(var state: NotificationPermission = NotificationPermission.GRANTED) : NotificationAccess {
    /** What the system dialog answers. */
    var answer: NotificationPermission = NotificationPermission.GRANTED
    var requests: Int = 0
        private set
    var settingsOpened: Int = 0
        private set

    override fun permission(): NotificationPermission = state

    override suspend fun request(): NotificationPermission {
        requests++
        state = answer
        return state
    }

    override suspend fun openSettings(): NotificationPermission {
        settingsOpened++
        state = answer
        return state
    }
}

/**
 * A registry for tests that only pass one on, such as those of the lock or the removal: nothing runs in it until a
 * forward is opened. Tests of forwards pass their own clock and scope.
 */
fun idlePortForwards(): PortForwards = PortForwards(TimeSource.Monotonic, EmptyCoroutineContext)
