package io.github.johnnycube.pock8s.domain.usecase.lock

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ConnectionPool
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.TokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

class UnlockAppTest {
    @Test
    fun unlocksTheVaultOrReportsWhy() = runTest {
        val vault = FakeCredentialVault(unlocked = false)
        val sessions = FakeClusterSessions()
        sessions.disposeAll()
        vault.unlockResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
        assertEquals(Outcome.Failure(KubeFailure.AuthenticationCancelled), UnlockApp(vault, sessions, FakeTokenRefreshes())())
        assertEquals(VaultState.Locked, vault.state.value)
        assertTrue(sessions.suspended, "no session opens before the user authenticated")
        vault.unlockResult = Outcome.Success(Unit)
        assertEquals(Outcome.Success(Unit), UnlockApp(vault, sessions, FakeTokenRefreshes())())
        assertEquals(VaultState.Unlocked, vault.state.value)
        assertFalse(sessions.suspended)
        assertEquals(1, sessions.resumeCount)
    }

    /** The lock stopped the OIDC refreshes; only a successful unlock lets them start again (M2-8). */
    @Test
    fun refreshesStartAgainOnlyAfterTheUnlock() = runTest {
        val vault = FakeCredentialVault()
        val sessions = FakeClusterSessions()
        val refreshes = FakeTokenRefreshes()
        LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), TestWriteAuthority().window, refreshes)()
        assertTrue(refreshes.stopped)
        vault.unlockResult = Outcome.Failure(KubeFailure.AuthenticationCancelled)
        UnlockApp(vault, sessions, refreshes)()
        assertTrue(refreshes.stopped, "a cancelled prompt leaves them stopped")
        assertFalse(refreshes.send())
        vault.unlockResult = Outcome.Success(Unit)
        UnlockApp(vault, sessions, refreshes)()
        assertFalse(refreshes.stopped)
        assertTrue(refreshes.send())
    }
}

class LockAppTest {
    @Test
    fun closesEverySessionBeforeLockingTheVault() = runTest {
        val sessions = FakeClusterSessions()
        val vault = FakeCredentialVault()
        sessions.open(ClusterId("a"))
        val session = sessions.session(ClusterId("a"))
        LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), TestWriteAuthority().window, FakeTokenRefreshes())()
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
        val lock = LockApp(
            FakeClusterSessions(),
            FakeConnectionPool(),
            FakeCredentialVault(),
            idlePortForwards(),
            authority.window,
            FakeTokenRefreshes(),
        )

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
        LockApp(sessions, pool, vault, idlePortForwards(), TestWriteAuthority().window, FakeTokenRefreshes())()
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
        runCatching { LockApp(sessions, pool, vault, idlePortForwards(), TestWriteAuthority().window, FakeTokenRefreshes())() }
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
        val result = runCatching { LockApp(failing, pool, vault, idlePortForwards(), TestWriteAuthority().window, FakeTokenRefreshes())() }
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
        val lock = launch {
            LockApp(hanging, pool, suspendingVault, idlePortForwards(), TestWriteAuthority().window, FakeTokenRefreshes())()
        }
        runCurrent()
        lock.cancel()
        lock.join()
        assertEquals(1, closed)
        assertEquals(VaultState.Locked, vault.state.value)
    }

    private val tokens = VaultRef.forIdentity(IdentityId("ops"), VaultRef.Purpose.OIDC_TOKENS)

    private fun lockApp(vault: CredentialVault, refreshes: FakeTokenRefreshes, sessions: ClusterSessions = FakeClusterSessions()) =
        LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), TestWriteAuthority().window, refreshes)

    /** Backlog M2-8: refreshes stop before anything else closes, so none starts while the lock runs. */
    @Test
    fun stopsTheRefreshesFirst() = runTest {
        val sessions = FakeClusterSessions()
        val vault = FakeCredentialVault()
        val refreshes = FakeTokenRefreshes()
        val seen = mutableListOf<String>()
        refreshes.onStop = { seen += "disposed: ${sessions.disposeAllCount}, vault: ${vault.state.value}" }
        lockApp(vault, refreshes, sessions)()
        assertEquals(listOf("disposed: 0, vault: ${VaultState.Unlocked}"), seen)
        assertEquals(1, refreshes.stopCount)
        assertFalse(refreshes.send(), "no refresh goes out after the lock began")
    }

    /**
     * Backlog M2-8: a refresh sent before the lock has spent the old refresh token at the provider. The vault waits for it,
     * so the rotated one is stored, and locks as soon as it is.
     */
    @Test
    fun aRefreshInFlightStoresItsRotatedTokenBeforeTheVaultLocks() = runTest {
        val vault = FakeCredentialVault()
        val refreshes = FakeTokenRefreshes()
        assertTrue(refreshes.send())
        var saved: Outcome<Unit>? = null
        launch {
            delay(1.seconds)
            saved = vault.put(tokens, VaultSecret.OidcTokens(refreshToken = SecretValue("refresh-2"), idToken = null))
            refreshes.land()
        }
        val lock = launch { lockApp(vault, refreshes)() }
        runCurrent()
        assertEquals(VaultState.Unlocked, vault.state.value)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertTrue(lock.isCompleted)
        assertEquals(1_000, currentTime)
        assertEquals(Outcome.Success(Unit), saved)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(0, refreshes.abandoned)
    }

    /** Backlog M2-8: a refresh that hangs is abandoned at the bound, and the vault locks then. A later lock does not wait for it. */
    @Test
    fun aHangingRefreshIsAbandonedAtTheBound() = runTest {
        val sessions = FakeClusterSessions()
        val vault = FakeCredentialVault()
        val refreshes = FakeTokenRefreshes()
        assertTrue(refreshes.send())
        val lock = launch { lockApp(vault, refreshes, sessions)() }
        advanceTimeBy(LockApp.REFRESH_WAIT - 1.milliseconds)
        runCurrent()
        assertEquals(VaultState.Unlocked, vault.state.value)
        assertTrue(sessions.suspended, "only the vault waits: the sessions are closed already")
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertTrue(lock.isCompleted)
        assertEquals(LockApp.REFRESH_WAIT.inWholeMilliseconds, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(1, refreshes.abandoned)

        vault.unlock()
        lockApp(vault, refreshes, sessions)()
        assertEquals(LockApp.REFRESH_WAIT.inWholeMilliseconds, currentTime, "nothing in flight, no wait")
        assertEquals(VaultState.Locked, vault.state.value)
    }

    /** A lock cancelled while it waits for a refresh locks the vault at once. */
    @Test
    fun aCancelledLockDoesNotWaitForRefreshes() = runTest {
        val vault = FakeCredentialVault()
        val refreshes = FakeTokenRefreshes()
        assertTrue(refreshes.send())
        val lock = launch { lockApp(vault, refreshes)() }
        runCurrent()
        assertEquals(VaultState.Unlocked, vault.state.value)
        lock.cancel()
        lock.join()
        assertEquals(0, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)
    }

    /** The wait is best effort: a failure in it does not keep the vault open nor hide the failure of an earlier step. */
    @Test
    fun aFailingWaitStillLocksTheVault() = runTest {
        val vault = FakeCredentialVault()
        val failing = object : TokenRefreshes by FakeTokenRefreshes() {
            override suspend fun awaitInFlight() = throw IllegalStateException("wait failed")
        }
        LockApp(FakeClusterSessions(), FakeConnectionPool(), vault, idlePortForwards(), TestWriteAuthority().window, failing)()
        assertEquals(VaultState.Locked, vault.state.value)
    }

    /** Backlog M2-8: the lock of a screen that went off does not wait; the device may suspend at once. */
    @Test
    fun aLockWithoutWaitingLocksTheVaultAtOnce() = runTest {
        val vault = FakeCredentialVault()
        val refreshes = FakeTokenRefreshes()
        assertTrue(refreshes.send())
        lockApp(vault, refreshes)(waitForRefreshes = false)
        assertEquals(0, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(1, refreshes.abandoned)
        assertTrue(refreshes.stopped)
    }

    /** Backlog M2-8: a wait that runs when the screen goes off ends, and the vault locks then. */
    @Test
    fun stopWaitingCutsARunningWait() = runTest {
        val vault = FakeCredentialVault()
        val refreshes = FakeTokenRefreshes()
        assertTrue(refreshes.send())
        val lockApp = lockApp(vault, refreshes)
        val lock = launch { lockApp() }
        advanceTimeBy(1.seconds)
        assertEquals(VaultState.Unlocked, vault.state.value)
        lockApp.stopWaiting()
        runCurrent()
        assertTrue(lock.isCompleted)
        assertEquals(1_000, currentTime)
        assertEquals(VaultState.Locked, vault.state.value)
    }
}
