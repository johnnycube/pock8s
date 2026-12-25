package io.github.johnnycube.pock8s.app.platform

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.Pock8sApplication
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.testing.FakeNotificationAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * The foreground service of running forwards: how the manifest declares it, the notification it shows, and its Stop.
 * The forwards come from the app's own registry through the real gate, with a fake port.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PortForwardServiceTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val app get() = application as Pock8sApplication
    private val forwards get() = app.graph.portForwards
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val notifications = FakeNotificationAccess()
    private val screen = object : LifecycleOwner {
        override val lifecycle: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
    }

    /**
     * The service asks the app's host about the screen, the notifications and the codes; this one is the test's: in the
     * background unless [onScreen], notifications allowed, and the lab cluster's code known once a forward exists.
     */
    private fun host(onScreen: Boolean = false): PortForwardHost {
        val host = PortForwardHost(application, forwards, notifications, flowOf(mapOf(ClusterId("lab") to "LAB")), scope) { }
        host.register(screen)
        screen.lifecycle.currentState = if (onScreen) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
        app.forwardHost = host
        return host
    }

    @After
    fun stopEverything() {
        forwards.stopAll(PortForwardStopReason.USER)
        forwards.entries.value.forEach { forwards.dismiss(it.id) }
        scope.cancel()
    }

    private fun lines(notification: Notification): List<String> =
        notification.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).orEmpty().map { it.toString() }

    @Test
    fun `the service is not exported, is special use, and says what for`() {
        val info = application.packageManager.getServiceInfo(
            ComponentName(application, PortForwardService::class.java),
            PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
        )
        assertFalse("no other app may start or bind it", info.exported)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, info.foregroundServiceType)
        val requested = application.packageManager.getPackageInfo(
            application.packageName,
            PackageManager.GET_PERMISSIONS,
        ).requestedPermissions.orEmpty()
        assertTrue(Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE in requested)
        assertTrue(Manifest.permission.POST_NOTIFICATIONS in requested)
    }

    @Test
    fun `a running forward is in the foreground with its notification, and Stop ends every forward`() {
        val host = host()
        val rig = ForwardRig(forwards)
        // A name a hostile kubeconfig or cluster could carry: a right-to-left override and a line break.
        rig.forward(ObjectRef(GroupKind.POD, "shop", "api‮-1\nfake"))
        rig.forward()
        eventually { host.codes.value.isNotEmpty() }
        val controller = Robolectric.buildService(PortForwardService::class.java).create()
        val service = controller.startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()

        val notification: Notification = shadowOf(service).lastForegroundNotification
        assertNotNull("in the foreground", notification)
        assertEquals(ForwardNotifications.ID, shadowOf(service).lastForegroundNotificationId)
        assertEquals(ForwardNotifications.CHANNEL, notification.channelId)
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        val lines = lines(notification)
        assertEquals(2, lines.size)
        assertTrue(lines.toString(), lines.any { "api‹U+202E›-1‹U+000A›fake" in it && "8080 → 127.0.0.1:41000" in it })
        // Android cuts a line at its end, so both ports come before the names.
        assertTrue(lines.toString(), lines.any { it.startsWith("8080 → 127.0.0.1:41000 · ") })
        // The first notification already names the cluster by its code.
        assertTrue(lines.toString(), lines.all { " · LAB shop/" in it })
        assertEquals("Stop all", notification.actions.single().title.toString())
        val channel = application.getSystemService(NotificationManager::class.java).getNotificationChannel(ForwardNotifications.CHANNEL)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)

        controller.withIntent(
            Intent(application, PortForwardService::class.java).setAction(PortForwardService.ACTION_STOP_ALL),
        ).startCommand(0, 2)
        eventually { shadowOf(service).isStoppedBySelf }
        assertTrue(forwards.entries.value.all { (it.state as? PortForwardState.Stopped)?.reason == PortForwardStopReason.USER })
        // Stop takes the notification away instead of drawing it for no forward, which `build` refuses.
        val manager = application.getSystemService(NotificationManager::class.java)
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
        assertTrue(runCatching { ForwardNotifications.build(application, emptyList(), emptyMap(), 0L) }.isFailure)
    }

    /** A cluster whose code is not read yet is left out of the line, never named by its internal id. */
    @Test
    fun `without the code a line names no cluster`() {
        val host = PortForwardHost(application, forwards, notifications, emptyFlow(), scope) { }.also { it.register(screen) }
        app.forwardHost = host
        ForwardRig(forwards).forward()
        val service = Robolectric.buildService(PortForwardService::class.java).create().startCommand(0, 1).get()
        val line = lines(shadowOf(service).lastForegroundNotification).single()
        assertTrue(line, line.startsWith("8080 → ") && line.endsWith(" · shop/api-1"))
    }

    /**
     * The first forward starts before the user has answered Android's question. Android drops the notification that was
     * posted without the permission, so the answer posts it again: Stop is at hand outside the app from then on.
     */
    @Test
    fun `the notification shows as soon as the permission is given`() {
        val granted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val host = PortForwardHost(application, forwards, notifications, emptyFlow(), scope, granted) { }.also { it.register(screen) }
        screen.lifecycle.currentState = Lifecycle.State.RESUMED
        app.forwardHost = host
        ForwardRig(forwards).forward()
        Robolectric.buildService(PortForwardService::class.java).create().startCommand(0, 1)
        ShadowLooper.idleMainLooper()
        val manager = application.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        assertTrue("dropped by Android", shadowOf(manager).allNotifications.isEmpty())

        granted.tryEmit(Unit)
        eventually { shadowOf(manager).allNotifications.isNotEmpty() }
        assertEquals("Stop", shadowOf(manager).allNotifications.single().actions.single().title.toString())
    }

    /** Unblocked in the system's settings, the notification comes back as well. */
    @Test
    fun `notifications allowed again in the settings bring the notification back`() {
        host(onScreen = true)
        ForwardRig(forwards).forward()
        Robolectric.buildService(PortForwardService::class.java).create().startCommand(0, 1)
        ShadowLooper.idleMainLooper()
        val manager = application.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        application.sendBroadcast(Intent(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED))
        eventually { shadowOf(manager).allNotifications.isNotEmpty() }
    }

    /** On the lock screen only the count shows: no cluster, namespace, pod or port. */
    @Test
    fun `the lock screen sees the count, not the names`() {
        host()
        ForwardRig(forwards).forward()
        val service = Robolectric.buildService(PortForwardService::class.java).create().startCommand(0, 1).get()
        val notification: Notification = shadowOf(service).lastForegroundNotification
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        val public = notification.publicVersion
        assertEquals("Port-forward running", public.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(null, public.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES))
        assertEquals(null, public.extras.getCharSequence(Notification.EXTRA_TEXT))
    }

    /** Swiped away in the background, the notification no longer tells anyone; every forward stops. */
    @Test
    fun `a swipe in the background stops every forward, on the screen it shows the notification again`() {
        host(onScreen = true)
        ForwardRig(forwards).forward()
        val controller = Robolectric.buildService(PortForwardService::class.java).create()
        val service = controller.startCommand(0, 1).get()
        val dismissed = (shadowOf(service).lastForegroundNotification as Notification).deleteIntent
        assertTrue(shadowOf(dismissed).isImmutable)
        assertEquals(ComponentName(application, PortForwardService::class.java), shadowOf(dismissed).savedIntent.component)

        controller.withIntent(shadowOf(dismissed).savedIntent).startCommand(0, 2)
        assertTrue("on the screen: shown again", forwards.entries.value.single().running)
        assertFalse(shadowOf(service).isStoppedBySelf)

        screen.lifecycle.currentState = Lifecycle.State.CREATED
        controller.withIntent(shadowOf(dismissed).savedIntent).startCommand(0, 3)
        eventually { shadowOf(service).isStoppedBySelf }
        assertEquals(PortForwardStopReason.NOT_VISIBLE, (forwards.entries.value.single().state as PortForwardState.Stopped).reason)
    }

    /** Android says the app's notifications were blocked while it is away; the service checks at once. */
    @Test
    fun `notifications blocked in the background stop every forward`() {
        host()
        ForwardRig(forwards).forward()
        val service = Robolectric.buildService(PortForwardService::class.java).create().startCommand(0, 1).get()
        ShadowLooper.idleMainLooper()
        assertTrue(forwards.entries.value.single().running)
        notifications.state = NotificationPermission.BLOCKED
        application.sendBroadcast(Intent(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED))
        eventually { shadowOf(service).isStoppedBySelf }
        assertEquals(PortForwardStopReason.NOT_VISIBLE, (forwards.entries.value.single().state as PortForwardState.Stopped).reason)
    }

    /** The registry runs its forwards off the main thread; the service hears of them on the main looper. */
    private fun eventually(condition: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < until) { "not within 5 seconds" }
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
    }

    @Test
    fun `the notification's Stop is an immutable intent for this service only`() {
        host()
        ForwardRig(forwards).forward()
        val service = Robolectric.buildService(PortForwardService::class.java).create().startCommand(0, 1).get()
        val stop = (shadowOf(service).lastForegroundNotification as Notification).actions.single().actionIntent
        val shadow = shadowOf(stop)
        assertTrue(shadow.isServiceIntent)
        assertTrue(shadow.isImmutable)
        assertEquals(ComponentName(application, PortForwardService::class.java), shadow.savedIntent.component)
    }
}
