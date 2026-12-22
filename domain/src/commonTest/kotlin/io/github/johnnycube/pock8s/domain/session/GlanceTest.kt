package io.github.johnnycube.pock8s.domain.session

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.SessionPolicy
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionProbe
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A glance reads a cluster for Home (backlog M7-1). It passes the same gate as a session and never takes one of the
 * three session slots, so looking at ten clusters closes nothing the user works in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GlanceTest {
    private val pin = CaFingerprint("aa".repeat(32))
    private val time = TestTime()
    private val factory = FakeClusterSessionFactory()
    private val clusters = FakeClusterRepository()
    private val consent = FakeIdentityConsentStore()
    private val vault = FakeCredentialVault()
    private val probe = FakeConnectionProbe(Outcome.Success(ProbeResult(pin)))

    private fun sessions(probe: ConnectionProbe = this.probe) = DefaultClusterSessions(
        factory, clusters, consent, vault, probe, FakeSecurityLog(), time, time, CheckLocalNetwork(FakeLocalNetworkAccess()),
        SessionPolicy(3, 5.minutes),
    )

    private suspend fun add(id: String, endpoint: Endpoint = Fixtures.endpoint().withPin(pin), auth: AuthRef? = null): ClusterConfig {
        val base = Fixtures.cluster(id = id, name = id, endpoint = endpoint)
        return (if (auth == null) base else base.copy(auth = auth)).also { clusters.save(it) }
    }

    @Test
    fun aGlanceTakesNoSessionSlotAndClosesWhatItOpened() = runTest {
        val sessions = sessions()
        listOf("a", "b", "c", "d", "e").forEach { add(it) }
        listOf("a", "b", "c").forEach { sessions.open(ClusterId(it)) }

        val seen = listOf("d", "e").map { id -> sessions.glance(ClusterId(id)) { it.clusterId.value } }

        assertEquals(listOf<Outcome<String>>(Outcome.Success("d"), Outcome.Success("e")), seen)
        assertEquals(listOf("c", "b", "a"), sessions.live.value.map { it.clusterId.value }, "the three live sessions are untouched")
        assertTrue(factory.created.filter { it.clusterId.value in setOf("d", "e") }.all { it.closed }, "a glance closes its own session")
        assertFalse(factory.created.filter { it.clusterId.value in setOf("a", "b", "c") }.any { it.closed })
    }

    @Test
    fun aGlanceAtALiveClusterUsesItsSessionWithoutMakingItTheMostRecent() = runTest {
        val sessions = sessions()
        listOf("a", "b").forEach { add(it) }
        val a = (sessions.open(ClusterId("a")) as Outcome.Success).value
        sessions.open(ClusterId("b"))

        val used = (sessions.glance(ClusterId("a")) { it } as Outcome.Success).value

        assertSame(a, used)
        assertEquals(1, factory.created.count { it.clusterId == ClusterId("a") }, "no second connection to a live cluster")
        assertEquals(listOf("b", "a"), sessions.live.value.map { it.clusterId.value }, "Home does not reorder the sessions")
        assertFalse(factory.created.first { it.clusterId == ClusterId("a") }.closed)
    }

    @Test
    fun aGlanceDoesNotKeepAnIdleSessionAlive() = runTest {
        val sessions = sessions()
        listOf("a", "b", "c").forEach { add(it) }
        sessions.open(ClusterId("a"))
        sessions.open(ClusterId("b"))
        time.advanceBy(4.minutes)
        sessions.glance(ClusterId("a")) { }
        time.advanceBy(2.minutes)
        sessions.open(ClusterId("c"))
        assertEquals(listOf("c"), sessions.live.value.map { it.clusterId.value }, "a and b idled out; b was the most recent before c")
    }

    @Test
    fun aGlancePassesTheSameGateAsASession() = runTest {
        val sessions = sessions()
        val identity = IdentityId("i1")
        val oidc = add("oidc", auth = AuthRef.Oidc(identity))
        add("token")
        assertEquals(
            Outcome.Failure(KubeFailure.ConsentRequired(identity, oidc.endpoint.origin, 0)),
            sessions.glance(oidc.id) { "read" },
        )
        assertEquals(Outcome.Failure(KubeFailure.UnknownCluster(ClusterId("x"))), sessions.glance(ClusterId("x")) { "read" })
        vault.lock()
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), sessions.glance(ClusterId("token")) { "read" })
        assertTrue(factory.created.isEmpty(), "nothing was connected")
    }

    @Test
    fun nothingIsReadBetweenALockAndTheNextUnlock() = runTest {
        val sessions = sessions()
        add("anon", auth = AuthRef.Anonymous)
        sessions.disposeAll()
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), sessions.glance(ClusterId("anon")) { "read" })
        assertTrue(factory.created.isEmpty())
        sessions.resume()
        assertEquals(Outcome.Success("read"), sessions.glance(ClusterId("anon")) { "read" })
    }

    @Test
    fun theLockClosesAGlanceThatIsStillReading() = runTest {
        val sessions = sessions()
        add("a")
        val reading = launch { sessions.glance(ClusterId("a")) { awaitCancellation() } }
        runCurrent()
        val session = factory.created.single()
        assertFalse(session.closed)

        sessions.disposeAll()

        assertTrue(session.closed, "the credential of a glance goes with the lock, like every session's")
        reading.cancel()
    }

    /**
     * Whatever a block read after its session was closed under it is not an answer: its requests failed half way. A
     * lock says so as a lock, so Home shows nothing new and asks again after the unlock; anything else as a closed
     * session. Both on a session of the glance's own and on a live one it borrowed.
     */
    @Test
    fun aReadThatALockCutShortIsALockedAnswerNotAResult() = runTest {
        val sessions = sessions()
        listOf("own", "live").forEach { add(it) }
        sessions.open(ClusterId("live"))
        val release = CompletableDeferred<Unit>()
        val reads = listOf("own", "live").map { id ->
            async {
                sessions.glance(ClusterId(id)) {
                    release.await()
                    "half a summary"
                }
            }
        }
        runCurrent()

        sessions.disposeAll()
        release.complete(Unit)

        assertEquals(List(2) { Outcome.Failure(KubeFailure.VaultLocked) }, reads.map { it.await() })
    }

    @Test
    fun aReadWhoseSessionWasRenewedOrEvictedIsAClosedSessionAndOthersReadOn() = runTest {
        val sessions = sessions()
        listOf("renewed", "evicted", "other").forEach { add(it) }
        sessions.open(ClusterId("evicted"))
        val release = CompletableDeferred<Unit>()
        val reads = listOf("renewed", "evicted", "other").map { id ->
            async {
                sessions.glance(ClusterId(id)) {
                    release.await()
                    id
                }
            }
        }
        runCurrent()

        sessions.renew(listOf(ClusterId("renewed")))
        sessions.dispose(ClusterId("evicted"))
        release.complete(Unit)

        assertEquals(
            listOf(Outcome.Failure(KubeFailure.SessionClosed), Outcome.Failure(KubeFailure.SessionClosed), Outcome.Success("other")),
            reads.map { it.await() },
        )
    }

    @Test
    fun aRenewalAndARemovalCloseTheGlancesOfTheirCluster() = runTest {
        val sessions = sessions()
        listOf("a", "b", "c").forEach { add(it) }
        val jobs = listOf("a", "b", "c").map { id -> launch { sessions.glance(ClusterId(id)) { awaitCancellation() } } }
        runCurrent()
        fun closed(id: String) = factory.created.single { it.clusterId.value == id }.closed

        sessions.renew(listOf(ClusterId("a")))
        sessions.dispose(ClusterId("b"))

        assertEquals(listOf(true, true, false), listOf("a", "b", "c").map(::closed))
        jobs.forEach { it.cancel() }
    }

    @Test
    fun aClusterThatDoesNotAnswerTheFirstProbeHoldsUpNoOtherCluster() = runTest {
        val unpinned = Fixtures.endpoint("https://silent.example.com:6443")
        val answer = CompletableDeferred<Outcome<ProbeResult>>()
        val sessions = sessions(
            probe = object : ConnectionProbe {
                override suspend fun probe(endpoint: Endpoint): Outcome<ProbeResult> =
                    if (endpoint.origin == unpinned.origin) answer.await() else Outcome.Success(ProbeResult(pin))
            },
        )
        add("silent", unpinned)
        add("b")
        val silent = async { sessions.glance(ClusterId("silent"), pinFirstContact = true) { "read" } }
        runCurrent()

        assertEquals(Outcome.Success("read"), sessions.glance(ClusterId("b")) { "read" }, "b is read while silent still waits")

        answer.complete(Outcome.Failure(KubeFailure.Timeout))
        assertEquals(Outcome.Failure(KubeFailure.Timeout), silent.await())
    }
}
