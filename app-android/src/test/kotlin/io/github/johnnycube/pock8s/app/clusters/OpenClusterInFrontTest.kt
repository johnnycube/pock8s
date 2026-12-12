package io.github.johnnycube.pock8s.app.clusters

import android.app.Activity
import android.os.Build
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.startup.InitializationProvider
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.Pock8sApplication
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Through the app itself (S5 review M2): whether pock8s was on the screen when a request came is read from the process's
 * lifecycle. A request that brought a locked pock8s to the front opens after the unlock without a question; one that came
 * while pock8s was on the screen, locked or not, asks first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Pock8sApplication::class)
class OpenClusterInFrontTest {
    private val app = ApplicationProvider.getApplicationContext<Pock8sApplication>()
    private val requests = app.graph.clusterOpenRequests
    private val servers = listOf("https://lab.example.com:6443")

    init {
        // Android runs the startup provider before the application; Robolectric leaves it out, so the process lifecycle
        // would never hear of an activity.
        Robolectric.setupContentProvider(InitializationProvider::class.java, "${app.packageName}.androidx-startup")
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `a request that brings a locked pock8s to the front does not ask, one while it is on the screen does`() {
        assertFalse(ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED), "no activity yet")
        app.receiveOpenCluster(servers)
        requests.unlocked()
        assertFalse(assertNotNull(requests.current()).askFirst, "it brought the app to the front, the user unlocked for it")

        app.graph.appLock.lockNow()
        // The app's window policy hides overlays on every window; the manifest asks for it.
        shadowOf(app).grantPermissions("android.permission.HIDE_OVERLAY_WINDOWS")
        Robolectric.buildActivity(Activity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Lifecycle.State.RESUMED, ProcessLifecycleOwner.get().lifecycle.currentState)
        app.receiveOpenCluster(servers)
        requests.unlocked()
        assertTrue(assertNotNull(requests.current()).askFirst, "pock8s was on the screen, behind its lock")
    }
}
