package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class WriteWindowTest {
    private val time = TestTimeSource()
    private val window = TestWriteAuthority(time).window
    private val prod = ClusterId("prod")

    @Test
    fun expiresOnTheMonotonicClock() {
        window.openNow(prod)
        assertEquals(10.minutes, window.remaining(prod))
        time += 599.seconds
        assertTrue(window.isOpen(prod))
        time += 1.seconds
        assertFalse(window.isOpen(prod))
        assertEquals(Duration.ZERO, window.remaining(prod))
        assertTrue(prod !in window.windows.value)
    }

    @Test
    fun isObservable() {
        assertTrue(window.windows.value.isEmpty())
        window.openNow(prod)
        assertEquals(setOf(prod), window.windows.value.keys)
        window.close(prod)
        assertTrue(window.windows.value.isEmpty())
    }

    @Test
    fun closeAllClosesEveryWindow() {
        window.openNow(prod)
        window.openNow(ClusterId("prod-us"))
        window.closeAll()
        assertTrue(window.windows.value.isEmpty())
        assertFalse(window.isOpen(prod))
    }

    @Test
    fun aWindowDoesNotOpenAfterALockThatCameBetweenTheProofAndTheOpen() {
        val before = window.lockEpoch
        window.closeAll()
        assertEquals(null, window.open(prod, before))
        assertFalse(window.isOpen(prod))
        assertTrue(window.windows.value.isEmpty())
    }

    @Test
    fun concurrentOpensAndClosesKeepTheStateConsistent() = runTest {
        val clusters = (1..50).map { ClusterId("c$it") }
        withContext(Dispatchers.Default) {
            clusters.map { cluster ->
                async {
                    repeat(20) {
                        window.openNow(cluster)
                        window.close(cluster)
                    }
                    window.openNow(cluster)
                }
            }.awaitAll()
        }
        assertEquals(clusters.toSet(), window.windows.value.keys)
        assertEquals(clusters.size, window.windows.value.values.map { it.session }.toSet().size)
    }
}

class OpenWriteWindowTest {
    private val verifier = FakeVerifier()

    // The verifier is the window's own, fixed when it was built: no caller hands in another.
    private val prod = ClusterId("prod")
    private val clusters = FakeClusterRepository(listOf(Fixtures.cluster(id = prod.value)))
    private val authority = TestWriteAuthority(TestTimeSource(), verifier, clusters = clusters)
    private val window = authority.window
    private val openWriteWindow = authority.openWriteWindow

    @Test
    fun opensWithAProofTheBiometricAdapterIssued() = runTest {
        val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(prod))
        assertIs<OpenWriteWindow.Result.Opened>(openWriteWindow(prod, proof))
        assertTrue(window.isOpen(prod))
    }

    @Test
    fun aForgedProofOpensNothing() = runTest {
        val result = openWriteWindow(prod, ForgedProof(ReauthPurpose.OpenWriteWindow(prod)))
        assertEquals(OpenWriteWindow.Result.ProofRejected, result)
        assertFalse(window.isOpen(prod))
    }

    @Test
    fun aProofIsBoundToItsClusterAndWorksOnce() = runTest {
        val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(prod))
        assertEquals(OpenWriteWindow.Result.ProofRejected, openWriteWindow(ClusterId("prod-us"), proof))
        assertIs<OpenWriteWindow.Result.Opened>(openWriteWindow(prod, proof))
        window.close(prod)
        assertEquals(OpenWriteWindow.Result.ProofRejected, openWriteWindow(prod, proof))
        assertFalse(window.isOpen(prod))
    }

    @Test
    fun aLockWhileTheProofIsCheckedKeepsTheWindowClosed() = runTest {
        val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(prod))
        // The app goes to the background between the prompt's answer and the open.
        lateinit var locked: WriteWindow
        val locking = object : ReauthProofVerifier by verifier {
            override suspend fun redeem(proof: ReauthProof, purpose: ReauthPurpose): Boolean =
                verifier.redeem(proof, purpose).also { locked.closeAll() }
        }
        val authority = TestWriteAuthority(TestTimeSource(), locking, clusters = clusters)
        locked = authority.window
        assertEquals(OpenWriteWindow.Result.Interrupted, authority.openWriteWindow(prod, proof))
        assertFalse(locked.isOpen(prod))
    }

    @Test
    fun aProofMadeBeforeATripToTheBackgroundOpensNoWindowAfterIt() = runTest {
        // The prompt passed, the app went to the background before the window was asked for, and came back unlocked.
        // The trip revoked the proof, so it opens nothing; a prompt after the return does.
        val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(prod))
        window.closeAll()
        assertEquals(OpenWriteWindow.Result.ProofRejected, openWriteWindow(prod, proof))
        assertFalse(window.isOpen(prod))
        assertIs<OpenWriteWindow.Result.Opened>(openWriteWindow(prod, verifier.issue(ReauthPurpose.OpenWriteWindow(prod))))
    }

    @Test
    fun aClusterThatIsNotStoredGetsNoWindow() = runTest {
        val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(prod))
        clusters.remove(prod)
        assertEquals(OpenWriteWindow.Result.Interrupted, openWriteWindow(prod, proof))
        assertTrue(window.windows.value.isEmpty())
    }

    /** Whether the cluster is still stored is not known then, so the window does not stay. */
    @Test
    fun aRepositoryThatFailsLeavesNoWindow() = runTest {
        val broken = object : ClusterRepository by clusters {
            override suspend fun find(id: ClusterId) = error("the database is closed")
        }
        val other = TestWriteAuthority(TestTimeSource(), verifier, clusters = broken)
        assertFailsWith<IllegalStateException> { other.openWriteWindow(prod, verifier.issue(ReauthPurpose.OpenWriteWindow(prod))) }
        assertTrue(other.window.windows.value.isEmpty())
    }

    @Test
    fun aProofForASettingsChangeDoesNotOpenAWindow() = runTest {
        val change = SecuritySettingChange.WritePolicyChange(WritePolicy.WRITE_WINDOW, WritePolicy.OPEN)
        val proof = verifier.issue(ReauthPurpose.ChangeSecuritySettings(prod, listOf(change)))
        assertEquals(OpenWriteWindow.Result.ProofRejected, openWriteWindow(prod, proof))
    }
}
