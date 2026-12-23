package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.writes.WriteKind
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardEnd
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardHandle
import io.github.johnnycube.pock8s.domain.model.PortForwardLimits
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * A running forward's connections (M4-5 step A3): kube-kmp asks the channel's check before the
 * upgrade of every connection the listener accepts, and the check asks the ticket's session
 * ([io.github.johnnycube.pock8s.domain.guard.WriteTicket.sessionHolds]), not its 15 seconds or the window. So a
 * connection after the lock, after the lock's deadline in the background (with the lock's own timer not fired), after
 * the forward's maximum duration, or to another server than the confirmed one is refused and ends the forward; one after
 * the window closed or the app went to the background is forwarded. The forwards here are not in the registry the lock
 * stops (`PortForwards`), so only the check ends them. Real sockets, so these tests run blocking, each bounded.
 */
class PortForwardChannelTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val pods = GroupVersionResource("", "v1", "pods")
    private val request = PortForwardRequests.request(PortForwardTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), 8080))

    private class Rig(cluster: ClusterConfig, server: String = cluster.endpoint.server.url) : AutoCloseable {
        val time = TestTimeSource()
        val authority = TestWriteAuthority(time, clusters = FakeClusterRepository(listOf(cluster)))
        val client = HookedClient().apply {
            fake.server = server
            fake.put(GroupVersionResource("", "v1", "pods"), running())
        }
        val port = KubeWriteChannels.forTests(authority.guard)
            .forCluster(
                cluster.id,
                FakeConnection(client),
                FakeDiscoveryPort(DiscoveryState.Ready(KubeWriteChannelsTest.CATALOG)),
                testFingerprints(),
            )
            .portForward
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val sessions = FakeClusterSessions(time)
        val lock = LockApp(
            sessions,
            FakeConnectionPool(),
            FakeCredentialVault(),
            PortForwards(time, scope.coroutineContext),
            authority.window,
            FakeTokenRefreshes(),
        )

        override fun close() {
            scope.cancel()
        }

        private fun running() = KubeObject(
            Json.parseToJsonElement(
                """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"web-1","namespace":"team-a","uid":"uid-web-1"},
                "status":{"phase":"Running"}}""",
            ).jsonObject,
        )
    }

    private suspend fun Rig.open(cluster: ClusterConfig): PortForwardHandle =
        assertIs<PortForwardOpening.Opened>(withTimeout(10.seconds) { port.open(authority.ticket(cluster.id, request), scope) }).handle

    /** Connects to the forward's local port and waits until the fake pod has the connection. */
    private suspend fun Rig.forwarded(handle: PortForwardHandle) {
        val before = client.fake.openedPortForwards.size
        connect(handle.localPort).use {
            withTimeout(10.seconds) { client.fake.awaitPortForward { client.fake.openedPortForwards.size > before } }
        }
    }

    /** Connects to the forward's local port and waits for the forward to end. */
    private suspend fun refused(
        handle: PortForwardHandle,
    ): PortForwardEnd = connect(handle.localPort).use { withTimeout(10.seconds) { handle.awaitEnd() } }

    private suspend fun connect(port: Int): Socket = withContext(Dispatchers.IO) {
        Socket().apply {
            connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port), 2_000)
            soTimeout = 5_000
        }
    }

    @Test
    fun everyConnectionAsksTheCheckWithTheConfirmedPodAndPort(): Unit = runBlocking {
        Rig(lab).use { rig ->
            val handle = rig.open(lab)
            rig.forwarded(handle)
            rig.forwarded(handle)
            val upgrades = rig.client.asked.filter { it.kind == WriteKind.PORT_FORWARD }
            assertEquals(2, upgrades.size, "one check per connection, nothing before the first")
            upgrades.forEach { upgrade ->
                assertEquals(listOf("ports" to "8080"), upgrade.query)
                assertEquals("team-a" to "web-1", upgrade.namespace to upgrade.name)
                assertEquals("portforward", upgrade.subresource)
            }
            handle.close()
        }
    }

    @Test
    fun aConnectionAfterTheLockIsRefused(): Unit = runBlocking {
        Rig(lab).use { rig ->
            val handle = rig.open(lab)
            rig.forwarded(handle)
            rig.lock()
            assertEquals(PortForwardEnd.Stopped(PortForwardStopReason.LOCKED), refused(handle))
            assertEquals(1, rig.client.fake.openedPortForwards.size)
        }
    }

    /** The window guards the start only; a trip to the background closes every window and ends no forward. */
    @Test
    fun aConnectionAfterTheWindowClosedIsForwarded(): Unit = runBlocking {
        Rig(lab).use { rig ->
            val handle = rig.open(lab)
            rig.authority.window.closeAll()
            rig.forwarded(handle)
            // The ticket's own 15 seconds do not bound a running forward either.
            rig.time += 1.minutes
            rig.forwarded(handle)
            handle.close()
        }
    }

    /**
     * In the background the app locks at its deadline; the check enforces the deadline itself, so a connection after it
     * is refused even though the lock's timer, which can pause in deep sleep, has not fired.
     */
    @Test
    fun aConnectionAfterTheLocksDeadlineIsRefusedBeforeTheLockRuns(): Unit = runBlocking {
        Rig(lab).use { rig ->
            val handle = rig.open(lab)
            rig.lock.dueAt(rig.time.markNow() + 5.minutes)
            rig.time += 4.minutes
            rig.forwarded(handle)
            rig.time += 2.minutes
            assertEquals(PortForwardEnd.Stopped(PortForwardStopReason.LOCKED), refused(handle))
        }
    }

    @Test
    fun aConnectionAfterTheMaximumDurationIsRefused(): Unit = runBlocking {
        Rig(lab).use { rig ->
            val handle = rig.open(lab)
            rig.time += PortForwardLimits.maxDuration - 1.minutes
            rig.forwarded(handle)
            rig.time += 2.minutes
            // Stopped as locked: the registry's own timer says MAX_DURATION first in the app; the check is the backstop.
            assertEquals(PortForwardEnd.Stopped(PortForwardStopReason.LOCKED), refused(handle))
        }
    }

    /**
     * A forward of a lab ticket on a session whose client sends to the production server listens, as nothing goes out
     * before a connection, and its first connection is refused as a write to another server.
     */
    @Test
    fun aConnectionToAnotherServerIsRefusedAsSuch(): Unit = runBlocking {
        Rig(lab, server = prod.endpoint.server.url).use { rig ->
            val handle = rig.open(lab)
            assertEquals(PortForwardEnd.Failed(PortForwardFailure.ServerChanged), refused(handle))
            assertTrue(rig.client.fake.openedPortForwards.isEmpty())
        }
    }

    /**
     * Defence only (B1 review): kube-kmp 0.5.0 opens each connection once, so the check never sees a connection's second
     * attempt. Made to see one here, it refuses it, opens nothing, and names that connection in neutral words, never
     * "Nothing was changed; confirm again", as the forward may have carried traffic before.
     */
    @Test
    fun aConnectionsSecondAttemptIsRefusedAsThatConnection(): Unit = runBlocking {
        Rig(lab).use { rig ->
            val handle = rig.open(lab)
            rig.client.alter = { it.altered(attempt = 2, earlierFailures = listOf(KubeException.Transport(TransportFailure.Unreachable))) }
            assertEquals(PortForwardEnd.Failed(PortForwardFailure.ConnectionNotOpened), refused(handle))
            assertTrue(rig.client.fake.openedPortForwards.isEmpty())
        }
    }

    /**
     * A connection that is not the confirmed request (another port here) is refused as such, a fault of the app or the
     * library: its own failure, not a stop as if the app had locked (followups 246). Planted: the MISMATCH branch dropped,
     * the end is Stopped(LOCKED) again.
     */
    @Test
    fun aConnectionThatIsNotTheConfirmedRequestFailsAsAMismatch(): Unit = runBlocking {
        Rig(lab).use { rig ->
            val handle = rig.open(lab)
            rig.client.alter = { it.altered(query = listOf("ports" to "9090")) }
            assertEquals(PortForwardEnd.Failed(PortForwardFailure.ConnectionMismatch), refused(handle))
            assertTrue(rig.client.fake.openedPortForwards.isEmpty())
        }
    }
}
