package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The reveal authority (M4-12, M4-8 design 6.3): a grant only from a fresh proof for exactly one Secret, for two minutes. */
class SecretRevealsTest {
    private val time = TestTime()
    private val verifier = FakeReauthProofVerifier(time)
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val authority = TestWriteAuthority(time, verifier, FakeSha256, FakeClusterRepository(listOf(lab, prod)))
    private val reveals = authority.secretReveals
    private val db = ObjectRef(GroupKind.SECRET, "team-a", "db")

    private fun purpose(cluster: ClusterId = lab.id, ref: ObjectRef = db, uid: String = UID) = ReauthPurpose.RevealSecretValues(
        cluster,
        ref,
        uid,
    )

    private suspend fun open(
        cluster: ClusterId = lab.id,
        ref: ObjectRef = db,
        uid: String = UID,
        proof: ReauthProof = verifier.issue(
            purpose(cluster, ref, uid),
        ),
    ) =
        reveals.open(cluster, ref, uid, proof)

    private suspend fun grant(cluster: ClusterId = lab.id): RevealGrant = assertIs<RevealOpening.Opened>(open(cluster)).grant

    @Test
    fun aProofForExactlyThatSecretOpensAGrantBoundToItsClusterObjectAndServer() = runTest {
        val grant = grant()
        assertTrue(grant.holds())
        assertNull(grant.endReason())
        assertEquals(2.minutes, grant.remaining())
        assertTrue(grant.binds(lab.id, db))
        assertEquals(UID, grant.uid)
        assertTrue(grant.grantedBy(reveals))
        assertTrue(grant.reaches(lab.endpoint), "the registration's server")
        assertFalse(grant.reaches(prod.endpoint))
        assertEquals(listOf<ReauthPurpose>(purpose()), verifier.redeemed)
    }

    @Test
    fun aGrantReachesOnlyTheServerAndTrustItWasIssuedFor() = runTest {
        // Review of R1, L1: the registration's trust changed inside the two minutes. A session built for the new trust
        // reads nothing under the grant, as a ticket's write is not sent on a client that trusts another CA.
        val grant = grant()
        val ca = "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----\n"
        val changed = listOf(
            Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.CustomCa(ca))),
            Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(time.now())),
            Fixtures.endpoint(tls = TlsMode.Verified(TrustRoots.System, serverName = "api.internal")),
            Fixtures.endpoint(server = "https://lab.example.com:7443"),
        )
        changed.forEach { assertFalse(grant.reaches(it), "$it") }
        assertTrue(
            grant.reaches(lab.endpoint.withPin(CaFingerprint("aa".repeat(32)))),
            "the CA pin of trust on first use is left out, as for a ticket",
        )
    }

    @Test
    fun aRegistrationWhoseServerDoesNotParseReachesNothing() = runTest {
        // Review of R1, N4: two servers that do not parse are both "no address"; equal, they must not count as the same.
        val broken = Fixtures.cluster(
            "odd",
            endpoint = Endpoint(Fixtures.endpoint().server.copy(basePath = "/a/../b"), TlsMode.Verified(TrustRoots.System)),
        )
        val local = TestWriteAuthority(time, verifier, FakeSha256, FakeClusterRepository(listOf(broken)))
        val proof = verifier.issue(ReauthPurpose.RevealSecretValues(broken.id, db, UID))
        val grant = assertIs<RevealOpening.Opened>(local.secretReveals.open(broken.id, db, UID, proof)).grant
        assertFalse(grant.reaches(broken.endpoint), "an unparsed address reaches nothing, not even itself")
        assertFalse(grant.reaches(lab.endpoint))
    }

    @Test
    fun theTwoMinutesCountFromThePrompt() = runTest {
        // Review of R1, L3: the proof was handed in 20 seconds after the prompt passed.
        val proof = verifier.issue(purpose())
        time.advanceBy(20.seconds)
        val grant = assertIs<RevealOpening.Opened>(open(proof = proof)).grant
        assertEquals(100.seconds, grant.remaining())
        time.advanceBy(100.seconds)
        assertEquals(RevealEnd.TIMED_OUT, grant.endReason())
    }

    @Test
    fun aProofMadeBeforeATripToTheBackgroundOpensNothingAfterIt() = runTest {
        // Review of R1, L4: the trip revoked it; the epoch read after the return would not have noticed.
        val proof = verifier.issue(purpose())
        authority.window.closeAll()
        assertEquals(RevealOpening.ProofRejected, open(proof = proof))
        assertTrue(verifier.redeemed.isEmpty())
    }

    @Test
    fun theSameVerificationOpensARevealOnProductionWithoutAWriteWindow() = runTest {
        val grant = grant(prod.id)
        assertTrue(grant.holds())
        assertFalse(authority.window.isOpen(prod.id), "a reveal is a read: no window opens, none is needed")
    }

    @Test
    fun aProofForAnotherPurposeOpensNothing() = runTest {
        assertEquals(RevealOpening.ProofRejected, open(proof = verifier.issue(ReauthPurpose.OpenWriteWindow(lab.id))))
    }

    @Test
    fun aProofForAnotherSecretClusterOrUidOpensNothing() = runTest {
        val other = ObjectRef(GroupKind.SECRET, "team-a", "api-keys")
        assertEquals(RevealOpening.ProofRejected, open(ref = other, proof = verifier.issue(purpose())))
        assertEquals(RevealOpening.ProofRejected, open(ref = db.copy(namespace = "team-b"), proof = verifier.issue(purpose())))
        assertEquals(RevealOpening.ProofRejected, open(cluster = prod.id, proof = verifier.issue(purpose())))
        assertEquals(RevealOpening.ProofRejected, open(uid = "uid-of-a-new-db", proof = verifier.issue(purpose())))
    }

    @Test
    fun oneVerificationOpensOneSecretOnce() = runTest {
        val proof = verifier.issue(purpose())
        assertIs<RevealOpening.Opened>(open(proof = proof))
        assertEquals(RevealOpening.ProofRejected, open(proof = proof), "the same proof again")
        val other = ObjectRef(GroupKind.SECRET, "team-a", "api-keys")
        assertEquals(RevealOpening.ProofRejected, open(ref = other, proof = proof), "a second Secret on the same verification")
    }

    @Test
    fun aProofTheVerifierDidNotIssueOpensNothing() = runTest {
        val forged = object : ReauthProof {
            override val purpose: ReauthPurpose = purpose()
        }
        assertEquals(RevealOpening.ProofRejected, open(proof = forged))
    }

    @Test
    fun onlyASecretByNamespaceNameAndUidIsRevealedAndItsProofStaysUnspent() = runTest {
        val map = ObjectRef(GroupKind.CONFIG_MAP, "team-a", "settings")
        assertEquals(RevealOpening.NotASecret, open(ref = map, proof = verifier.issue(purpose(ref = map))))
        val clusterWide = ObjectRef(GroupKind.SECRET, null, "db")
        assertEquals(RevealOpening.NotASecret, open(ref = clusterWide, proof = verifier.issue(purpose(ref = clusterWide))))
        assertEquals(RevealOpening.NotASecret, open(uid = "", proof = verifier.issue(purpose(uid = ""))))
        assertTrue(verifier.redeemed.isEmpty())
    }

    @Test
    fun anUnknownClusterOpensNothing() = runTest {
        val gone = ClusterId("gone")
        assertEquals(RevealOpening.UnknownCluster, open(cluster = gone, proof = verifier.issue(purpose(cluster = gone))))
    }

    @Test
    fun aLockOrTheBackgroundWhileTheProofIsCheckedOpensNothing() = runTest {
        val lockingOwn = object : ReauthProofVerifier by verifier {
            lateinit var window: WriteWindow

            override suspend fun redeem(proof: ReauthProof, purpose: ReauthPurpose): Boolean =
                verifier.redeem(proof, purpose).also { window.closeAll() }
        }
        val locked = TestWriteAuthority(time, lockingOwn, FakeSha256, FakeClusterRepository(listOf(lab)))
        lockingOwn.window = locked.window
        assertEquals(RevealOpening.Interrupted, locked.secretReveals.open(lab.id, db, UID, verifier.issue(purpose())))
    }

    @Test
    fun aLockWhileTheClusterIsLookedUpOpensNothing() = runTest {
        // Review of R1, L8: the one check after the grant is issued notices a lock at any point since the epoch was read.
        val repository = FakeClusterRepository(listOf(lab))
        lateinit var window: WriteWindow
        val looking = object : ClusterRepository by repository {
            override suspend fun find(id: ClusterId) = repository.find(id).also { window.closeAll() }
        }
        val locked = TestWriteAuthority(time, verifier, FakeSha256, looking)
        window = locked.window
        assertEquals(RevealOpening.Interrupted, locked.secretReveals.open(lab.id, db, UID, verifier.issue(purpose())))
    }

    @Test
    fun aGrantHoldsForTwoMinutesOnTheAuthoritysClock() = runTest {
        val grant = grant()
        time.advanceBy(119.seconds)
        assertTrue(grant.holds())
        assertEquals(1.seconds, grant.remaining())
        time.advanceBy(1.seconds)
        assertFalse(grant.holds())
        assertEquals(RevealEnd.TIMED_OUT, grant.endReason())
        assertEquals(Duration.ZERO, grant.remaining())
    }

    @Test
    fun aGrantEndsAtTheLockAndInTheBackgroundAndStaysEndedAfterTheReturn() = runTest {
        val grant = grant()
        authority.window.closeAll()
        assertFalse(grant.holds())
        assertEquals(RevealEnd.LOCKED_OR_BACKGROUND, grant.endReason())
        // Back in the foreground, unlocked again: the epoch does not move back, so the reveal stays over.
        assertFalse(grant.holds())
        assertTrue(grant(lab.id).holds(), "a new verification opens a new reveal")
    }

    @Test
    fun hideAndLeavingTheScreenEndAGrant() = runTest {
        val grant = grant()
        grant.end()
        assertFalse(grant.holds())
        assertEquals(RevealEnd.HIDDEN, grant.endReason())
        grant.end()
        assertEquals(RevealEnd.HIDDEN, grant.endReason(), "twice is safe")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun awaitEndReturnsAtHideAndAtTheLockAtOnceAndAtTheTimeout() = runTest {
        val hidden = grant()
        val byHide = async { hidden.awaitEnd() }
        runCurrent()
        hidden.end()
        assertEquals(RevealEnd.HIDDEN, byHide.await())

        val locked = grant()
        val byLock = async { locked.awaitEnd() }
        runCurrent()
        authority.window.closeAll()
        assertEquals(RevealEnd.LOCKED_OR_BACKGROUND, byLock.await())

        val timed = grant()
        val byTime = async { timed.awaitEnd() }
        runCurrent()
        time.advanceBy(2.minutes)
        assertEquals(RevealEnd.TIMED_OUT, byTime.await())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun theAuthorityWipesTheValuesAtTheLockAndAtTheTimeoutWithoutACaller() = runTest {
        // Review of R1, L2: no screen asks; the authority's watcher wipes the values all the same.
        val watched = TestWriteAuthority(time, verifier, FakeSha256, FakeClusterRepository(listOf(lab)), revealScope = backgroundScope)
        val path = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("password")))
        suspend fun opened(): RevealGrant = assertIs<RevealOpening.Opened>(
            watched.openSecretReveal(lab.id, db, UID, verifier.issue(purpose())),
        ).grant

        val byLock = opened()
        val locked = watched.reveals.value(byLock, path, "c3VwZXJzZWNyZXQ=", "fp")!!
        runCurrent()
        watched.window.closeAll()
        runCurrent()
        assertEquals(0, locked.length, "wiped at the lock, before any caller asked")

        val byTime = opened()
        val timed = watched.reveals.value(byTime, path, "c3VwZXJzZWNyZXQ=", "fp")!!
        runCurrent()
        time.advanceBy(2.minutes)
        advanceTimeBy(SecretReveals.END_CHECK)
        runCurrent()
        assertEquals(0, timed.length, "wiped within a second of the two minutes")
    }

    @Test
    fun aGrantOfASecondAuthorityIsNotTheAppsOne() = runTest {
        val grant = grant()
        val second = TestWriteAuthority(time, verifier, FakeSha256, FakeClusterRepository(listOf(lab)))
        assertFalse(grant.grantedBy(second.secretReveals))
        assertTrue(second.secretReveals.checksWindow(second.window))
        assertFalse(second.secretReveals.checksWindow(authority.window))
        assertSame(reveals, authority.secretReveals)
        assertTrue(reveals.owns(authority.reveals))
        assertFalse(reveals.owns(second.reveals), "each authority holds its own factory")
        assertTrue(reveals.countsOn(time))
    }

    @Test
    fun aGrantSaysWhichSecretItIsForAndNothingMore() = runTest {
        assertEquals("RevealGrant(secret/db in team-a on lab)", grant().toString())
    }

    private companion object {
        const val UID = "uid-db"
    }
}
