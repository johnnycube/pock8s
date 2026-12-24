package io.github.johnnycube.pock8s.domain.session

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.SessionPolicy
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.port.LocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultClusterSessionsTest {
    private val pin = CaFingerprint("aa".repeat(32))
    private val time = TestTime()
    private val factory = FakeClusterSessionFactory()
    private val clusters = FakeClusterRepository()
    private val consent = FakeIdentityConsentStore()
    private val vault = FakeCredentialVault()
    private val localNetwork = FakeLocalNetworkAccess()
    private val sessions = DefaultClusterSessions(
        factory,
        clusters,
        consent,
        vault,
        time,
        CheckLocalNetwork(localNetwork),
        SessionPolicy(3, 5.minutes),
    )

    private suspend fun add(id: String, endpoint: Endpoint = Fixtures.endpoint().withPin(pin), auth: AuthRef? = null): ClusterConfig {
        val base = Fixtures.cluster(id = id, name = id, endpoint = endpoint)
        return (if (auth == null) base else base.copy(auth = auth)).also { clusters.save(it) }
    }

    @Test
    fun reusesALiveSessionAndKeepsAtMostThree() = runTest {
        listOf("a", "b", "c", "d").forEach { add(it) }
        val first = (sessions.open(ClusterId("a")) as Outcome.Success).value
        assertSame(first, (sessions.open(ClusterId("a")) as Outcome.Success).value)
        listOf("b", "c", "d").forEach { sessions.open(ClusterId(it)) }
        assertEquals(listOf("d", "c", "b"), sessions.live.value.map { it.clusterId.value })
        assertTrue(factory.created.first { it.clusterId == ClusterId("a") }.closed)
        assertEquals(ClusterId("d"), sessions.current.value?.clusterId)
    }

    @Test
    fun idleSessionsCloseOnTheNextOpen() = runTest {
        add("a")
        add("b")
        sessions.open(ClusterId("a"))
        time.advanceBy(6.minutes)
        sessions.open(ClusterId("b"))
        assertEquals(listOf(ClusterId("b")), sessions.live.value.map { it.clusterId })
    }

    @Test
    fun noCredentialLeavesTheVaultWhileItIsLocked() = runTest {
        add("a")
        vault.lock()
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), sessions.open(ClusterId("a")))
        assertTrue(factory.created.isEmpty())
        add("anon", auth = AuthRef.Anonymous)
        assertIs<Outcome.Success<*>>(sessions.open(ClusterId("anon")))
    }

    @Test
    fun unsupportedCredentialsAndUnknownClustersFailFirst() = runTest {
        add("eks", auth = AuthRef.Unsupported(UnsupportedAuth.ExecPlugin("aws")))
        assertEquals(Outcome.Failure(KubeFailure.CredentialUnsupported(UnsupportedAuth.ExecPlugin("aws"))), sessions.open(ClusterId("eks")))
        assertEquals(Outcome.Failure(KubeFailure.UnknownCluster(ClusterId("x"))), sessions.open(ClusterId("x")))
    }

    @Test
    fun anOidcIdentityNeedsConsentForEveryServer() = runTest {
        val identity = IdentityId("i1")
        val a = add("a", Fixtures.endpoint("https://a.example").withPin(pin), AuthRef.Oidc(identity))
        add("b", Fixtures.endpoint("https://b.example").withPin(pin), AuthRef.Oidc(identity))
        consent.allow(identity, ServerBinding(Fixtures.endpoint("https://b.example").origin, pin))

        assertEquals(Outcome.Failure(KubeFailure.ConsentRequired(identity, a.endpoint.origin, 1)), sessions.open(a.id))
        consent.allow(identity, ServerBinding(a.endpoint.origin, CaFingerprint("cc".repeat(32))))
        assertIs<Outcome.Failure>(sessions.open(a.id), "consent for another CA does not count")
        consent.allow(identity, ServerBinding(a.endpoint.origin, pin))
        assertIs<Outcome.Success<*>>(sessions.open(a.id))
    }

    /**
     * Owner decision of 22 December 2026: a server is trusted only on the trust screen. An open of a cluster with verified
     * TLS and no pin fails before anything connects: no pin saved, no consent moved, no session built. Nothing in the gate
     * can pin: it has no probe and no security log.
     */
    @Test
    fun anOpenNeverPinsAFirstCa() = runTest {
        val identity = IdentityId("i1")
        val config = add("a", Fixtures.endpoint(), AuthRef.Oidc(identity))
        consent.allow(identity, ServerBinding(config.endpoint.origin))
        val before = consent.allowed(identity)

        repeat(2) { assertEquals(Outcome.Failure(KubeFailure.TlsUntrusted(notPinnedYet = true)), sessions.open(config.id)) }
        assertEquals(config, clusters[config.id], "no pin saved")
        assertEquals(before, consent.allowed(identity), "the consent is as it was")
        assertTrue(factory.created.isEmpty(), "no session, so no credential was used")
        assertTrue(sessions.live.value.isEmpty())
    }

    /** A glance is a read the user did not start: it never meets a new server's CA either. */
    @Test
    fun aGlanceNeverPinsAFirstCa() = runTest {
        val identity = IdentityId("i1")
        val config = add("a", Fixtures.endpoint(), AuthRef.Oidc(identity))
        consent.allow(identity, ServerBinding(config.endpoint.origin))
        val before = consent.allowed(identity)

        assertEquals(Outcome.Failure(KubeFailure.TlsUntrusted(notPinnedYet = true)), sessions.glance(config.id) { "read" })
        assertEquals(config, clusters[config.id], "no pin saved")
        assertEquals(before, consent.allowed(identity), "the consent is as it was")
        assertTrue(factory.created.isEmpty())
    }

    /** Once pinned on the trust screen, the cluster opens with its pin; insecure modes have nothing to pin. */
    @Test
    fun aPinnedClusterAndTheInsecureModesOpen() = runTest {
        val config = add("a", Fixtures.endpoint())
        assertIs<Outcome.Failure>(sessions.open(config.id))
        clusters.save(config.copy(endpoint = config.endpoint.withPin(pin)))
        assertIs<Outcome.Success<*>>(sessions.open(config.id))
        assertEquals(pin, factory.configs.single().endpoint.pin)
        val insecure = add("b", Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(Fixtures.Now)))
        assertIs<Outcome.Success<*>>(sessions.open(insecure.id))
    }

    @Test
    fun nothingOpensBetweenALockAndTheNextUnlock() = runTest {
        add("a")
        add("anon", auth = AuthRef.Anonymous)
        sessions.open(ClusterId("a"))
        val before = sessions.revisions.value

        sessions.disposeAll()
        assertTrue(sessions.live.value.isEmpty())
        assertTrue(sessions.revisions.value.of(ClusterId("a")) != before.of(ClusterId("a")), "observers learn to open again")
        // The vault is still unlocked here, as it is inside LockApp between closing the sessions and locking the vault.
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), sessions.open(ClusterId("a")))
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), sessions.open(ClusterId("anon")))
        assertEquals(1, factory.created.size)

        val locked = sessions.revisions.value
        sessions.resume()
        assertTrue(sessions.revisions.value.of(ClusterId("a")) != locked.of(ClusterId("a")))
        assertIs<Outcome.Success<*>>(sessions.open(ClusterId("a")))
        assertEquals(2, factory.created.size)
    }

    @Test
    fun aRenewalClosesOnlyItsClustersAndMovesOnlyTheirRevisions() = runTest {
        add("a")
        add("b")
        val a = (sessions.open(ClusterId("a")) as Outcome.Success).value
        sessions.open(ClusterId("b"))
        val before = sessions.revisions.value

        sessions.renew(listOf(ClusterId("a")))

        assertEquals(listOf(ClusterId("b")), sessions.live.value.map { it.clusterId })
        assertTrue(factory.created.first { it === a }.closed)
        assertTrue(sessions.revisions.value.of(ClusterId("a")) != before.of(ClusterId("a")))
        assertEquals(before.of(ClusterId("b")), sessions.revisions.value.of(ClusterId("b")))
        val reopened = (sessions.open(ClusterId("a")) as Outcome.Success).value
        assertTrue(reopened !== a, "the gate runs again and the new session holds the new credentials")
    }

    @Test
    fun disposeAndDisposeAllCloseSessions() = runTest {
        add("a")
        add("b")
        sessions.open(ClusterId("a"))
        sessions.open(ClusterId("b"))
        sessions.dispose(ClusterId("b"))
        assertEquals(ClusterId("a"), sessions.current.value?.clusterId)
        sessions.disposeAll()
        assertTrue(sessions.live.value.isEmpty())
        assertTrue(factory.created.all { it.closed })
    }

    @Test
    fun aClusterOnTheBlockedLocalNetworkFailsBeforeAnythingConnects() = runTest {
        localNetwork.permission = LocalNetworkPermission.NOT_ASKED
        val lab = add("lab", Fixtures.endpoint("https://192.168.10.100:6443"))
        val failure = sessions.open(lab.id).failureOrNull()
        assertEquals(KubeFailure.LocalNetworkDenied(lab.endpoint.origin, LocalNetworkPermission.NOT_ASKED), failure)
        assertTrue(factory.created.isEmpty())
    }

    @Test
    fun aPinnedClusterBehindANameOnTheLanIsBlockedAsWell() = runTest {
        localNetwork.permission = LocalNetworkPermission.DENIED
        localNetwork.localNames += "k3s.home.arpa"
        val lab = add("lab", Fixtures.endpoint("https://k3s.home.arpa:6443").withPin(pin))
        assertIs<KubeFailure.LocalNetworkDenied>(sessions.open(lab.id).failureOrNull())
        assertTrue(factory.created.isEmpty())
    }

    @Test
    fun withoutTheGateOrWithAccessGrantedLanClustersOpenWithoutAsking() = runTest {
        val lab = add("lab", Fixtures.endpoint("https://192.168.10.100:6443").withPin(pin))
        assertIs<Outcome.Success<*>>(sessions.open(lab.id), "below Android 17")
        sessions.dispose(lab.id)
        localNetwork.permission = LocalNetworkPermission.GRANTED
        assertIs<Outcome.Success<*>>(sessions.open(lab.id))
        assertEquals(0, localNetwork.requests)
        assertTrue(localNetwork.lookups.isEmpty())
    }

    /** A name lookup that answers when the test says so. */
    private class HangingLookup : LocalNetworkAccess by LocalNetworkAccess.NotRequired {
        val hanging = mutableListOf<CompletableDeferred<Boolean>>()

        override fun permission(): LocalNetworkPermission = LocalNetworkPermission.NOT_ASKED

        override suspend fun isOnLocalNetwork(host: String): Boolean =
            if (host == "fast.example") false else CompletableDeferred<Boolean>().also { hanging += it }.await()
    }

    private fun sessionsWith(access: LocalNetworkAccess) =
        DefaultClusterSessions(factory, clusters, consent, vault, time, CheckLocalNetwork(access), SessionPolicy(3, 5.minutes))

    /** Review finding M14: the lock closes the sessions and locks the vault whatever a resolver does. */
    @Test
    fun aLockDoesNotWaitForANameLookupAndTheOpenBehindItGetsNothing() = runTest {
        val lookup = HangingLookup()
        val sessions = sessionsWith(lookup)
        val slow = add("slow", Fixtures.endpoint("https://slow.example").withPin(pin))
        val fast = add("fast", Fixtures.endpoint("https://fast.example").withPin(pin))
        val opening = async { sessions.open(slow.id) }
        runCurrent()
        assertEquals(1, lookup.hanging.size)

        val other = async { sessions.open(fast.id) }
        runCurrent()
        assertTrue(other.isCompleted, "another cluster opens meanwhile")
        val locking = launch { sessions.disposeAll() }
        runCurrent()
        assertTrue(locking.isCompleted, "the lock does not wait for the lookup")
        assertTrue(factory.created.single().closed)

        lookup.hanging.single().complete(false)
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), opening.await())
        assertEquals(1, factory.created.size, "no session after the lock")
    }

    /** What changed while the name was looked up counts: the cluster and the consent as they are now decide. */
    @Test
    fun aClusterChangedDuringTheLookupIsJudgedAnew() = runTest {
        val lookup = HangingLookup()
        val sessions = sessionsWith(lookup)
        val identity = IdentityId("i1")
        val old = add("a", Fixtures.endpoint("https://old.example").withPin(pin), AuthRef.Oidc(identity))
        consent.allow(identity, ServerBinding(old.endpoint.origin, pin))

        val moved = async { sessions.open(old.id) }
        runCurrent()
        val new = old.copy(endpoint = Fixtures.endpoint("https://new.example").withPin(pin))
        clusters.save(new)
        consent.allow(identity, ServerBinding(new.endpoint.origin, pin))
        lookup.hanging[0].complete(false)
        runCurrent()
        assertEquals(2, lookup.hanging.size, "the new server's name is looked up")
        // The consent is withdrawn during the second lookup.
        consent.revoke(identity, new.endpoint.origin)
        lookup.hanging[1].complete(false)
        assertIs<KubeFailure.ConsentRequired>(moved.await().failureOrNull())
        assertTrue(factory.created.isEmpty())

        consent.allow(identity, ServerBinding(new.endpoint.origin, pin))
        val removed = async { sessions.open(new.id) }
        runCurrent()
        clusters.remove(new.id)
        lookup.hanging[2].complete(false)
        assertEquals(Outcome.Failure(KubeFailure.UnknownCluster(new.id)), removed.await())
    }

    @Test
    fun twoOpensOfOneClusterShareASession() = runTest {
        val lookup = HangingLookup()
        val sessions = sessionsWith(lookup)
        val config = add("a", Fixtures.endpoint("https://slow.example").withPin(pin))
        val opens = List(2) { async { sessions.open(config.id) } }
        runCurrent()
        assertEquals(2, lookup.hanging.size)
        lookup.hanging.forEach { it.complete(false) }
        val opened = opens.awaitAll().map { (it as Outcome.Success).value }
        assertSame(opened[0], opened[1])
        assertEquals(1, factory.created.size)
    }

    /** An idle session is closed before the gate runs; a gate that says no must not leave it on the list of live ones. */
    @Test
    fun aSessionClosedByAnOpenThatFailsIsNotLive() = runTest {
        listOf("a", "b").forEach { add(it) }
        sessions.open(ClusterId("a"))
        sessions.open(ClusterId("b"))
        time.advanceBy(6.minutes)
        assertIs<Outcome.Failure>(sessions.open(ClusterId("gone")))
        assertEquals(listOf(ClusterId("b")), sessions.live.value.map { it.clusterId })
    }
}
