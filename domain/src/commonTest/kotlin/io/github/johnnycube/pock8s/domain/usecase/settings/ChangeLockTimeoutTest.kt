package io.github.johnnycube.pock8s.domain.usecase.settings

import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.AppSettings
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.testing.FakeAppSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ChangeLockTimeoutTest {
    private val store = FakeAppSettingsStore()
    private val verifier = FakeReauthProofVerifier()
    private val log = FakeSecurityLog()
    private val time = TestTime()
    private val changeLockTimeout = ChangeLockTimeout(store, verifier, log, time)

    @Test
    fun `a shorter lock timeout is saved without a prompt and logged`() = runTest {
        assertEquals(LockTimeoutDecision.Saved, changeLockTimeout(LockTimeout.IMMEDIATELY))
        assertEquals(LockTimeout.IMMEDIATELY, store.settings.value.lockTimeout)
        assertTrue(verifier.redeemed.isEmpty())
        val event = log.events.single()
        assertEquals(SecurityEventKind.LOCK_TIMEOUT_CHANGED, event.kind)
        assertEquals("SECONDS_60 -> IMMEDIATELY", event.detail)
        assertEquals(time.now(), event.at)
    }

    @Test
    fun `a longer lock timeout needs a proof for exactly that change`() = runTest {
        val first = changeLockTimeout(LockTimeout.MINUTES_5)
        val purpose = ReauthPurpose.LengthenLockTimeout(LockTimeout.SECONDS_60, LockTimeout.MINUTES_5)
        assertEquals(LockTimeoutDecision.RequiresReauth(purpose), first)
        assertEquals(LockTimeout.SECONDS_60, store.settings.value.lockTimeout, "nothing changes before the proof")
        assertTrue(log.events.isEmpty())

        assertEquals(LockTimeoutDecision.Saved, changeLockTimeout(LockTimeout.MINUTES_5, verifier.issue(purpose)))
        assertEquals(LockTimeout.MINUTES_5, store.settings.value.lockTimeout)
        assertEquals(listOf<ReauthPurpose>(purpose), verifier.redeemed)
        assertEquals("SECONDS_60 -> MINUTES_5", log.events.single().detail)
    }

    @Test
    fun `a proof for another change or a used or forged proof is refused`() = runTest {
        store.settings.value = AppSettings(lockTimeout = LockTimeout.IMMEDIATELY)
        val toThirty = verifier.issue(ReauthPurpose.LengthenLockTimeout(LockTimeout.IMMEDIATELY, LockTimeout.SECONDS_30))
        assertEquals(LockTimeoutDecision.ProofRejected, changeLockTimeout(LockTimeout.MINUTES_5, toThirty))

        val purpose = ReauthPurpose.LengthenLockTimeout(LockTimeout.IMMEDIATELY, LockTimeout.MINUTES_5)
        val forged = object : io.github.johnnycube.pock8s.domain.guard.ReauthProof {
            override val purpose: ReauthPurpose = purpose
        }
        assertEquals(LockTimeoutDecision.ProofRejected, changeLockTimeout(LockTimeout.MINUTES_5, forged))

        val proof = verifier.issue(purpose)
        assertEquals(LockTimeoutDecision.Saved, changeLockTimeout(LockTimeout.MINUTES_5, proof))
        store.settings.value = AppSettings(lockTimeout = LockTimeout.IMMEDIATELY)
        assertEquals(LockTimeoutDecision.ProofRejected, changeLockTimeout(LockTimeout.MINUTES_5, proof), "a proof is good once")
        assertEquals(LockTimeout.IMMEDIATELY, store.settings.value.lockTimeout)
    }

    @Test
    fun `a proof issued before the timeout changed does not cover the new starting point`() = runTest {
        val purpose = ReauthPurpose.LengthenLockTimeout(LockTimeout.SECONDS_60, LockTimeout.MINUTES_5)
        val proof = verifier.issue(purpose)
        // Shortened in the meantime: the prompt was for 60 seconds to 5 minutes, not for immediately to 5 minutes.
        store.settings.value = AppSettings(lockTimeout = LockTimeout.IMMEDIATELY)
        assertEquals(LockTimeoutDecision.ProofRejected, changeLockTimeout(LockTimeout.MINUTES_5, proof))
    }

    @Test
    fun `choosing the current timeout changes and logs nothing`() = runTest {
        assertEquals(LockTimeoutDecision.Saved, changeLockTimeout(LockTimeout.SECONDS_60))
        assertTrue(log.events.isEmpty())
        assertEquals(0, store.lockTimeoutWrites)
    }

    /**
     * Review M1: logged first, like `AuthorizeSecuritySettings`. A change that cannot be logged must not happen. Confirm
     * review L1: and it is reported, not thrown into the screen's scope.
     */
    @Test
    fun `a change that cannot be logged is reported and not saved`() = runTest {
        log.failure = IllegalStateException("security log not writable")
        assertIs<LockTimeoutDecision.Failed>(changeLockTimeout(LockTimeout.IMMEDIATELY))
        val purpose = ReauthPurpose.LengthenLockTimeout(LockTimeout.SECONDS_60, LockTimeout.MINUTES_5)
        val failed = assertIs<LockTimeoutDecision.Failed>(changeLockTimeout(LockTimeout.MINUTES_5, verifier.issue(purpose)))
        assertIs<KubeFailure.Unexpected>(failed.failure)
        assertFalse("not writable" in (failed.failure as KubeFailure.Unexpected).message, "no exception text on screen")
        assertEquals(LockTimeout.SECONDS_60, store.settings.value.lockTimeout)
        assertEquals(0, store.lockTimeoutWrites)
    }

    @Test
    fun `a timeout the store cannot save is reported and stays as it was`() = runTest {
        val failure = KubeFailure.Unexpected("settings file not writable")
        store.failure = failure
        assertEquals(LockTimeoutDecision.Failed(failure), changeLockTimeout(LockTimeout.IMMEDIATELY))
        assertEquals(LockTimeout.SECONDS_60, store.settings.value.lockTimeout)
    }
}
