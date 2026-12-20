package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.testing.FakePortForwardErrors
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.forward.PortForwardEntry
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardStart
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import io.github.johnnycube.pock8s.domain.usecase.portforward.StopPortForward
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The gateway's port-forward adapter behind the domain's gate, against the library's fake client and real sockets on
 * this machine: what a confirmed forward listens on and carries, how its failures come out, and that it listens on
 * `127.0.0.1` and on no other address. Real sockets need real time, so these tests run blocking, each bounded.
 */
class PortForwardPortTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val pod = ObjectRef(GroupKind.POD, "team-a", "web-1")
    private val pods = GroupVersionResource("", "v1", "pods")
    private val kubePod = ResourceRef(pods, namespaced = true).obj("web-1", "team-a")

    private class Rig(
        lab: ClusterConfig,
        portCluster: ClusterId = lab.id,
        /** Runs while the adapter opens the client, after it claimed the ticket and before it reads the pod. */
        whileOpening: (WriteWindow) -> Unit = {},
    ) : AutoCloseable {
        val client = serving(lab)
        val time = TimeSource.Monotonic
        val authority = TestWriteAuthority(time, clusters = FakeClusterRepository(listOf(lab)))
        val window = authority.window
        val holder = ClientHolder {
            whileOpening(window)
            client
        }

        /** Bound to [authority]'s guard, as the app's graph binds the gateway to its one guard. */
        val port = writeChannel(portCluster, holder, authority.guard).portForward
        val sessions = FakeClusterSessions(time).apply { session(lab.id).portForward.delegate = port }
        val log = FakeActionLogStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val forwards = PortForwards(time, scope.coroutineContext)
        val gate = authority.writeGate(authority.clusters, sessions, log, TestTime(), SequentialIds())
        val start = StartPortForward(gate, forwards)

        suspend fun awaitState(id: String, predicate: (PortForwardState) -> Boolean): PortForwardEntry =
            withTimeout(10.seconds) { forwards.entries.first { all -> all.any { it.id == id && predicate(it.state) } } }.single {
                it.id ==
                    id
            }

        override fun close() {
            forwards.stopAll(PortForwardStopReason.USER)
            scope.cancel()
        }
    }

    private fun running(phase: String = "Running") = KubeFixtures.pod("web-1", phase = phase)

    private suspend fun Rig.forward(
        target: PortForwardTarget = PortForwardTarget(
            pod,
            8080,
        ),
        cluster: ClusterId = lab.id,
    ): PortForwardStart =
        withTimeout(10.seconds) { start(cluster, target, Confirmation.Implicit()).last() }

    private suspend fun connect(port: Int, address: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))): Socket =
        withContext(Dispatchers.IO) {
            Socket().apply {
                connect(InetSocketAddress(address, port), 2_000)
                soTimeout = 5_000
            }
        }

    @Test
    fun aForwardCarriesALocalConnectionToTheConfirmedPort(): Unit = runBlocking {
        Rig(lab).use { rig ->
            rig.client.put(pods, running())
            val active = assertIs<PortForwardStart.Active>(rig.forward())
            assertTrue(active.localPort >= 1024, "the system picked port ${active.localPort}")
            assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), rig.log.entries.map { it.outcome })

            connect(active.localPort).use { socket ->
                withContext(Dispatchers.IO) {
                    socket.getOutputStream().apply {
                        write("ping".encodeToByteArray())
                        flush()
                    }
                }
                val remote = withTimeout(10.seconds) { rig.client.awaitPortForward() }
                assertEquals(kubePod, remote.pod)
                assertEquals(8080, remote.port)
                assertEquals("ping", withTimeout(10.seconds) { remote.readUntil("ping") })
                remote.write("pong")
                val answer = withContext(Dispatchers.IO) { ByteArray(4).also { socket.getInputStream().readNBytes(it, 0, 4) } }
                assertEquals("pong", answer.decodeToString())
                val counted = rig.awaitState(active.id) { (it as? PortForwardState.Active)?.traffic?.accepted == 1L }
                assertEquals(1, assertIs<PortForwardState.Active>(counted.state).traffic.active)
            }
        }
    }

    @Test
    fun theLocalPortTheUserChoseIsTheOneThatListens(): Unit = runBlocking {
        Rig(lab).use { rig ->
            rig.client.put(pods, running())
            val free = withContext(Dispatchers.IO) { ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort } }
            val active = assertIs<PortForwardStart.Active>(rig.forward(PortForwardTarget(pod, 5432, free)))
            assertEquals(free, active.localPort)
            connect(free).close()
        }
    }

    /**
     * The security model's line: through a forward every app on the device reaches the pod with the user's credentials,
     * so it listens on `127.0.0.1` and nowhere else. Connecting from every other address of this machine, IPv6 loopback
     * included, is refused.
     */
    @Test
    fun theForwardListensOnIpv4LoopbackOnly(): Unit = runBlocking {
        Rig(lab).use { rig ->
            rig.client.put(pods, running())
            val active = assertIs<PortForwardStart.Active>(rig.forward())
            val others = withContext(Dispatchers.IO) {
                NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
                    .filterNot { it is Inet4Address && it.isLoopbackAddress }
                    .filterNot { it is Inet6Address && it.isLinkLocalAddress }
            } + InetAddress.getByName("::1")
            for (address in others.distinct()) {
                assertFailsWith<IOException>("reachable on $address") { connect(active.localPort, address).close() }
            }
            connect(active.localPort).close()
        }
    }

    @Test
    fun aLocalPortInUseStartsNothing(): Unit = runBlocking {
        Rig(lab).use { rig ->
            rig.client.put(pods, running())
            withContext(Dispatchers.IO) { ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }.use { taken ->
                val failed = assertIs<PortForwardStart.Failed>(rig.forward(PortForwardTarget(pod, 8080, taken.localPort)))
                assertEquals(PortForwardFailure.LocalPortInUse(taken.localPort), failed.failure)
            }
            assertEquals(listOf("STARTED" to null, "FAILED" to "LOCAL_PORT_IN_USE"), rig.log.entries.map { it.outcome.name to it.detail })
        }
    }

    @Test
    fun aPodThatDoesNotRunOrIsGoneFailsAtTheStart(): Unit = runBlocking {
        Rig(lab).use { rig ->
            rig.client.put(pods, running(phase = "Pending"))
            assertEquals(PortForwardStart.Failed(PortForwardFailure.PodNotRunning), rig.forward())
            rig.client.put(pods, running(phase = "Succeeded"))
            assertEquals(PortForwardStart.Failed(PortForwardFailure.PodNotRunning), rig.forward())
            val gone = assertIs<PortForwardStart.Failed>(rig.forward(PortForwardTarget(ObjectRef(GroupKind.POD, "team-a", "nope"), 80)))
            assertIs<KubeFailure.NotFound>(assertIs<PortForwardFailure.Kube>(gone.failure).failure)
            assertEquals(
                listOf("FAILED" to "POD_NOT_RUNNING", "FAILED" to "POD_NOT_RUNNING", "FAILED" to "NOT_FOUND"),
                rig.log.entries.filter { it.outcome == ActionOutcome.FAILED }.map { it.outcome.name to it.detail },
            )
        }
    }

    /** A 403 is known only at the first connection; it ends the forward, since every further one would repeat it. */
    @Test
    fun aRefusalOfTheServerEndsTheForward(): Unit = runBlocking {
        Rig(lab).use { rig ->
            rig.client.put(pods, running())
            rig.client.failPortForward(kubePod, FakePortForwardErrors.forbidden("web-1", "team-a"))
            val active = assertIs<PortForwardStart.Active>(rig.forward())
            connect(active.localPort).use { socket ->
                val ended = rig.awaitState(active.id) { it is PortForwardState.Failed }
                val failure = assertIs<PortForwardFailure.Kube>(assertIs<PortForwardState.Failed>(ended.state).failure).failure
                assertIs<KubeFailure.Forbidden>(failure)
                assertEquals(-1, withContext(Dispatchers.IO) { socket.getInputStream().read() }, "closed without data")
            }
            assertFailsWith<IOException> { connect(active.localPort).close() }
        }
    }

    @Test
    fun stopAndTheSessionClosingCloseTheListener(): Unit = runBlocking {
        Rig(lab).use { rig ->
            rig.client.put(pods, running())
            val first = assertIs<PortForwardStart.Active>(rig.forward())
            val second = assertIs<PortForwardStart.Active>(rig.forward())
            StopPortForward(rig.forwards)(first.id)
            rig.awaitState(first.id) { it == PortForwardState.Stopped(PortForwardStopReason.USER, first.localPort) }
            rig.holder.close()
            rig.awaitState(second.id) { it == PortForwardState.Stopped(PortForwardStopReason.SESSION_CLOSED, second.localPort) }
            for (port in listOf(first.localPort, second.localPort)) {
                withTimeout(10.seconds) {
                    while (runCatching { connect(port).close() }.isSuccess) delay(50)
                }
            }
        }
    }

    /**
     * The app locks while the adapter opens the client, after the claim and before it reads the pod: the ticket is asked
     * again right before the listener, so no port opens (M4-2 review M4). (A hook inside the pod's read would need a client
     * of its own that writes, which these tests cannot build without kube-kmp's writes artifact; kube-kmp asks every
     * connection's ticket itself since step A3, data-kube-writes' `PortForwardChannelTest`.)
     */
    @Test
    fun aLockWhileTheClientOpensOpensNoPort(): Unit = runBlocking {
        val rig = Rig(lab) { window -> window.closeAll() }
        rig.use {
            rig.client.put(pods, running())
            assertEquals(PortForwardStart.Failed(PortForwardFailure.TicketRefused), rig.forward())
            // The tray's words for a lapsed confirmation; the log tells the lapse apart from a refused ticket.
            assertEquals("REFUSED" to "LAPSED", rig.log.entries.last().let { it.outcome.name to it.detail })
            assertTrue(rig.client.calls.none { it.verb == Verb.PORT_FORWARD }, "nothing listened: ${rig.client.calls}")
            assertTrue(rig.forwards.entries.value.none { it.running })
        }
    }

    /** Claimed first: a ticket that reached the wrong cluster's port is spent and forwards nothing. */
    @Test
    fun aTicketForAnotherClusterForwardsNothing(): Unit = runBlocking {
        Rig(lab, portCluster = ClusterId("other")).use { rig ->
            rig.client.put(pods, running())
            assertEquals(PortForwardStart.Failed(PortForwardFailure.TicketRefused), rig.forward())
            assertTrue(rig.client.calls.isEmpty(), "not even the pod was read: ${rig.client.calls}")
            assertTrue(rig.forwards.entries.value.none { it.running })
        }
    }

    /**
     * The adapter claims with the guard it was built with, the app's one write authority (review of 9 December 2026), so
     * a ticket of a second authority forwards nothing: one straight from another guard, without a permit or a window, and
     * one a second gate granted after a confirmation. The rig's own authority still forwards on the same port.
     */
    @Test
    fun aTicketOfASecondAuthorityForwardsNothing(): Unit = runBlocking {
        Rig(lab).use { rig ->
            rig.client.put(pods, running())
            val request = PortForwardRequests.request(PortForwardTarget(pod, 8080))
            val forger = TestWriteAuthority(rig.time, clusters = FakeClusterRepository(listOf(lab)))
            assertEquals(PortForwardOpening.TicketRefused, rig.port.open(forger.ticket(lab.id, request), rig.scope))

            val sessions = FakeClusterSessions(rig.time).apply { session(lab.id).portForward.delegate = rig.port }
            val gate = forger.writeGate(forger.clusters, sessions, FakeActionLogStore(), TestTime(), SequentialIds())
            val second = StartPortForward(gate, PortForwards(rig.time, rig.scope.coroutineContext))
            val refused = withTimeout(10.seconds) { second(lab.id, PortForwardTarget(pod, 8080), Confirmation.Implicit()).last() }
            assertEquals(PortForwardStart.Failed(PortForwardFailure.TicketRefused), refused)
            assertTrue(rig.client.calls.isEmpty(), "not even the pod was read: ${rig.client.calls}")

            assertIs<PortForwardStart.Active>(rig.forward())
        }
    }

    /**
     * The gateway builds every session's port-forward port with the authority the app's graph hands it
     * (`WriteAuthorityWiringTest` checks that it is the graph's guard): a ticket of that authority gets past the claim, to
     * the check of the request, and one of a second authority does not. The request names no namespace, so nothing
     * reaches the network either way.
     */
    @Test
    fun theGatewaysSessionsClaimWithTheGatewaysAuthority(): Unit = runBlocking {
        val authority = TestWriteAuthority()
        val gateway = KubeGateway.create(
            GatewayPorts(
                FakeCredentialVault(),
                FakeIdentityRepository(),
                FakeIdentityConsentStore(),
                FakeClusterRepository(),
                FakeLoginBrowser(),
            ),
            clientKeys = { _ -> Outcome.Failure(KubeFailure.NotFound(null)) },
            channels = KubeWriteChannels.forTests(authority.guard),
            masking = KubeFixtures.editMasking(),
            reveals = authority.secretReveals,
        )
        val session = gateway.sessionFactory.create(lab)
        try {
            val forward = PortForwardRequests.request(PortForwardTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), 8080))
            val request = ActionRequest(forward.verb, forward.target, null, forward.names, forward.subresource, body = forward.body)
            assertEquals(PortForwardOpening.TicketRefused, session.portForward.open(TestWriteAuthority().ticket(lab.id, request), this))
            assertEquals(
                PortForwardOpening.Failed(PortForwardFailure.Unsupported),
                session.portForward.open(authority.ticket(lab.id, request), this),
            )
        } finally {
            session.close()
        }
    }
}
