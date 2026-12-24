package io.github.johnnycube.pock8s.app

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.platform.ElapsedRealtimeTimeSource
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The app has one write authority, and the real graph wires it so (review of 9 December 2026): one guard, which reads
 * cluster profiles from the graph's own repository, and whose tickets are the only ones the gateway's write, exec and
 * port-forward ports act on. A second guard or a gate on another repository would then get nothing past the ports or the
 * guard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class WriteAuthorityWiringTest {
    private val graph = createGraphFactory<AppGraph.Factory>().create(ApplicationProvider.getApplicationContext<Application>())

    /**
     * The guard's identity (M4-5, step A2): the write channel is a singleton of the graph, built by Metro with the graph's
     * guard, the gateway's sessions take their ports from that channel and no other, and the write gate confirms with that
     * same guard.
     */
    @Test
    fun `the graph has one guard, on its own repository and window, and the write channel sends only its tickets`() {
        val guard = graph.actionGuard
        assertSame(guard, graph.actionGuard)
        assertTrue(guard.readsProfilesFrom(graph.clusterRepository), "the guard reads the graph's repository")
        assertTrue(guard.checksWindow(graph.writeWindow), "the guard checks the graph's one window")
        val channels = graph.kubeWriteChannels
        assertSame(channels, graph.kubeWriteChannels, "one write channel")
        assertTrue(channels.sendsOnlyTicketsOf(guard), "the write channel sends only the graph's guard's tickets")
        assertFalse(channels.sendsOnlyTicketsOf(TestWriteAuthority().guard))
        assertTrue(graph.kubeGateway.sendsThrough(channels), "the gateway's sessions take their ports from the graph's channel")
        assertTrue(graph.kubeGateway.sendsOnlyTicketsOf(guard))
        // The gate the screens confirm with asks that same guard, so what it confirms is what the channel sends (spec 8.2).
        assertTrue(graph.writeGate.confirmsWith(guard), "the write gate confirms with the graph's guard")
        assertFalse(graph.writeGate.confirmsWith(TestWriteAuthority().guard))
    }

    /**
     * The masked values of an edit (M4-1): the graph holds one fingerprint key for the process, and the gateway's edit
     * ports mask with it, so the fingerprints of an opened object and of the write channel's answer can be compared.
     */
    @Test
    fun `the graph has one fingerprint key and the gateway's edit ports mask with it`() {
        val fingerprints = graph.maskFingerprints
        assertSame(fingerprints, graph.maskFingerprints, "one key per process")
        assertTrue(graph.kubeGateway.masksWith(fingerprints))
        assertFalse(graph.kubeGateway.masksWith(MaskFingerprints(FakeSha256) { count -> ByteArray(count) }))
        assertEquals(fingerprints.of("same"), graph.maskFingerprints.of("same"))
    }

    /** Else a login or a refresh at a provider on the LAN would fail on Android 17 without saying why. */
    @Test
    fun `the gateway asks the phone's local network permission why a provider was not reached`() {
        assertTrue(graph.kubeGateway.explainsLoginsWith(graph.localNetworkAccess))
    }

    /**
     * The port-forward port of a session the graph's gateway opens is bound to that guard too: a ticket of a second
     * authority opens nothing on it (M5-4). `PortForwardPortTest` shows that the gateway's own authority gets past the
     * claim. The request names no namespace, and the ticket is refused before it is read, so nothing reaches a network.
     */
    @Test
    fun `a session of the graph's gateway forwards no ticket of a second authority`(): Unit = runBlocking {
        val session = graph.kubeGateway.sessionFactory.create(Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN))
        try {
            val forward = PortForwardRequests.request(PortForwardTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), 8080))
            val request = ActionRequest(forward.verb, forward.target, null, forward.names, forward.subresource, body = forward.body)
            val forged = TestWriteAuthority().ticket(ClusterId("lab"), request)
            assertEquals(PortForwardOpening.TicketRefused, session.portForward.open(forged, this))
        } finally {
            session.close()
        }
    }

    /**
     * A manifest's sealed values (M4-8 A6): the graph has one seal authority, on its one window, whose lock drops every
     * seal, with its watchers on the app's scope.
     */
    @Test
    fun `the graph has one seal authority, on its window and the app's scope`() {
        val seals = graph.manifestSeals
        assertSame(seals, graph.manifestSeals, "one seal authority")
        assertTrue(seals.checksWindow(graph.writeWindow), "its seals are dropped at the graph's lock")
        assertTrue(seals.watchesOn(graph.appScope), "the watchers that drop seals run on the app's scope")
        assertFalse(seals.checksWindow(TestWriteAuthority().window))
    }

    /**
     * The reveal of a Secret's values (M4-12): the graph has one reveal authority, on its one window, and the gateway's
     * sessions read values only on its grants. A grant of a second authority reads nothing on a session of the graph's
     * gateway; it is refused before any request, so nothing reaches a network.
     */
    @Test
    fun `the graph has one reveal authority, on its window, and the gateway reads values only on its grants`(): Unit = runBlocking {
        val reveals = graph.secretReveals
        assertSame(reveals, graph.secretReveals, "one reveal authority")
        assertTrue(reveals.checksWindow(graph.writeWindow), "it ends with the graph's lock epoch and redeems with its verifier")
        assertTrue(graph.kubeGateway.revealsOnlyGrantsOf(reveals))
        // Review of R1, L9: the two minutes count on the clock that counts deep sleep, and they are two minutes.
        assertTrue(reveals.countsOn(ElapsedRealtimeTimeSource), "elapsed realtime, not uptime")
        assertEquals(2.minutes, reveals.duration)
        // Review of R1, N3: the watcher that wipes values at the lock and the timeout runs on the app's scope, which lives as
        // long as the process; a cancelled or screen-bound scope would leave the wipe to the screens.
        assertTrue(reveals.watchesOn(graph.appScope), "the watchers run on the app's scope")
        assertSame(graph.appScope, graph.appScope)
        assertTrue(graph.appScope.isActive)
        assertFalse(reveals.watchesOn(CoroutineScope(Job())))
        val verifier = FakeReauthProofVerifier()
        val second = TestWriteAuthority(verifier = verifier, clusters = FakeClusterRepository(listOf(LAB)))
        assertFalse(graph.kubeGateway.revealsOnlyGrantsOf(second.secretReveals))
        val proof = verifier.issue(ReauthPurpose.RevealSecretValues(LAB.id, SECRET, "uid-db"))
        val grant = (second.openSecretReveal(LAB.id, SECRET, "uid-db", proof) as RevealOpening.Opened).grant
        val session = graph.kubeGateway.sessionFactory.create(LAB)
        try {
            val path = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("password")))
            assertEquals(SecretValueRead.Refused, session.secretValues.read(grant, path, second.reveals))
        } finally {
            session.close()
        }
        // The use cases the screens will take come from the graph.
        assertTrue(graph.openSecretReveal.toString().isNotEmpty() && graph.revealSecretValue.toString().isNotEmpty())
    }

    private companion object {
        val LAB = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
        val SECRET = ObjectRef(GroupKind.SECRET, "team-a", "db")
    }
}
