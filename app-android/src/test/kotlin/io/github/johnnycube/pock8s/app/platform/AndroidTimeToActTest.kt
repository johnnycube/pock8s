package io.github.johnnycube.pock8s.app.platform

import android.app.Application
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.Pock8sApplication
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** "Time to take action" as the app reads it, and that the login, the lock and nobody else's copy of it agree. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class AndroidTimeToActTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val manager = application.getSystemService(AccessibilityManager::class.java)
    private val timeToAct = AndroidTimeToAct(application)

    /** What the system tells the app when the person changes the setting. */
    private fun choose(controls: Duration, messages: Duration = controls) {
        ReflectionHelpers.setField(manager, "mInteractiveUiTimeout", controls.inWholeMilliseconds.toInt())
        ReflectionHelpers.setField(manager, "mNonInteractiveUiTimeout", messages.inWholeMilliseconds.toInt())
    }

    @Test
    fun noSettingIsZero() {
        assertEquals(Duration.ZERO, timeToAct.asked())
    }

    @Test
    fun theSettingIsReadEachTime() {
        choose(30.seconds)
        assertEquals(30.seconds, timeToAct.asked())
        choose(2.minutes, messages = 10.seconds)
        assertEquals(2.minutes, timeToAct.asked(), "the time for controls, not the one for messages")
        choose(10.seconds, messages = 2.minutes)
        assertEquals(10.seconds, timeToAct.asked(), "nor the longer of the two")
        choose(Duration.ZERO)
        assertEquals(Duration.ZERO, timeToAct.asked())
    }

    @Test
    fun theLockCountsTheSameTimeAsTheLogin() = runTest {
        val graph = (application as Pock8sApplication).graph
        assertEquals(5.minutes, graph.pendingLogins.during { it })
        assertEquals(5.minutes, graph.appLock.loginLimit)
        choose(2.minutes)
        assertEquals(8.minutes, graph.pendingLogins.during { it })
        assertEquals(8.minutes, graph.appLock.loginLimit)
    }
}
