package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.LocalBindException
import io.github.johnnycube.kubekmp.client.LocalPortForwardOptions
import io.github.johnnycube.kubekmp.client.LocalPortForwardState
import io.github.johnnycube.kubekmp.client.LoopbackAddress
import io.github.johnnycube.kubekmp.client.forwardLocalPort
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeFenceRefusedException
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.stream.PortForwardFailureReason
import io.github.johnnycube.kubekmp.stream.portForwardFailureReason
import io.github.johnnycube.kubekmp.writes.WriteKind
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardConnectionFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardEnd
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardHandle
import io.github.johnnycube.pock8s.domain.model.PortForwardLimits
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import io.github.johnnycube.pock8s.domain.port.PortForwardPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds

internal actual fun portForwardPort(cluster: ClusterId, connection: WriteConnection, guard: ActionGuard): PortForwardPort =
    KubePortForwardPort(cluster, connection, guard)

/**
 * The only place in the app that forwards a port (`WritesArchitectureTest`). It forwards what a [WriteTicket] carries
 * and nothing else: one another guard issued forwards nothing, the request is taken from the ticket once, so a used,
 * expired or outdated one (the app locked, the window closed) forwards nothing, and one for another cluster forwards
 * nothing either. The pod and both ports come from the taken request ([PortForwardRequests.target]), never from the
 * caller. The forward runs on the client's writer with a [TicketCheck] ([writerFor]): kube-kmp asks it right before
 * the upgrade of every connection the listener accepts, and it says yes while the ticket's session holds
 * ([WriteTicket.sessionHolds]: no lock since the confirmation, the lock's deadline and the forward's maximum duration
 * not passed) and the upgrade goes to the confirmed server, pod and port. A refused connection ends
 * the forward: [PortForwardFailure.ServerChanged] for another server, [PortForwardFailure.ConnectionNotOpened] for a
 * second attempt (defence only), [PortForwardFailure.ConnectionMismatch] for a connection that is not the confirmed
 * request (a fault, never the cluster's), else stopped as locked.
 *
 * The listener binds `127.0.0.1` and no other address ([LoopbackAddress.IPV4], checked by a test that connects from the
 * device's other addresses): any app on the device reaches the pod through it with the user's credentials, a host on
 * the network must not. The pod is read first, so a forward to a pod that is gone or does not run fails at the start
 * instead of at the first local connection. The forward runs in the caller's scope and ends with that scope, with
 * [PortForwardHandle.close], when the cluster's session closes, and on a failure every further connection would repeat.
 * No byte of the traffic and no address of a local client is logged, kept or put into a failure.
 */
internal class KubePortForwardPort(
    private val cluster: ClusterId,
    private val connection: WriteConnection,
    /** The app's one write authority, from its graph: a ticket another guard issued forwards nothing here. */
    private val guard: ActionGuard,
) : PortForwardPort {
    override suspend fun open(ticket: WriteTicket, scope: CoroutineScope): PortForwardOpening {
        if (!ticket.issuedBy(guard)) return PortForwardOpening.TicketRefused
        val request = ticket.takeSend() ?: return PortForwardOpening.TicketRefused
        // Taken first, so a ticket that reached the wrong session is spent and cannot be tried on the right one later.
        if (ticket.cluster != cluster) return PortForwardOpening.TicketRefused
        val target = PortForwardRequests.target(request) ?: return PortForwardOpening.Failed(PortForwardFailure.Unsupported)
        val namespace = target.pod.namespace ?: return PortForwardOpening.Failed(PortForwardFailure.Unsupported)
        val subject = RequestSubject("create", "", "pods", namespace, target.pod.name, PortForwardRequests.SUBRESOURCE, target.pod)
        val client = when (val opened = withTimeoutOrNull(PREPARE_WAIT) { connection.outcomeOf(subject) { connection.client() } }) {
            null -> return PortForwardOpening.Failed(PortForwardFailure.Kube(KubeFailure.Timeout))
            is Outcome.Failure -> return PortForwardOpening.Failed(PortForwardFailure.Kube(opened.failure))
            is Outcome.Success -> opened.value
        }
        podFailure(client, target, namespace)?.let { return PortForwardOpening.Failed(it) }
        // A screen that left before this point gets nothing started, and the log says failed: nothing went out.
        if (!scope.isActive) return PortForwardOpening.Failed(PortForwardFailure.Kube(KubeFailure.SessionClosed))
        val forward = KubeForward(subject, expected(target, namespace))
        val job = scope.launch { forward.run(client, ticket, target, namespace) }
        forward.job = job
        // The scope may end before the forward's coroutine starts; the opening is answered anyway.
        job.invokeOnCompletion { forward.finish(PortForwardEnd.Stopped(PortForwardStopReason.USER)) }
        // detekt: the cancellation goes on, after what was opened is closed.
        @Suppress("SuspendFunSwallowedCancellation")
        return try {
            forward.opened.await()
        } catch (cancelled: CancellationException) {
            // The caller gave up before the port listened (the gate's bound, a closed scope): nothing may keep running.
            forward.close()
            throw cancelled
        }
    }

    /**
     * Why a forward to the pod cannot work, read from the pod: gone, or not running on a node. A pod the user may not
     * read is no reason to refuse: `pods/portforward` is its own permission, and the server decides on the first
     * connection.
     */
    private suspend fun podFailure(client: KubeClient, target: PortForwardTarget, namespace: String): PortForwardFailure? {
        val read = withTimeoutOrNull(PREPARE_WAIT) {
            connection.outcomeOf(RequestSubject("get", "", "pods", namespace, target.pod.name, ref = target.pod)) {
                client.get(PODS.obj(target.pod.name, namespace))
            }
        } ?: return PortForwardFailure.Kube(KubeFailure.Timeout)
        val pod = when (read) {
            is Outcome.Success -> read.value
            is Outcome.Failure -> return when (read.failure) {
                is KubeFailure.Forbidden -> null
                else -> PortForwardFailure.Kube(read.failure)
            }
        }
        // Running implies a node; Pending (no node or containers starting), Succeeded and Failed cannot be forwarded to.
        return if (pod.string("status", "phase") == RUNNING) null else PortForwardFailure.PodNotRunning
    }

    private inner class KubeForward(private val subject: RequestSubject, private val expected: ExpectedWrite) : PortForwardHandle {
        /** The port's answer: listening, or failed before. */
        val opened = CompletableDeferred<PortForwardOpening>()
        private val end = CompletableDeferred<PortForwardEnd>()
        private val counts = MutableStateFlow(PortForwardTraffic())

        @Volatile
        private var listening: Int = PortForwardTarget.ANY_LOCAL_PORT

        @Volatile
        var job: Job? = null

        override val localPort: Int get() = listening
        override val traffic: StateFlow<PortForwardTraffic> = counts.asStateFlow()

        override suspend fun awaitEnd(): PortForwardEnd = end.await()

        override fun close() {
            finish(PortForwardEnd.Stopped(PortForwardStopReason.USER))
        }

        suspend fun run(client: KubeClient, ticket: WriteTicket, target: PortForwardTarget, namespace: String) {
            // The writer and its check, once built: the check says why it refused a connection.
            var armed: Armed? = null
            // detekt: the cancellation goes on, after the end is told.
            @Suppress("SuspendFunSwallowedCancellation")
            try {
                coroutineScope {
                    val sessionClosed = launch {
                        connection.closed.first { it }
                        finish(PortForwardEnd.Stopped(PortForwardStopReason.SESSION_CLOSED))
                    }
                    try {
                        // Opening the client and reading the pod took time: a lock, a trip to the background or a
                        // window that closed meanwhile starts nothing (M4-2 review M4). The window guards the start
                        // only: every connection after asks the ticket's session through the check, and
                        // PortForwards ends the forward on the lock and its deadline, Stop, its maximum duration and the rest.
                        if (!ticket.stillAllowed()) {
                            opened.complete(PortForwardOpening.Lapsed)
                            finish(PortForwardEnd.Stopped(PortForwardStopReason.LOCKED))
                            return@coroutineScope
                        }
                        val writer = client.writerFor(ticket, expected).also { armed = it }.writer
                        writer.forwardLocalPort(PODS.obj(target.pod.name, namespace), options(target)) { local ->
                            listening = local.localPort
                            opened.complete(PortForwardOpening.Opened(this@KubeForward))
                            // Runs until the forward is cancelled: a state flow never completes.
                            local.state.collect { counts.value = trafficOf(it) }
                        }
                    } finally {
                        sessionClosed.cancel()
                    }
                }
            } catch (cancelled: CancellationException) {
                finish(PortForwardEnd.Stopped(PortForwardStopReason.USER))
                throw cancelled
            } catch (bind: LocalBindException) {
                finish(PortForwardEnd.Failed(bindFailure(bind, target.localPort)))
            } catch (@Suppress("SwallowedException") notSent: KubeException.NotSent) {
                // detekt: the check says why, the exception no more.
                // A connection the check refused, certain and not sent; kube-kmp ends the whole forward on any refusal.
                // Another server is said as such. RETRY is defence only: kube-kmp 0.5.0 opens each connection once and
                // counts a failed connect as a failed connection while the forward runs on, so it cannot occur today;
                // were it to, the words name that connection, not the forward, which may have carried traffic.
                // A connection that was not the confirmed request (MISMATCH) is a fault of the app or the library, said
                // as its own failure in the same neutral words. Any other refusal means the ticket's session ended (the
                // lock, its deadline, the maximum duration), and the forward stops as the lock stops it.
                finish(
                    when (armed?.check?.refusal) {
                        TicketCheck.Refusal.SERVER -> PortForwardEnd.Failed(PortForwardFailure.ServerChanged)
                        TicketCheck.Refusal.RETRY -> PortForwardEnd.Failed(PortForwardFailure.ConnectionNotOpened)
                        TicketCheck.Refusal.MISMATCH -> PortForwardEnd.Failed(PortForwardFailure.ConnectionMismatch)
                        else -> PortForwardEnd.Stopped(PortForwardStopReason.LOCKED)
                    },
                )
            } catch (@Suppress("SwallowedException") closed: KubeClientClosedException) {
                // The session closed the client, before a connection or under one: the forward stops as the session. detekt: that is
                // the whole reason.
                finish(PortForwardEnd.Stopped(PortForwardStopReason.SESSION_CLOSED))
            } catch (@Suppress("SwallowedException") fault: KubeFenceRefusedException) {
                // kube-kmp's run-time fence refused the call: a fault of the library, nothing was sent. detekt: its text is for the
                // library's developers.
                finish(PortForwardEnd.Failed(PortForwardFailure.Kube(LIBRARY_REFUSED)))
            } catch (error: Exception) {
                // A client closed under the forward fails it with a transport error; the session's end is the reason.
                finish(
                    if (connection.closed.value) {
                        PortForwardEnd.Stopped(PortForwardStopReason.SESSION_CLOSED)
                    } else {
                        PortForwardEnd.Failed(failureOf(error))
                    },
                )
            }
        }

        /**
         * Settles the end once and stops the forward's coroutine, which closes the listener and every connection. Before
         * the port listened it answers the opening too: the failure, or a session closed for any other end.
         */
        fun finish(how: PortForwardEnd) {
            val first = end.complete(how)
            opened.complete(
                when (how) {
                    is PortForwardEnd.Failed -> PortForwardOpening.Failed(how.failure)
                    is PortForwardEnd.Stopped -> PortForwardOpening.Failed(PortForwardFailure.Kube(KubeFailure.SessionClosed))
                },
            )
            if (first) job?.cancel()
        }

        private suspend fun failureOf(error: Exception): PortForwardFailure = when ((error as? KubeException)?.portForwardFailureReason) {
            PortForwardFailureReason.POD_NOT_RUNNING -> PortForwardFailure.PodNotRunning
            PortForwardFailureReason.PROTOCOL_NOT_SUPPORTED -> PortForwardFailure.ProtocolNotSupported
            PortForwardFailureReason.FORBIDDEN, PortForwardFailureReason.POD_NOT_FOUND, PortForwardFailureReason.PORT_NOT_LISTENING,
            PortForwardFailureReason.CONNECTION_LOST, null,
            -> PortForwardFailure.Kube(connection.failure(error, subject))
        }
    }

    private companion object {
        val PODS = ResourceRef(GroupVersionResource("", "v1", "pods"), namespaced = true)

        const val RUNNING = "Running"

        /** Opening the client and reading the pod; the WebSockets are bounded by the client's own timeouts. */
        val PREPARE_WAIT = 40.seconds

        /** Every connection's upgrade: the confirmed pod and its port, nothing else. */
        fun expected(target: PortForwardTarget, namespace: String) = ExpectedWrite(
            WriteKind.PORT_FORWARD,
            "",
            "v1",
            "pods",
            PortForwardRequests.SUBRESOURCE,
            namespace,
            target.pod.name,
            query = listOf("ports" to target.podPort.toString()),
        )

        /** Only `127.0.0.1`: the spec's security model, and the address every Android device has. */
        fun options(target: PortForwardTarget) = LocalPortForwardOptions(
            podPort = target.podPort,
            localPort = target.localPort,
            address = LoopbackAddress.IPV4,
            maxConnections = PortForwardLimits.MAX_CONNECTIONS,
            maxBufferedBytes = PortForwardLimits.MAX_BUFFERED_BYTES,
        )

        /** The system's words, as kube-kmp passes them on: `Address already in use` on Linux and Android. */
        fun bindFailure(bind: LocalBindException, port: Int): PortForwardFailure =
            if (bind.message.orEmpty().contains("in use", ignoreCase = true)) {
                PortForwardFailure.LocalPortInUse(port)
            } else {
                PortForwardFailure.LocalPortUnavailable(port)
            }

        fun trafficOf(state: LocalPortForwardState) = PortForwardTraffic(
            active = state.activeConnections,
            accepted = state.acceptedConnections,
            failed = state.failedConnections,
            lastFailure = state.lastFailure?.let { failure ->
                when (failure.portForwardFailureReason) {
                    PortForwardFailureReason.PORT_NOT_LISTENING -> PortForwardConnectionFailure.PORT_NOT_LISTENING
                    PortForwardFailureReason.CONNECTION_LOST -> PortForwardConnectionFailure.CONNECTION_LOST
                    else -> PortForwardConnectionFailure.OTHER
                }
            },
        )
    }
}
