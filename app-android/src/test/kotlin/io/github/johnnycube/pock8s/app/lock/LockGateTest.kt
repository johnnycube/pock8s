package io.github.johnnycube.pock8s.app.lock

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.PowerManager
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

/** The first frame of a process is the lock screen; nothing of the app is composed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class LockGateTest {
    // Before the rule launches the activity. With the screen on, the lock screen asks for the unlock at its first focus, and
    // the lock is Unlocking until the prompt answers, on a thread this test does not wait for: it saw Locked or Unlocking by
    // the load of the machine. With the screen off nothing asks, and the lock stays as the process began it. That the first
    // focus asks with the screen on is LockPromptWiringTest's.
    init {
        val application = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(application).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        shadowOf(application.getSystemService(PowerManager::class.java)).setIsInteractive(false)
    }

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `a new process shows the lock screen and composes no content`() {
        compose.onNodeWithTag(LockTags.SCREEN).assertExists()
        compose.onNodeWithTag(APP_CONTENT_TAG).assertDoesNotExist()
        val lock = (compose.activity.application as Pock8sApplication).graph.appLock
        assertEquals<LockState>(LockState.Locked(), lock.state.value)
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
