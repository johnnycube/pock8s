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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertIs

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
        compose.onNodeWithTag(LOCK_SCREEN_TAG).assertExists()
        compose.onNodeWithTag(APP_CONTENT_TAG).assertDoesNotExist()
        val lock = (compose.activity.application as Pock8sApplication).graph.appLock
        assertIs<LockState.Locked>(lock.state.value)
    }
}
