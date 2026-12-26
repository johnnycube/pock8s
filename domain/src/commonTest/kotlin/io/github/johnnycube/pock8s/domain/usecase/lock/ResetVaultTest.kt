package io.github.johnnycube.pock8s.domain.usecase.lock

import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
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
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ResetVaultTest {
    private val steps = mutableListOf<String>()
    private val sessions = FakeClusterSessions()
    private val verifier = FakeReauthProofVerifier()
    private val authority = TestWriteAuthority(verifier = verifier, clusters = FakeClusterRepository(listOf(Fixtures.cluster(id = "lab"))))
    private val vault = FakeCredentialVault()
    private val lab = ClusterId("lab")
    private val token = VaultRef.forCluster(lab, VaultRef.Purpose.TOKEN)

    private fun reset(vault: CredentialVault = this.vault) = ResetVault(
        sessions,
        authority.window,
        object : CredentialVault by vault {
            override suspend fun reset() {
                steps += if (sessions.suspended && !authority.window.isOpen(lab)) "vault" else "vault with a session or window open"
                vault.reset()
            }
        },
    )

    @Test
    fun closesTheWindowsAndTheSessionsThenResetsTheVault() = runTest {
        assertIs<OpenWriteWindow.Result.Opened>(authority.openWriteWindow(lab, verifier.issue(ReauthPurpose.OpenWriteWindow(lab))))
        sessions.open(lab)
        vault.put(token, VaultSecret.BearerToken(SecretValue("t")))

        assertEquals(Outcome.Success(Unit), reset()())
        assertEquals(listOf("vault"), steps)
        assertFalse(authority.window.isOpen(lab))
        assertEquals(1, sessions.disposeAllCount)
        assertEquals(emptySet(), vault.refs())
    }

    @Test
    fun aVaultThatRefusesIsToldAndTheNextResetWorks() = runTest {
        vault.failingReset = true
        assertEquals(Outcome.Failure(KubeFailure.ResetIncomplete), reset()())
        vault.failingReset = false
        assertEquals(Outcome.Success(Unit), reset()())
        assertEquals(1, vault.resetCount)
    }

    /** A rotation or a lock cancels the caller; the reset finishes anyway. */
    @Test
    fun whoeverAskedForItMayGoAway() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slow = object : CredentialVault by vault {
            override suspend fun reset() {
                gate.await()
                vault.reset()
            }
        }
        val asking = launch { reset(slow)() }
        runCurrent()
        asking.cancel()
        runCurrent()
        assertEquals(0, vault.resetCount)
        gate.complete(Unit)
        runCurrent()
        assertTrue(asking.isCompleted)
        assertEquals(listOf("vault"), steps)
        assertEquals(1, vault.resetCount)
    }
}
