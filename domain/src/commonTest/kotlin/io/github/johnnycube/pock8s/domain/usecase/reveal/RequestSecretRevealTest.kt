package io.github.johnnycube.pock8s.domain.usecase.reveal

import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Asking to show a Secret's values (M4-12): a prompt for exactly that Secret, then the opening at once. */
class RequestSecretRevealTest {
    private val time = TestTime()
    private val verifier = FakeReauthProofVerifier(time)
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val authority = TestWriteAuthority(time, verifier, FakeSha256, FakeClusterRepository(listOf(prod)))
    private val db = ObjectRef(GroupKind.SECRET, "team-a", "db")
    private val asked = mutableListOf<ReauthPurpose>()
    private val passes = ReauthPrompt { purpose ->
        asked += purpose
        Outcome.Success(verifier.issue(purpose))
    }

    @Test
    fun thePromptNamesExactlyThisSecretAndItsUidAndTheRevealOpensRightAfter() = runTest {
        val opened = assertIs<RevealRequest.Opened>(RequestSecretReveal(passes, authority.openSecretReveal)(prod.id, db, "uid-db"))
        assertEquals(listOf<ReauthPurpose>(ReauthPurpose.RevealSecretValues(prod.id, db, "uid-db")), asked)
        assertEquals(asked, verifier.redeemed, "redeemed at once, for the purpose prompted")
        assertTrue(opened.grant.holds() && opened.grant.binds(prod.id, db) && opened.grant.uid == "uid-db")
        assertTrue(!authority.window.isOpen(prod.id), "no write window on production either")
        assertEquals("Opened(RevealGrant(secret/db in team-a on prod))", opened.toString())
    }

    @Test
    fun aCancelledOrFailedPromptOpensNothing() = runTest {
        val cancelled = ReauthPrompt { Outcome.Failure(KubeFailure.AuthenticationCancelled) }
        assertEquals(RevealRequest.Cancelled, RequestSecretReveal(cancelled, authority.openSecretReveal)(prod.id, db, "uid-db"))
        val failure = KubeFailure.Unexpected("no biometrics enrolled")
        val failed = ReauthPrompt { Outcome.Failure(failure) }
        assertEquals(RevealRequest.Failed(failure), RequestSecretReveal(failed, authority.openSecretReveal)(prod.id, db, "uid-db"))
        assertTrue(verifier.redeemed.isEmpty())
    }

    @Test
    fun aLockOrTheBackgroundBetweenThePromptAndTheOpeningOpensNothing() = runTest {
        // The trip revokes the proof (review of R1, L4): it is refused, not opened.
        val tripped = ReauthPrompt { purpose -> verifier.issue(purpose).also { authority.window.closeAll() }.let { Outcome.Success(it) } }
        assertEquals(RevealRequest.ProofRejected, RequestSecretReveal(tripped, authority.openSecretReveal)(prod.id, db, "uid-db"))
    }

    @Test
    fun aProofForAnotherSecretOpensNothing() = runTest {
        val other =
            ReauthPrompt {
                Outcome.Success(verifier.issue(ReauthPurpose.RevealSecretValues(prod.id, db.copy(name = "api-keys"), "uid-db")))
            }
        assertEquals(RevealRequest.ProofRejected, RequestSecretReveal(other, authority.openSecretReveal)(prod.id, db, "uid-db"))
    }

    @Test
    fun nothingButASecretWithANamespaceNameAndUidIsPromptedFor() = runTest {
        val request = RequestSecretReveal(passes, authority.openSecretReveal)
        assertEquals(RevealRequest.NotASecret, request(prod.id, ObjectRef(GroupKind.CONFIG_MAP, "team-a", "db"), "uid-db"))
        assertEquals(RevealRequest.NotASecret, request(prod.id, db, ""))
        assertEquals(RevealRequest.NotASecret, request(prod.id, db.copy(namespace = null), "uid-db"))
        assertTrue(asked.isEmpty(), "no prompt that could open nothing")
    }

    @Test
    fun anUnknownClusterFails() = runTest {
        val gone = ClusterId("gone")
        assertEquals(
            RevealRequest.Failed(KubeFailure.UnknownCluster(gone)),
            RequestSecretReveal(passes, authority.openSecretReveal)(gone, db, "uid-db"),
        )
    }
}
