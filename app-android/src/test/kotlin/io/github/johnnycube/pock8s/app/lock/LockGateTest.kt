package io.github.johnnycube.pock8s.app.lock

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.APP_CONTENT_TAG
import io.github.johnnycube.pock8s.app.MainActivity
import io.github.johnnycube.pock8s.app.Pock8sApplication
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.feature.shell.lock.LockFailure
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreenState
import io.github.johnnycube.pock8s.feature.shell.lock.LockTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Security review, App lock 1: the first frame of a process is the lock screen; nothing of the app is composed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class LockGateTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `a new process shows the lock screen and composes no content`() {
        compose.onNodeWithTag(LockTags.SCREEN).assertExists()
        compose.onNodeWithTag(APP_CONTENT_TAG).assertDoesNotExist()
        val lock = (compose.activity.application as Pock8sApplication).graph.appLock
        // The window has the focus at once, so the lock screen asks for the unlock (LockGate) and the lock is Unlocking until
        // the prompt answers. Robolectric's prompt answers when it likes: run alone, "no screen lock" within 0.1 s, so the lock
        // is Locked again; in the full suite not within 10 s. Either is the lock screen with nothing of the app composed, which
        // is what this test is for; only Unlocked would not be (it once failed asking for Locked and seeing Unlocking). Why
        // the prompt does not answer in the full suite is not known yet (backlog M9-14).
        val state = lock.state.value
        assertTrue(state is LockState.Locked || state == LockState.Unlocking, "$state")
    }

    @Test
    fun `the lock screen shows what the lock reports`() {
        assertEquals(LockScreenState(), lockScreenState(LockState.Locked(), softwareKeys = false))
        assertEquals(LockScreenState(unlocking = true), lockScreenState(LockState.Unlocking, softwareKeys = false))
        assertEquals(
            LockScreenState(failure = LockFailure.KEY_INVALIDATED, softwareKeys = true),
            lockScreenState(LockState.Locked(KubeFailure.VaultKeyInvalidated), softwareKeys = true),
        )
        assertEquals(
            LockScreenState(failure = LockFailure.CANCELLED, obscured = true),
            lockScreenState(LockState.Locked(KubeFailure.AuthenticationCancelled), softwareKeys = false, obscured = true),
        )
    }
}
