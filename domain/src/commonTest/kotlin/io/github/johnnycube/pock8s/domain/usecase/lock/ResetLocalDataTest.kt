package io.github.johnnycube.pock8s.domain.usecase.lock

import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.LocalDatabase
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeLocalDatabase
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResetLocalDataTest {
    private val steps = mutableListOf<String>()
    private val sessions = FakeClusterSessions()
    private val verifier = FakeReauthProofVerifier()
    private val authority = TestWriteAuthority(verifier = verifier, clusters = FakeClusterRepository(listOf(Fixtures.cluster(id = "lab"))))
    private val vault = FakeCredentialVault()
    private val database = FakeLocalDatabase(steps = steps)
    private val lab = ClusterId("lab")
    private val token = VaultRef.forCluster(lab, VaultRef.Purpose.TOKEN)

    private fun reset(vault: CredentialVault = this.vault, database: LocalDatabase = this.database) = ResetLocalData(
        ResetVault(
            sessions,
            authority.window,
            object : CredentialVault by vault {
                override suspend fun reset() {
                    steps += if (sessions.suspended && !authority.window.isOpen(lab)) "vault" else "vault with a session or window open"
                    vault.reset()
                }
            },
        ),
        database,
    )

    @Test
    fun closesWindowsAndSessionsResetsTheVaultThenMovesTheDatabaseAside() = runTest {
        database.opens += true
        database.open()
        assertIs(DatabaseState.Failed(mayPass = false), database.state.value)
        assertTrue(authority.openWriteWindow(lab, verifier.issue(ReauthPurpose.OpenWriteWindow(lab))) is OpenWriteWindow.Result.Opened)
        sessions.open(lab)
        vault.put(token, VaultSecret.BearerToken(SecretValue("t")))

        assertEquals(Outcome.Success(Unit), reset()())

        assertEquals(listOf("open", "vault", "move aside"), steps)
        assertFalse(authority.window.isOpen(lab))
        assertEquals(1, sessions.disposeAllCount)
        assertEquals(emptySet(), vault.refs())
        assertEquals(DatabaseState.Closed, database.state.value, "the next unlock opens an empty one")
    }

    /** No list goes while its credentials stay: a vault that is not reset keeps the database where it is. */
    @Test
    fun aVaultThatRefusesKeepsTheDatabase() = runTest {
        vault.failingReset = true
        assertEquals(Outcome.Failure(KubeFailure.ResetIncomplete), reset()())
        assertEquals(0, database.movedAside)
    }

    @Test
    fun aDatabaseThatStaysIsAnIncompleteResetAndTheNextOneWorks() = runTest {
        database.failingMoveAside = true
        assertEquals(Outcome.Failure(KubeFailure.ResetIncomplete), reset()())
        database.failingMoveAside = false
        assertEquals(Outcome.Success(Unit), reset()())
        assertEquals(1, database.movedAside)
        assertEquals(2, vault.resetCount)
    }

    /** The screen that asked may go away, by a lock above all, which the vault's reset brings itself; the reset finishes. */
    @Test
    fun whoeverAskedForItMayGoAway() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slow = object : LocalDatabase by database {
            override suspend fun moveAside() {
                gate.await()
                database.moveAside()
            }
        }
        val asking = launch { reset(database = slow)() }
        runCurrent()
        asking.cancel()
        runCurrent()
        assertEquals(1, vault.resetCount)
        assertEquals(0, database.movedAside)
        gate.complete(Unit)
        runCurrent()
        assertTrue(asking.isCompleted)
        assertEquals(1, database.movedAside)
    }

    private fun assertIs(expected: DatabaseState, actual: DatabaseState) = assertEquals(expected, actual)
}
