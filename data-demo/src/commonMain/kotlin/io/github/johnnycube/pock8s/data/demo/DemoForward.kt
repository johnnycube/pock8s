package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardConnectionFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardEnd
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardHandle
import io.github.johnnycube.pock8s.domain.model.PortForwardLimits
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * A running port-forward of the demo: it answers the connections to [listener] itself, with [DemoHttp], and carries nothing anywhere.
 *
 * It ends like a real one: with [close], with the scope it was opened in, with the cluster's session ([closed]), when the
 * confirmation no longer [holds] (the app locked), and when its pod is there no more. Both of the last are asked anew for every
 * connection, before anything is read from it.
 */
internal class DemoForward(
    private val listener: LoopbackListener,
    private val target: PortForwardTarget,
    private val world: DemoWorld,
    private val closed: StateFlow<Boolean>,
    private val holds: () -> Boolean,
    scope: CoroutineScope,
) : PortForwardHandle {
    private val counts = MutableStateFlow(PortForwardTraffic())
    private val end = CompletableDeferred<PortForwardEnd>()

    // One connection that fails takes neither the others nor the scope of the caller with it.
    private val life = SupervisorJob(scope.coroutineContext[Job])
    private val running = scope + life

    override val localPort: Int = listener.port
    override val traffic: StateFlow<PortForwardTraffic> = counts.asStateFlow()

    init {
        // Also when the scope ended before anything here ran: the listener never outlives it.
        life.invokeOnCompletion { close() }
        running.launch {
            closed.first { it }
            finish(PortForwardEnd.Stopped(PortForwardStopReason.SESSION_CLOSED))
        }
        running.launch { finish(accepting()) }
    }

    override suspend fun awaitEnd(): PortForwardEnd = end.await()

    override fun close() = finish(PortForwardEnd.Stopped(PortForwardStopReason.USER))

    /** Settles the end once, and closes the listener and every connection. */
    private fun finish(how: PortForwardEnd) {
        if (!end.complete(how)) return
        listener.close()
        life.cancel()
    }

    /** Takes one connection after the other until the forward has to end, and says why. */
    private suspend fun accepting(): PortForwardEnd {
        // A connection over the limit waits in the system's queue.
        val slots = Semaphore(PortForwardLimits.MAX_CONNECTIONS)
        while (true) {
            slots.acquire()
            val connection = listener.accept() ?: return PortForwardEnd.Failed(PortForwardFailure.LocalPortUnavailable(localPort))
            val pod = world.now().find(target.pod) as? DemoPod
            val why = when {
                !holds() -> PortForwardEnd.Stopped(PortForwardStopReason.LOCKED)
                pod == null -> PortForwardEnd.Failed(PortForwardFailure.Kube(KubeFailure.NotFound(target.pod)))
                else -> null.also { take(connection, pod, slots) }
            }
            if (why != null) {
                connection.close()
                return why
            }
        }
    }

    private fun take(connection: LoopbackConnection, pod: DemoPod, slots: Semaphore) {
        counts.update { it.copy(active = it.active + 1, accepted = it.accepted + 1) }
        // Not in a finally: that would not run for a coroutine that is cancelled before it starts.
        running.launch { serve(connection, pod) }.invokeOnCompletion {
            connection.close()
            counts.update { it.copy(active = it.active - 1) }
            slots.release()
        }
    }

    private suspend fun serve(connection: LoopbackConnection, pod: DemoPod) {
        val port = target.podPort
        if (pod.containers.none { it.port == port && pod.runs(it) }) {
            return counts.update { it.copy(failed = it.failed + 1, lastFailure = PortForwardConnectionFailure.PORT_NOT_LISTENING) }
        }
        // A name server listens there, but it has nothing to say to a browser.
        if (port == DemoWorld.DNS_PORT) return
        withTimeoutOrNull(CONNECTION_LASTS) {
            val answer = withTimeoutOrNull(HEAD_WITHIN) { answer(connection) }
            if (answer != null) connection.write(answer)
        }
    }

    /** Reads until the request's head is there; null when it gets no answer. */
    private suspend fun answer(connection: LoopbackConnection): ByteArray? {
        var received = ByteArray(0)
        val buffer = ByteArray(DemoHttp.MAX_HEAD)
        while (true) {
            val count = connection.read(buffer)
            if (count < 0) return null
            received += buffer.copyOf(count)
            when (val reply = DemoHttp.reply(received, target.pod.name, target.podPort, localPort)) {
                DemoHttp.Reply.More -> Unit
                DemoHttp.Reply.Nothing -> return null
                is DemoHttp.Reply.Answer -> return reply.bytes
            }
        }
    }

    companion object {
        /** How long a request's head may take. */
        val HEAD_WITHIN = 5.seconds

        /** How long a connection lasts at most. */
        val CONNECTION_LASTS = 10.seconds
    }
}
