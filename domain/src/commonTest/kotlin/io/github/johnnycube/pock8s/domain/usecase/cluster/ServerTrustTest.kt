package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerCheck
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.TrustVerdict
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionProbe
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val first = CaFingerprint("aa".repeat(32))
private val other = CaFingerprint("bb".repeat(32))

class ProbeServerTest {
    private val clusters = FakeClusterRepository()
    private val probe = FakeConnectionProbe()
    private val localNetwork = FakeLocalNetworkAccess()
    private val check = ProbeServer(clusters, probe, CheckLocalNetwork(localNetwork))

    private suspend fun verdictFor(pin: CaFingerprint?, presented: Outcome<ProbeResult>): ServerCheck {
        val lab = Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.System, pin = pin)))
        clusters.save(lab)
        probe.default = presented
        return assertIs<Outcome.Success<ServerCheck>>(check(lab.id)).value
    }

    @Test
    fun anUnpinnedClusterIsFirstUseWithFingerprintAndVersion() = runTest {
        val result = verdictFor(null, Outcome.Success(ProbeResult(first, "v1.33.2+k3s1")))
        assertEquals(TrustVerdict.FIRST_USE, result.verdict)
        assertEquals(first, result.presented)
        assertEquals("v1.33.2+k3s1", result.serverVersion)
    }

    @Test
    fun theProbeIgnoresTheStoredPinSoItReportsWhatTheServerPresents() = runTest {
        verdictFor(first, Outcome.Success(ProbeResult(first)))
        assertNull(probe.probes.single().pin)
    }

    @Test
    fun theSamePinMatchesAndAnotherIsAChange() = runTest {
        assertEquals(TrustVerdict.MATCHES_PIN, verdictFor(first, Outcome.Success(ProbeResult(first))).verdict)
        val changed = verdictFor(first, Outcome.Success(ProbeResult(other)))
        assertEquals(TrustVerdict.CA_CHANGED, changed.verdict)
        assertEquals(first, changed.pinned)
        assertEquals(other, changed.presented)
    }

    @Test
    fun anAdapterThatReportsTheChangeAsAFailureIsAChangeAsWell() = runTest {
        assertEquals(TrustVerdict.CA_CHANGED, verdictFor(first, Outcome.Failure(KubeFailure.CaChanged(first, other))).verdict)
    }

    @Test
    fun theFirstProbeOfALanClusterAsksForLocalNetworkAccessInsteadOfTimingOut() = runTest {
        localNetwork.permission = LocalNetworkPermission.NOT_ASKED
        val lab = Fixtures.cluster(endpoint = Fixtures.endpoint("https://172.30.0.11:6443"))
        clusters.save(lab)
        assertEquals(KubeFailure.LocalNetworkDenied(lab.endpoint.origin, LocalNetworkPermission.NOT_ASKED), check(lab.id).failureOrNull())
        assertTrue(probe.probes.isEmpty())
        localNetwork.permission = LocalNetworkPermission.GRANTED
        probe.default = Outcome.Success(ProbeResult(first))
        assertEquals(TrustVerdict.FIRST_USE, assertIs<Outcome.Success<ServerCheck>>(check(lab.id)).value.verdict)
    }

    @Test
    fun anUntrustedChainIsAFailureAndNothingIsSaved() = runTest {
        val lab = Fixtures.cluster()
        clusters.save(lab)
        probe.default = Outcome.Failure(KubeFailure.TlsUntrusted(other))
        assertEquals(KubeFailure.TlsUntrusted(other), check(lab.id).failureOrNull())
        assertEquals(lab, clusters[lab.id])
    }

    @Test
    fun insecureClustersHaveNothingToPin() = runTest {
        val lab = Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(Instant.parse("2026-12-05T10:00:00Z"))))
        clusters.save(lab)
        probe.default = Outcome.Success(ProbeResult(null, "v1.32.0"))
        assertEquals(TrustVerdict.NOT_PINNABLE, assertIs<Outcome.Success<ServerCheck>>(check(lab.id)).value.verdict)
    }

    /** Neither a connection nor a look at the network: the demo has no server. */
    @Test
    fun theDemoIsNeverAsked() = runTest {
        val demo = Fixtures.cluster(id = ClusterId.DEMO.value)
        clusters.save(demo)
        assertIs<KubeFailure.Unexpected>(check(demo.id).failureOrNull())
        assertTrue(probe.probes.isEmpty())
        assertTrue(localNetwork.lookups.isEmpty())
    }
}

class PinServerCaTest {
    private val clusters = FakeClusterRepository()
    private val consent = FakeIdentityConsentStore()
    private val log = FakeSecurityLog()
    private val sessions = FakeClusterSessions()
    private val pinCa = PinServerCa(clusters, consent, TestTime(), log, sessions)

    @Test
    fun theFirstConfirmedFingerprintIsPinnedLoggedAndBoundToTheConsent() = runTest {
        val identity = IdentityId("i1")
        val lab = Fixtures.cluster(auth = AuthRef.Oidc(identity))
        clusters.save(lab)
        consent.allow(identity, ServerBinding(lab.endpoint.origin))

        assertEquals(Outcome.Success(Unit), pinCa(lab.id, first))

        assertEquals(first, clusters[lab.id]?.endpoint?.pin)
        assertEquals(setOf(ServerBinding(lab.endpoint.origin, first)), consent.allowed(identity))
        assertEquals(listOf(SecurityEventKind.CA_PINNED), log.events.map { it.kind })
        assertEquals(listOf(lab.id), sessions.renewed, "the cluster's screens connect with the new pin by themselves")
        assertEquals(1, sessions.revisions.value.resolutionsOf(lab.id), "a pin resolves")
    }

    /** Shared by another cluster, the consent is bound to its CA: the first pin here does not move it to another server. */
    @Test
    fun theFirstPinNeverMovesAConsentToAnotherCa() = runTest {
        val identity = IdentityId("i1")
        val lab = Fixtures.cluster(auth = AuthRef.Oidc(identity))
        clusters.save(lab)
        val bound = ServerBinding(lab.endpoint.origin, CaFingerprint("cc".repeat(32)))
        consent.allow(identity, bound)

        assertEquals(Outcome.Success(Unit), pinCa(lab.id, first))

        assertEquals(first, clusters[lab.id]?.endpoint?.pin, "the user pinned what they compared")
        assertEquals(setOf(bound), consent.allowed(identity), "the login asks for consent with this CA")
    }

    /** Back on the trust screen while the pin is written: the pin, its CA_PINNED line, the consent and the renewal all land. */
    @Test
    fun aCancelWhilePinningLeavesNoPinWithoutItsAuditOrConsent() = runTest {
        val identity = IdentityId("i1")
        val lab = Fixtures.cluster(auth = AuthRef.Oidc(identity))
        clusters.save(lab)
        consent.allow(identity, ServerBinding(lab.endpoint.origin))
        val writing = CompletableDeferred<Unit>()
        log.duringRecord = { writing.await() }

        val pinning = launch { pinCa(lab.id, first) }
        runCurrent()
        pinning.cancel()
        writing.complete(Unit)
        pinning.join()

        assertEquals(listOf(SecurityEventKind.CA_PINNED), log.events.map { it.kind })
        assertEquals(first, clusters[lab.id]?.endpoint?.pin)
        assertEquals(setOf(ServerBinding(lab.endpoint.origin, first)), consent.allowed(identity), "the consent moved with the pin")
        assertEquals(listOf(lab.id), sessions.renewed)
    }

    /**
     * The consent's write fails: the pin is not saved either, so the trust screen still offers Pin and no pin stands beside a
     * consent that covers any CA (another cluster of the origin that shares the login, with another CA, would be covered).
     */
    @Test
    fun aFailedConsentWriteLeavesTheClusterUnpinnedForTheNextTry() = runTest {
        val identity = IdentityId("i1")
        val lab = Fixtures.cluster(auth = AuthRef.Oidc(identity))
        clusters.save(lab)
        consent.allow(identity, ServerBinding(lab.endpoint.origin))
        var full = true
        val failing = object : IdentityConsentStore by consent {
            override suspend fun allow(identity: IdentityId, binding: ServerBinding) {
                if (full) throw IllegalStateException("SQLITE_FULL")
                consent.allow(identity, binding)
            }
        }
        val pin = PinServerCa(clusters, failing, TestTime(), log, sessions)
        assertEquals(KubeFailure.LocalData(saving = true), pin(lab.id, first).failureOrNull())
        assertNull(clusters[lab.id]?.endpoint?.pin, "no pin beside a consent that names no CA")
        assertTrue(sessions.renewed.isEmpty())

        full = false
        assertEquals(Outcome.Success(Unit), pin(lab.id, first))
        assertEquals(first, clusters[lab.id]?.endpoint?.pin)
        assertEquals(setOf(ServerBinding(lab.endpoint.origin, first)), consent.allowed(identity))
        assertEquals(listOf(lab.id), sessions.renewed)
    }

    /** The consent is bound, then the pin's write fails: the consent names the CA, so a server with another CA is not covered. */
    @Test
    fun aFailedPinWriteLeavesTheConsentBoundToTheConfirmedCa() = runTest {
        val identity = IdentityId("i1")
        val lab = Fixtures.cluster(auth = AuthRef.Oidc(identity))
        clusters.save(lab)
        consent.allow(identity, ServerBinding(lab.endpoint.origin))
        var full = true
        val failing = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) {
                if (full) throw IllegalStateException("SQLITE_FULL")
                clusters.save(config)
            }
        }
        val pin = PinServerCa(failing, consent, TestTime(), log, sessions)
        assertEquals(KubeFailure.LocalData(saving = true), pin(lab.id, first).failureOrNull())
        assertNull(clusters[lab.id]?.endpoint?.pin)
        assertEquals(setOf(ServerBinding(lab.endpoint.origin, first)), consent.allowed(identity))
        val sibling = lab.endpoint.withPin(other)
        assertTrue(consent.allowed(identity).none { it.covers(sibling) }, "another CA on the origin needs consent again")

        full = false
        assertEquals(Outcome.Success(Unit), pin(lab.id, first))
        assertEquals(first, clusters[lab.id]?.endpoint?.pin)
        assertEquals(setOf(ServerBinding(lab.endpoint.origin, first)), consent.allowed(identity))
        assertEquals(listOf(lab.id), sessions.renewed)
    }

    /** A pin saved beside a consent that names no CA, as an older version could leave it: the same fingerprint binds it. */
    @Test
    fun aPinnedClusterWithAnUnboundConsentIsBoundByTheSameFingerprint() = runTest {
        val identity = IdentityId("i1")
        val lab = Fixtures.cluster(auth = AuthRef.Oidc(identity)).let { it.copy(endpoint = it.endpoint.withPin(first)) }
        clusters.save(lab)
        consent.allow(identity, ServerBinding(lab.endpoint.origin))

        assertEquals(Outcome.Success(Unit), pinCa(lab.id, first))
        assertEquals(setOf(ServerBinding(lab.endpoint.origin, first)), consent.allowed(identity))
        assertEquals(listOf(lab.id), sessions.renewed)
        assertTrue(log.events.isEmpty(), "pinned already, nothing new to log")
    }

    @Test
    fun aPinThatCannotBeLoggedIsNotSet() = runTest {
        val lab = Fixtures.cluster()
        clusters.save(lab)
        log.failure = IllegalStateException("disk full")
        assertIs<KubeFailure.Unexpected>(pinCa(lab.id, first).failureOrNull())
        assertEquals(lab, clusters[lab.id])
    }

    @Test
    fun aDifferentPinIsNeverOverwrittenHere() = runTest {
        val lab = Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.System, pin = first)))
        clusters.save(lab)
        assertEquals(KubeFailure.CaChanged(first, other), pinCa(lab.id, other).failureOrNull())
        assertEquals(first, clusters[lab.id]?.endpoint?.pin)
        assertTrue(log.events.isEmpty())
        assertTrue(sessions.renewed.isEmpty())
    }

    @Test
    fun pinningTheSameFingerprintAgainChangesNothing() = runTest {
        val lab = Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.System, pin = first)))
        clusters.save(lab)
        assertEquals(Outcome.Success(Unit), pinCa(lab.id, first))
        assertTrue(log.events.isEmpty())
        assertTrue(sessions.renewed.isEmpty())
    }

    @Test
    fun insecureClustersCannotBePinned() = runTest {
        val lab = Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(Instant.parse("2026-12-05T10:00:00Z"))))
        clusters.save(lab)
        assertIs<KubeFailure.Unexpected>(pinCa(lab.id, first).failureOrNull())
    }

    @Test
    fun theDemoTakesNoPin() = runTest {
        val demo = Fixtures.cluster(id = ClusterId.DEMO.value)
        clusters.save(demo)
        assertIs<KubeFailure.Unexpected>(pinCa(demo.id, first).failureOrNull())
        assertEquals(demo, clusters[demo.id])
        assertTrue(log.events.isEmpty())
        assertTrue(sessions.renewed.isEmpty())
    }
}
