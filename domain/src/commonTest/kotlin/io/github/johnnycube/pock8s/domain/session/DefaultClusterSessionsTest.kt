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
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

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
}
