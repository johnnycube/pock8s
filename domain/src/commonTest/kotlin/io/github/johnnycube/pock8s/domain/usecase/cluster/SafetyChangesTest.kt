package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.guard.AuthorizeSecuritySettings
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.SecuritySettingChange
import io.github.johnnycube.pock8s.domain.guard.SettingsDecision
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityAuditLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

private val pin = CaFingerprint("aa".repeat(32))
private val newPin = CaFingerprint("bb".repeat(32))

class ChangeClusterSafetyTest {
    private val clusters = FakeClusterRepository()
    private val verifier = FakeReauthProofVerifier()
    private val audit = FakeSecurityAuditLog()
    private val sessions = FakeClusterSessions()
    private val change = ChangeClusterSafety(clusters, AuthorizeSecuritySettings(verifier, audit), FakeSha256, sessions)
    private val prod = Fixtures.cluster(id = "prod", name = "prod-eu", code = "PRD", environment = Environment.PRODUCTION)

    @Test
    fun raisingProtectionNeedsNoProof() = runTest {
        val lab = Fixtures.cluster(writePolicy = WritePolicy.OPEN)
        clusters.save(lab)
        val decision = change(lab.id, SafetyChange(environment = Environment.STAGING, writePolicy = WritePolicy.WRITE_WINDOW))
        assertIs<SettingsDecision.Allowed>((decision as Outcome.Success).value)
        assertEquals(Environment.STAGING, clusters[lab.id]?.profile?.environment)
        assertTrue(audit.entries.isEmpty())
    }

    @Test
    fun loweringAsksForAProofForExactlyTheseChangesThenSavesAndAudits() = runTest {
        clusters.save(prod)
        val lower = SafetyChange(environment = Environment.STAGING, writePolicy = WritePolicy.OPEN)
        val first = assertIs<SettingsDecision.RequiresReauth>((change(prod.id, lower) as Outcome.Success).value)
        assertEquals(Environment.PRODUCTION, clusters[prod.id]?.profile?.environment)
        assertEquals(
            listOf(
                SecuritySettingChange.EnvironmentChange(Environment.PRODUCTION, Environment.STAGING),
                SecuritySettingChange.WritePolicyChange(WritePolicy.WRITE_WINDOW, WritePolicy.OPEN),
            ),
            first.purpose.changes,
        )

        val proof = verifier.issue(first.purpose)
        assertIs<SettingsDecision.Allowed>((change(prod.id, lower, proof) as Outcome.Success).value)
        assertEquals(WritePolicy.OPEN, clusters[prod.id]?.profile?.writePolicy)
        assertEquals(2, audit.entries.size)
        // A proof is good once.
        assertEquals(
            SettingsDecision.ProofRejected,
            (change(prod.id, SafetyChange(environment = Environment.LAB), proof) as Outcome.Success).value,
        )
    }

    @Test
    fun productionNeverGetsInsecureTlsNorCredentialsOverHttp() = runTest {
        clusters.save(prod)
        val insecure = change(prod.id, SafetyChange(tls = TlsMode.InsecureSkipVerify(Instant.parse("2026-12-05T00:00:00Z"))))
        assertEquals(Outcome.Failure(KubeFailure.PolicyViolation(listOf(ClusterViolation.PRODUCTION_INSECURE_TLS))), insecure)
        val http = (ServerAddress.parse("http://pi.local") as ServerAddress.Parsed.Valid).address
        val plain = change(
            prod.id,
            SafetyChange(environment = Environment.LAB, server = http, tls = TlsMode.PlainHttp(Instant.parse("2026-12-05T00:00:00Z"))),
        )
        assertEquals(Outcome.Failure(KubeFailure.PolicyViolation(listOf(ClusterViolation.CREDENTIALS_OVER_PLAIN_HTTP))), plain)
    }

    @Test
    fun execStopsCountingAsAWriteOnlyWithAProofAndIsAudited() = runTest {
        clusters.save(prod)
        val relax = SafetyChange(execCountsAsWrite = false)
        val required = assertIs<SettingsDecision.RequiresReauth>((change(prod.id, relax) as Outcome.Success).value)
        assertEquals(listOf<SecuritySettingChange>(SecuritySettingChange.ExecPolicyChange(countsAsWrite = false)), required.purpose.changes)
        assertEquals(true, clusters[prod.id]?.profile?.execCountsAsWrite)

        assertIs<SettingsDecision.Allowed>((change(prod.id, relax, verifier.issue(required.purpose)) as Outcome.Success).value)
        assertEquals(false, clusters[prod.id]?.profile?.execCountsAsWrite)
        assertEquals(
            listOf<Pair<ClusterId, SecuritySettingChange>>(prod.id to SecuritySettingChange.ExecPolicyChange(countsAsWrite = false)),
            audit.entries,
        )

        // Back to the safe side needs nothing.
        assertIs<SettingsDecision.Allowed>((change(prod.id, SafetyChange(execCountsAsWrite = true)) as Outcome.Success).value)
        assertEquals(true, clusters[prod.id]?.profile?.execCountsAsWrite)
        assertEquals(1, audit.entries.size)
    }

    /** Its guard rails change like those of any cluster; a server or a trust is refused before anybody is asked to authenticate. */
    @Test
    fun theDemoHasNoServerToChange() = runTest {
        val demo = prod.copy(profile = prod.profile.copy(id = ClusterId.DEMO))
        clusters.save(demo)
        val server = (ServerAddress.parse("https://k8s.example.com") as ServerAddress.Parsed.Valid).address
        val refused = Outcome.Failure(KubeFailure.Unexpected("The demo cluster has no server to change"))
        for (asked in listOf(
            SafetyChange(server = server),
            SafetyChange(tls = TlsMode.Verified(TrustRoots.System, pin = newPin)),
            SafetyChange(environment = Environment.LAB, server = server),
            SafetyChange(server = demo.endpoint.server),
        )) {
            assertEquals(refused, change(demo.id, asked))
        }
        assertEquals(demo, clusters[demo.id])
        assertTrue(audit.entries.isEmpty() && sessions.renewed.isEmpty())
        assertIs<SettingsDecision.RequiresReauth>((change(demo.id, SafetyChange(environment = Environment.LAB)) as Outcome.Success).value)
    }

    @Test
    fun aTrustChangeClosesTheLiveSession() = runTest {
        val lab = Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.System, pin = pin)))
        clusters.save(lab)
        val custom = SafetyChange(tls = TlsMode.Verified(TrustRoots.CustomCa("-----BEGIN CERTIFICATE-----"), serverName = "kube.internal"))
        val required = assertIs<SettingsDecision.RequiresReauth>((change(lab.id, custom) as Outcome.Success).value)
        assertEquals(
            setOf(
                SecuritySettingChange.CaChange::class,
                SecuritySettingChange.PinChange::class,
                SecuritySettingChange.ServerNameChange::class,
            ),
            required.purpose.changes.map { it::class }.toSet(),
        )
        change(lab.id, custom, verifier.issue(required.purpose))
        assertEquals(listOf(lab.id), sessions.renewed)
        assertEquals(0, sessions.revisions.value.resolutionsOf(lab.id), "changed connection settings resolve nothing")
    }

    @Test
    fun anExistingViolationDoesNotBlockMakingTheClusterSafer() = runTest {
        val broken = Fixtures.cluster(code = "TOOLONG", writePolicy = WritePolicy.OPEN)
        clusters.save(broken)
        assertIs<Outcome.Success<SettingsDecision>>(change(broken.id, SafetyChange(writePolicy = WritePolicy.WRITE_WINDOW)))
        assertEquals(Outcome.Failure(KubeFailure.UnknownCluster(ClusterId("x"))), change(ClusterId("x"), SafetyChange()))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AcceptCaChangeTest {
    private val clusters = FakeClusterRepository()
    private val verifier = FakeReauthProofVerifier()
    private val audit = FakeSecurityAuditLog()
    private val consent = FakeIdentityConsentStore()
    private val sessions = FakeClusterSessions()
    private val accept = AcceptCaChange(clusters, AuthorizeSecuritySettings(verifier, audit), FakeSha256, consent, sessions)
    private val identity = IdentityId("i1")
    private val cluster = Fixtures.cluster(endpoint = Fixtures.endpoint().withPin(pin), auth = AuthRef.Oidc(identity))

    /** Refused before a proof is asked for, so there is no prompt and no line in a log. */
    @Test
    fun theDemoHasNoCaToAccept() = runTest {
        val demo = cluster.copy(profile = cluster.profile.copy(id = ClusterId.DEMO))
        clusters.save(demo)
        assertEquals(Outcome.Failure(KubeFailure.Unexpected("The demo cluster has no server to trust")), accept(demo.id, newPin))
        assertEquals(demo, clusters[demo.id])
        assertTrue(audit.entries.isEmpty() && sessions.renewed.isEmpty())
    }

    @Test
    fun rePinsAfterReauthenticationAndKeepsTheConsent() = runTest {
        clusters.save(cluster)
        consent.allow(identity, ServerBinding(cluster.endpoint.origin, pin))

        val required = assertIs<SettingsDecision.RequiresReauth>((accept(cluster.id, newPin) as Outcome.Success).value)
        assertEquals(listOf(SecuritySettingChange.PinChange(pin.sha256Hex, newPin.sha256Hex)), required.purpose.changes)
        assertEquals(pin, clusters[cluster.id]?.endpoint?.pin)

        assertIs<SettingsDecision.Allowed>((accept(cluster.id, newPin, verifier.issue(required.purpose)) as Outcome.Success).value)
        assertEquals(newPin, clusters[cluster.id]?.endpoint?.pin)
        assertEquals(setOf(ServerBinding(cluster.endpoint.origin, newPin)), consent.allowed(identity))
        assertEquals(listOf(cluster.id), sessions.renewed)
        assertEquals(1, sessions.revisions.value.resolutionsOf(cluster.id), "an accepted CA resolves")
        assertEquals<List<Pair<ClusterId, SecuritySettingChange>>>(
            listOf(cluster.id to SecuritySettingChange.PinChange(pin.sha256Hex, newPin.sha256Hex)),
            audit.entries,
        )
    }

    /** Two clusters at one address with different CAs share a login: what was allowed for the other's CA is not this one's. */
    @Test
    fun aConsentForAnotherCaStaysWithIt() = runTest {
        clusters.save(cluster)
        val others = ServerBinding(cluster.endpoint.origin, CaFingerprint("cc".repeat(32)))
        consent.allow(identity, others)
        val required = assertIs<SettingsDecision.RequiresReauth>((accept(cluster.id, newPin) as Outcome.Success).value)
        assertIs<SettingsDecision.Allowed>((accept(cluster.id, newPin, verifier.issue(required.purpose)) as Outcome.Success).value)
        assertEquals(newPin, clusters[cluster.id]?.endpoint?.pin)
        assertEquals(setOf(others), consent.allowed(identity))
    }

    @Test
    fun aConsentWithoutACaIsBoundToTheAcceptedOne() = runTest {
        clusters.save(cluster)
        consent.allow(identity, ServerBinding(cluster.endpoint.origin))
        val required = assertIs<SettingsDecision.RequiresReauth>((accept(cluster.id, newPin) as Outcome.Success).value)
        accept(cluster.id, newPin, verifier.issue(required.purpose))
        assertEquals(setOf(ServerBinding(cluster.endpoint.origin, newPin)), consent.allowed(identity))
    }

    /**
     * The database fails while a changed CA is accepted. Either half leaves the trust screen its step: a consent that was
     * not written leaves the old pin, so "could not save" is true and the next try finishes both.
     */
    @Test
    fun aFailedConsentWriteLeavesTheOldPinForTheNextTry() = runTest {
        clusters.save(cluster)
        consent.allow(identity, ServerBinding(cluster.endpoint.origin, pin))
        var full = true
        val failing = object : IdentityConsentStore by consent {
            override suspend fun allow(identity: IdentityId, binding: ServerBinding) {
                if (full) throw IllegalStateException("SQLITE_FULL")
                consent.allow(identity, binding)
            }
        }
        val accept = AcceptCaChange(clusters, AuthorizeSecuritySettings(verifier, audit), FakeSha256, failing, sessions)

        assertEquals(Outcome.Failure(KubeFailure.LocalData(saving = true)), accept.confirmed())
        assertEquals(pin, clusters[cluster.id]?.endpoint?.pin, "not saved, as the screen says")
        assertEquals(setOf(ServerBinding(cluster.endpoint.origin, pin)), consent.allowed(identity))
        assertTrue(sessions.renewed.isEmpty())

        full = false
        assertIs<SettingsDecision.Allowed>((accept.confirmed() as Outcome.Success).value)
        assertEquals(newPin, clusters[cluster.id]?.endpoint?.pin)
        assertEquals(setOf(ServerBinding(cluster.endpoint.origin, newPin)), consent.allowed(identity))
        assertEquals(listOf(cluster.id), sessions.renewed)
    }

    /**
     * The pin's write fails after the consent moved: the consent names the CA the user just accepted and covers no other, so
     * neither this cluster with its old pin nor another cluster of the address with a third CA gets the login by it.
     */
    @Test
    fun aFailedPinWriteLeavesTheConsentWithTheAcceptedCaOnly() = runTest {
        clusters.save(cluster)
        consent.allow(identity, ServerBinding(cluster.endpoint.origin, pin))
        var full = true
        val failing = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) {
                if (full) throw IllegalStateException("SQLITE_FULL")
                clusters.save(config)
            }
        }
        val accept = AcceptCaChange(failing, AuthorizeSecuritySettings(verifier, audit), FakeSha256, consent, sessions)

        assertEquals(Outcome.Failure(KubeFailure.LocalData(saving = true)), accept.confirmed())
        assertEquals(pin, clusters[cluster.id]?.endpoint?.pin)
        val third = cluster.endpoint.withPin(CaFingerprint("cc".repeat(32)))
        assertTrue(consent.allowed(identity).none { it.covers(third) || it.covers(cluster.endpoint) }, "no other CA is covered")

        full = false
        assertIs<SettingsDecision.Allowed>((accept.confirmed() as Outcome.Success).value)
        assertEquals(newPin, clusters[cluster.id]?.endpoint?.pin)
        assertEquals(setOf(ServerBinding(cluster.endpoint.origin, newPin)), consent.allowed(identity))
        assertEquals(listOf(cluster.id), sessions.renewed)
    }

    /** Back while the accepted CA is written: the consent, the pin and the renewal all land, as with a first pin. */
    @Test
    fun aCancelWhileAcceptingLeavesNoHalfStep() = runTest {
        clusters.save(cluster)
        consent.allow(identity, ServerBinding(cluster.endpoint.origin, pin))
        val writing = CompletableDeferred<Unit>()
        val slow = object : ClusterRepository by clusters {
            override suspend fun save(config: ClusterConfig) {
                writing.await()
                clusters.save(config)
            }
        }
        val accept = AcceptCaChange(slow, AuthorizeSecuritySettings(verifier, audit), FakeSha256, consent, sessions)

        val accepting = launch { accept.confirmed() }
        runCurrent()
        accepting.cancel()
        writing.complete(Unit)
        accepting.join()

        assertEquals(newPin, clusters[cluster.id]?.endpoint?.pin)
        assertEquals(setOf(ServerBinding(cluster.endpoint.origin, newPin)), consent.allowed(identity))
        assertEquals(listOf(cluster.id), sessions.renewed)
    }

    /** Both steps of the protocol: asks which proof is needed, then calls again with it. */
    private suspend fun AcceptCaChange.confirmed(): Outcome<SettingsDecision> {
        val required = assertIs<SettingsDecision.RequiresReauth>((this(cluster.id, newPin) as Outcome.Success).value)
        return this(cluster.id, newPin, verifier.issue(required.purpose))
    }

    @Test
    fun aProofForAnotherClusterDoesNotCount() = runTest {
        clusters.save(cluster)
        val foreign = verifier.issue(
            ReauthPurpose.ChangeSecuritySettings(
                ClusterId("other"),
                listOf(SecuritySettingChange.PinChange(pin.sha256Hex, newPin.sha256Hex)),
            ),
        )
        assertEquals(SettingsDecision.ProofRejected, (accept(cluster.id, newPin, foreign) as Outcome.Success).value)
        assertEquals(pin, clusters[cluster.id]?.endpoint?.pin)
    }

    @Test
    fun onlyVerifiedTlsHasAPin() = runTest {
        clusters.save(
            Fixtures.cluster(endpoint = Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(Instant.parse("2026-12-05T00:00:00Z")))),
        )
        assertTrue(accept(Fixtures.cluster().id, newPin) is Outcome.Failure)
    }
}
