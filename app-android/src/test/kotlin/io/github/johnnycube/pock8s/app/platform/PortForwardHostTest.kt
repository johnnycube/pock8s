package io.github.johnnycube.pock8s.app.platform

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.testing.FakeNotificationAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import kotlin.time.TimeSource

/** What the platform adds to the forwards' lifetime: the service while one runs, and no forward unseen in the background. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PortForwardHostTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val forwards = PortForwards(TimeSource.Monotonic, scope.coroutineContext)
    private val notifications = FakeNotificationAccess()
    private val started = mutableListOf<Context>()
    private val owner = object : LifecycleOwner {
        override val lifecycle: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
    }

    @After
    fun tearDown() {
        forwards.stopAll(PortForwardStopReason.USER)
        scope.cancel()
    }

    private fun host(start: (Context) -> Unit = { started += it }): PortForwardHost =
        PortForwardHost(application, forwards, notifications, scope = scope, startService = start).also {
            it.register(owner)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }

    private fun eventually(condition: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < until) { "not within 5 seconds" }
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
    }

    @Test
    fun `a forward that starts starts the service once`() {
        host()
        val rig = ForwardRig(forwards)
        rig.forward()
        rig.forward()
        eventually { started.isNotEmpty() }
        Thread.sleep(100)
        assertEquals("one start while any runs", 1, started.size)
    }

    @Test
    fun `with notifications on a forward survives the background`() {
        host()
        ForwardRig(forwards).forward()
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        assertTrue(forwards.entries.value.single().running)
    }

    @Test
    fun `with notifications off every forward stops when the app leaves the screen`() {
        for (off in listOf(NotificationPermission.NOT_ASKED, NotificationPermission.DENIED, NotificationPermission.BLOCKED)) {
            notifications.state = off
            host()
            ForwardRig(forwards).forward()
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            eventually { forwards.entries.value.none { it.running } }
            assertTrue(forwards.entries.value.all { (it.state as PortForwardState.Stopped).reason == PortForwardStopReason.NOT_VISIBLE })
            forwards.entries.value.forEach { forwards.dismiss(it.id) }
        }
    }

    /**
     * The app is already away when the notification stops being able to show (the channel blocked in the system's
     * settings, notifications turned off). The service asks the host on every change and when Android says so; on the
     * screen nothing stops, since the tray shows the forwards and leaving the screen checks again.
     */
    @Test
    fun `a notification that can no longer show stops every forward in the background, not on the screen`() {
        val host = host()
        ForwardRig(forwards).forward()
        notifications.state = NotificationPermission.BLOCKED
        host.checkVisible()
        assertTrue("on the screen the tray shows it", forwards.entries.value.single().running)

        notifications.state = NotificationPermission.GRANTED
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        assertTrue(forwards.entries.value.single().running)
        notifications.state = NotificationPermission.BLOCKED
        host.checkVisible()
        assertEquals(PortForwardStopReason.NOT_VISIBLE, (forwards.entries.value.single().state as PortForwardState.Stopped).reason)
    }

    /** Android 14 lets the user swipe the notification away; in the background nothing shows the forward then. */
    @Test
    fun `a notification swiped away stops every forward in the background, not on the screen`() {
        val host = host()
        ForwardRig(forwards).forward()
        host.notificationDismissed()
        assertTrue("on the screen the service shows it again", forwards.entries.value.single().running)
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        host.notificationDismissed()
        assertEquals(PortForwardStopReason.NOT_VISIBLE, (forwards.entries.value.single().state as PortForwardState.Stopped).reason)
    }

    /** The codes are read from the first forward on, so the service's first notification has them. */
    @Test
    fun `the clusters' codes are read once a forward exists`() {
        val reads = MutableStateFlow(0)
        val codes = flow {
            reads.value++
            emit(mapOf(ClusterId("lab") to "LAB"))
        }
        val host = PortForwardHost(application, forwards, notifications, codes, scope) { }.also { it.register(owner) }
        Thread.sleep(100)
        assertEquals("nothing read before a forward: the database may still be locked", 0, reads.value)
        ForwardRig(forwards).forward()
        eventually { host.codes.value.isNotEmpty() }
        assertEquals(mapOf(ClusterId("lab") to "LAB"), host.codes.value)
    }

    @Test
    fun `a service Android refuses to start leaves no forward running`() {
        host { throw IllegalStateException("not in the foreground") }
        // Stopped while it connects or right after it listens, depending on which thread is first.
        ForwardRig(forwards).start()
        eventually { forwards.entries.value.none { it.running } }
        assertEquals(PortForwardStopReason.NOT_VISIBLE, (forwards.entries.value.single().state as PortForwardState.Stopped).reason)
    }
}

/** The platform's answer about notifications, as the tray and the host read it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AndroidNotificationAccessTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `before Android 13 notifications need no permission`() = runTest {
        assertEquals(NotificationPermission.GRANTED, AndroidNotificationAccess(application, sdkInt = 32).permission())
    }

    @Test
    fun `from Android 13 the permission is asked, and settings can still block it`() {
        val access = AndroidNotificationAccess(application)
        assertEquals(NotificationPermission.NOT_ASKED, access.permission())
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(NotificationPermission.GRANTED, access.permission())

        shadowOf(application.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        assertEquals(NotificationPermission.BLOCKED, access.permission())
    }

    /** What the service waits for: the user allowed the notification in Android's own dialog. */
    @Test
    fun `the answer to the question is told on`() = runTest(UnconfinedTestDispatcher()) {
        shadowOf(application).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java)
        val access = AndroidNotificationAccess(application).also { it.attach(controller.get()) }
        controller.setup()
        val told = mutableListOf<Unit>()
        backgroundScope.launch { access.granted.collect { told += it } }
        val request = backgroundScope.launch(Dispatchers.Main.immediate) { access.request() }
        ShadowLooper.idleMainLooper()
        assertTrue("nothing before the answer", told.isEmpty())
        val asked = shadowOf(controller.get()).lastRequestedPermission
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        controller.get().onRequestPermissionsResult(
            asked.requestCode,
            asked.requestedPermissions,
            intArrayOf(PackageManager.PERMISSION_GRANTED),
        )
        ShadowLooper.idleMainLooper()
        assertTrue(request.isCompleted)
        assertEquals(1, told.size)
    }

    @Test
    fun `a blocked channel blocks the forwards' notification`() {
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ForwardNotifications.createChannel(application)
        val manager = application.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(ForwardNotifications.CHANNEL)
        channel.importance = NotificationManager.IMPORTANCE_NONE
        manager.createNotificationChannel(channel)
        // The user's choice in the system's settings; Robolectric's manager stores the channel as handed.
        assertEquals(NotificationPermission.BLOCKED, AndroidNotificationAccess(application).permission())
    }

    @Test
    fun `dont ask again is the rationale gone after a denial`() {
        assertEquals(NotificationPermission.NOT_ASKED, notificationPermission(rationale = false, deniedBefore = false))
        assertEquals(NotificationPermission.DENIED, notificationPermission(rationale = true, deniedBefore = false))
        assertEquals(NotificationPermission.DENIED_PERMANENTLY, notificationPermission(rationale = false, deniedBefore = true))
    }

    @Test
    fun `a notification line escapes and cuts what the cluster named`() {
        assertEquals("api‹U+202E›-1", ForwardNotificationText.safe("api‮-1"))
        assertEquals("a".repeat(ForwardNotificationText.MAX_NAME) + "…", ForwardNotificationText.safe("a".repeat(200)))
        assertEquals("shop", ForwardNotificationText.safe("shop"))
    }
}
