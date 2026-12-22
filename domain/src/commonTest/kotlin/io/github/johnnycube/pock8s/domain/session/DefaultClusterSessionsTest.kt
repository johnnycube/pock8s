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
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.SessionPolicy
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.port.LocalNetworkAccess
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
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
    private val probe = FakeConnectionProbe(Outcome.Success(ProbeResult(pin)))
    private val log = FakeSecurityLog()
    private val localNetwork = FakeLocalNetworkAccess()
    private val sessions = DefaultClusterSessions(
        factory, clusters, consent, vault, probe, log, time, time, CheckLocalNetwork(localNetwork), SessionPolicy(3, 5.minutes),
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

    @Test
    fun theFirstConnectionPinsTheCaBeforeAnyCredentialIsUsed() = runTest {
        val identity = IdentityId("i1")
        val config = add("a", Fixtures.endpoint(), AuthRef.Oidc(identity))
        consent.allow(identity, ServerBinding(config.endpoint.origin))

        assertIs<Outcome.Success<*>>(sessions.open(config.id))
        assertEquals(listOf(config.endpoint), probe.probes)
        assertEquals(pin, clusters[config.id]?.endpoint?.pin)
        assertEquals(pin, factory.configs.single().endpoint.pin)
        assertEquals(setOf(ServerBinding(config.endpoint.origin, pin)), consent.allowed(identity))
        assertEquals(listOf(SecurityEventKind.CA_PINNED), log.events.map { it.kind })
    }

    /** Shared by another cluster, the consent is bound to its CA: what the first probe finds here is another server. */
    @Test
    fun theFirstConnectionNeverMovesAConsentToAnotherCa() = runTest {
        val identity = IdentityId("i1")
        val config = add("lab", endpoint = Fixtures.endpoint(), auth = AuthRef.Oidc(identity))
        val bound = ServerBinding(config.endpoint.origin, CaFingerprint("cc".repeat(32)))
        consent.allow(identity, bound)
        repeat(2) { assertIs<KubeFailure.ConsentRequired>(assertIs<Outcome.Failure>(sessions.open(config.id)).failure) }
        assertEquals(setOf(bound), consent.allowed(identity))
        assertEquals(pin, clusters[config.id]?.endpoint?.pin, "the user allows the server with this CA")
    }

    /** A glance is a read the user did not start: unless its caller asks for it, it never meets a new server's CA. */
    @Test
    fun aGlancePinsNothingUnlessItsCallerAsksForIt() = runTest {
        val identity = IdentityId("i1")
        val config = add("a", Fixtures.endpoint(), AuthRef.Oidc(identity))
        consent.allow(identity, ServerBinding(config.endpoint.origin))
        val before = consent.allowed(identity)

        assertEquals(Outcome.Failure(KubeFailure.TlsUntrusted()), sessions.glance(config.id) { "read" })
        assertTrue(probe.probes.isEmpty(), "nothing connected")
        assertEquals(config, clusters[config.id], "no pin saved")
        assertTrue(log.events.isEmpty(), "no CA_PINNED")
        assertEquals(before, consent.allowed(identity), "the consent is as it was")
        assertTrue(factory.created.isEmpty())

        assertEquals(Outcome.Success("read"), sessions.glance(config.id, pinFirstContact = true) { "read" })
        assertEquals(pin, clusters[config.id]?.endpoint?.pin)
    }

    /** Pin, audit line and consent are one step: a cancel after the probe leaves all three or none. */
    @Test
    fun aCancelWhilePinningLeavesNoPinWithoutItsAuditOrConsent() = runTest {
        val identity = IdentityId("i1")
        val config = add("a", Fixtures.endpoint(), AuthRef.Oidc(identity))
        consent.allow(identity, ServerBinding(config.endpoint.origin))
        val writing = CompletableDeferred<Unit>()
        log.duringRecord = { writing.await() }

        val opening = launch { sessions.open(config.id) }
        runCurrent()
        assertEquals(pin, clusters[config.id]?.endpoint?.pin, "pinned, the audit line is being written")
        opening.cancel()
        writing.complete(Unit)
        opening.join()

        assertEquals(listOf(SecurityEventKind.CA_PINNED), log.events.map { it.kind })
        assertEquals(setOf(ServerBinding(config.endpoint.origin, pin)), consent.allowed(identity), "the consent moved with the pin")
    }

    @Test
    fun aFailingLogDoesNotKeepTheFirstConnectionFromOpening() = runTest {
        val config = add("lab", endpoint = Fixtures.endpoint())
        log.failure = IllegalStateException("disk full")
        assertIs<Outcome.Success<*>>(sessions.open(config.id))
    }

    @Test
    fun aFailedProbeOpensNothing() = runTest {
        val config = add("a", Fixtures.endpoint())
        probe.default = Outcome.Failure(KubeFailure.TlsUntrusted(null))
        assertEquals(Outcome.Failure(KubeFailure.TlsUntrusted(null)), sessions.open(config.id))
        assertTrue(factory.created.isEmpty())
        // Insecure modes have nothing to pin and skip the probe.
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
        assertTrue(probe.probes.isEmpty())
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

    @Test
    fun aTimedOutFirstProbeToALanNameIsReportedAsTheBlockedLocalNetwork() = runTest {
        // The name does not resolve during the check, then resolves to the LAN for the connection, which times out.
        val flaky = object : LocalNetworkAccess by FakeLocalNetworkAccess(LocalNetworkPermission.NOT_ASKED) {
            var lookups = 0

            override suspend fun isOnLocalNetwork(host: String): Boolean = lookups++ > 0
        }
        val gated = DefaultClusterSessions(factory, clusters, consent, vault, probe, log, time, time, CheckLocalNetwork(flaky))
        val config = add("a", Fixtures.endpoint("https://k3s.home.arpa:6443"))
        probe.default = Outcome.Failure(KubeFailure.Timeout)
        val denied = KubeFailure.LocalNetworkDenied(config.endpoint.origin, LocalNetworkPermission.NOT_ASKED)
        assertEquals(denied, gated.open(config.id).failureOrNull())
        assertEquals(1, probe.probes.size)
    }

    @Test
    fun aTimeoutOfAClusterOffTheLanStaysATimeout() = runTest {
        localNetwork.permission = LocalNetworkPermission.NOT_ASKED
        val config = add("a", Fixtures.endpoint("https://k3s.example.com:6443"))
        probe.default = Outcome.Failure(KubeFailure.Timeout)
        assertEquals(KubeFailure.Timeout, sessions.open(config.id).failureOrNull())
    }
}
