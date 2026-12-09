package io.github.johnnycube.pock8s.domain.usecase.lock

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ConnectionPool
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class UnlockAppTest {
    @Test
    fun unlocksTheVaultOrReportsWhy() = runTest {
        val vault = FakeCredentialVault(unlocked = false)
        val sessions = FakeClusterSessions()
        sessions.disposeAll()
        vault.unlockResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
        assertEquals(Outcome.Failure(KubeFailure.AuthenticationCancelled), UnlockApp(vault, sessions)())
        assertEquals(VaultState.Locked, vault.state.value)
        assertTrue(sessions.suspended, "no session opens before the user authenticated")
        vault.unlockResult = Outcome.Success(Unit)
        assertEquals(Outcome.Success(Unit), UnlockApp(vault, sessions)())
        assertEquals(VaultState.Unlocked, vault.state.value)
        assertFalse(sessions.suspended)
        assertEquals(1, sessions.resumeCount)
    }
}

class LockAppTest {
    @Test
    fun closesEverySessionBeforeLockingTheVault() = runTest {
        val sessions = FakeClusterSessions()
        val vault = FakeCredentialVault()
        sessions.open(ClusterId("a"))
        val session = sessions.session(ClusterId("a"))
        LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), TestWriteAuthority().window)()
        assertEquals(1, sessions.disposeAllCount)
        assertTrue(session.closed)
        assertTrue(sessions.live.value.isEmpty())
        assertEquals(VaultState.Locked, vault.state.value)
        assertTrue(sessions.suspended, "nothing reopens a session until the unlock")
    }

    /**
     * A running forward's ticket answers for its connections: the lock ends it, and so does the lock's deadline in the
     * background once passed, before the lock's timer fired.
     */
    @Test
    fun theLockAndItsDeadlineEndAForwardsTicket() = runTest {
        val time = TestTimeSource()
        val authority = TestWriteAuthority(time)
        val forward = PortForwardRequests.request(PortForwardTarget(ObjectRef(GroupKind.POD, "shop", "api-1"), 8080))
        val lock = LockApp(FakeClusterSessions(), FakeConnectionPool(), FakeCredentialVault(), idlePortForwards(), authority.window)

        val background = authority.ticket(ClusterId("lab"), forward).also { assertNotNull(it.takeSend()) }
        lock.dueAt(time.markNow() + 30.seconds)
        time += 29.seconds
        assertTrue(background.sessionHolds())
        time += 1.seconds
        assertFalse(background.sessionHolds())

        lock.dueAt(null)
        val running = authority.ticket(ClusterId("lab"), forward).also { assertNotNull(it.takeSend()) }
        assertTrue(running.sessionHolds())
        lock()
        assertFalse(running.sessionHolds())
        assertFalse(background.sessionHolds())
    }

    /** Pooled connections outlive their sessions; a lock closes them after the sessions, whose calls release them. */
    @Test
    fun closesThePooledConnectionsAfterTheSessions() = runTest {
        val sessions = FakeClusterSessions()
        val vault = FakeCredentialVault()
        sessions.open(ClusterId("a"))
        val seen = mutableListOf<String>()
        val pool = FakeConnectionPool {
            seen += "sessions disposed: ${sessions.disposeAllCount}"
            seen += "vault: ${vault.state.value}"
        }
        LockApp(sessions, pool, vault, idlePortForwards(), TestWriteAuthority().window)()
        assertEquals(1, pool.closeAllCount)
        assertEquals(listOf("sessions disposed: 1", "vault: ${VaultState.Unlocked}"), seen)
        assertEquals(VaultState.Locked, vault.state.value)
    }

    /** Every step is best effort: closing the connections and locking the vault run whatever the steps before throw. */
    @Test
    fun locksTheVaultEvenWhenClosingTheConnectionsFails() = runTest {
        val sessions = FakeClusterSessions()
        val vault = FakeCredentialVault()
        val pool = FakeConnectionPool { throw IllegalStateException("engine close failed") }
        runCatching { LockApp(sessions, pool, vault, idlePortForwards(), TestWriteAuthority().window)() }
        assertEquals(VaultState.Locked, vault.state.value)
        assertTrue(sessions.suspended)
    }

    @Test
    fun closesTheConnectionsAndLocksTheVaultEvenWhenClosingTheSessionsFails() = runTest {
        val failing = object : ClusterSessions by FakeClusterSessions() {
            override suspend fun disposeAll() = throw IllegalStateException("session close failed")
        }
        val vault = FakeCredentialVault()
        val pool = FakeConnectionPool()
        val result = runCatching { LockApp(failing, pool, vault, idlePortForwards(), TestWriteAuthority().window)() }
        assertEquals("session close failed", result.exceptionOrNull()?.message)
        assertEquals(1, pool.closeAllCount)
        assertEquals(VaultState.Locked, vault.state.value)
    }

    /** A lock cancelled half way (its scope ends) still closes the connections and locks the vault. */
    @Test
    fun aCancelledLockStillClosesTheConnectionsAndLocksTheVault() = runTest {
        val hanging = object : ClusterSessions by FakeClusterSessions() {
            override suspend fun disposeAll() = awaitCancellation()
        }
        val vault = FakeCredentialVault()
        val suspendingVault = object : CredentialVault by vault {
            override suspend fun lock() {
                yield()
                vault.lock()
            }
        }
        var closed = 0
        val pool = object : ConnectionPool {
            override suspend fun closeAll() {
                yield()
                closed++
            }
        }
        val lock = launch { LockApp(hanging, pool, suspendingVault, idlePortForwards(), TestWriteAuthority().window)() }
        runCurrent()
        lock.cancel()
        lock.join()
        assertEquals(1, closed)
        assertEquals(VaultState.Locked, vault.state.value)
    }
}
