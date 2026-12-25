package io.github.johnnycube.pock8s.app.platform

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.port.NotificationAccess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

/**
 * Whether the notification of running port-forwards can show (`POST_NOTIFICATIONS`, a runtime permission from Android
 * 13), asked once after the first forward that listens and again from the activity tray.
 *
 * Without it Android still runs the foreground service but shows its notification only in the task manager, so nothing
 * on screen would say that a pod is reachable from the device: the app stops every forward when it leaves the screen
 * instead (`PortForwardHost`). Notifications the user turned off in the system's settings, for the app or the
 * forwards' channel, count the same ([NotificationPermission.BLOCKED]).
 *
 * "Don't ask again" is read as for the local network permission (`AndroidLocalNetworkAccess`): a rationale seen once,
 * remembered in private preferences, and gone after that means denied for good.
 */
class AndroidNotificationAccess(
    private val application: Application,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) : NotificationAccess {
    private val preferences = application.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private var activity: WeakReference<ComponentActivity>? = null
    private var requestPermission: ActivityResultLauncher<String>? = null
    private var pending: CompletableDeferred<Unit>? = null

    private val allowed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Each time the user has just allowed the notification. Android dropped the one posted before, so it is posted again. */
    val granted: Flow<Unit> = allowed.asSharedFlow()

    /** Call from the activity's `onCreate`, before it is started. */
    fun attach(activity: ComponentActivity) {
        this.activity = WeakReference(activity)
        requestPermission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { pending?.complete(Unit) }
    }

    private val runtime: Boolean get() = sdkInt >= ANDROID_13

    override fun permission(): NotificationPermission {
        val granted = !runtime || application.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
        if (granted) return if (enabled()) NotificationPermission.GRANTED else NotificationPermission.BLOCKED
        val rationale = activity?.get()?.takeUnless { it.isDestroyed }?.shouldShowRequestPermissionRationale(PERMISSION) == true
        if (rationale) preferences.edit().putBoolean(DENIED_ONCE, true).apply()
        return notificationPermission(rationale = rationale, deniedBefore = preferences.getBoolean(DENIED_ONCE, false))
    }

    /** The app's notifications and the forwards' channel are on in the system's settings. */
    private fun enabled(): Boolean {
        val manager = application.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        val channel = manager.getNotificationChannel(ForwardNotifications.CHANNEL) ?: return true
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    override suspend fun request(): NotificationPermission = withContext(Dispatchers.Main.immediate) {
        val launcher = requestPermission
        if (!runtime || launcher == null) return@withContext permission()
        val answered = CompletableDeferred<Unit>()
        pending?.cancel()
        pending = answered
        launcher.launch(PERMISSION)
        answered.await()
        tellGranted()
    }

    private fun tellGranted(): NotificationPermission = permission().also {
        if (it == NotificationPermission.GRANTED) {
            allowed.tryEmit(Unit)
        }
    }

    /** The app's notification settings; returns once the app is back in the foreground. */
    override suspend fun openSettings(): NotificationPermission = withContext(Dispatchers.Main.immediate) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, application.packageName)
        val host = activity?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
        if (host == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        suspendCancellableCoroutine { continuation ->
            var left = false
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) left = true
                if (event == Lifecycle.Event.ON_START && left && continuation.isActive) continuation.resume(Unit)
            }
            lifecycle.addObserver(observer)
            continuation.invokeOnCancellation { application.mainExecutor.execute { lifecycle.removeObserver(observer) } }
            try {
                (host ?: application).startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                if (continuation.isActive) continuation.resume(Unit)
            }
        }
        tellGranted()
    }

    companion object {
        const val PERMISSION: String = Manifest.permission.POST_NOTIFICATIONS

        /** API level of Android 13, which made posting notifications a runtime permission. */
        const val ANDROID_13: Int = 33

        private const val PREFERENCES = "notifications"
        private const val DENIED_ONCE = "denied_once"
    }
}

/** Not granted: before any denial the app asks; after one it asks again; after the final one only settings help. */
internal fun notificationPermission(rationale: Boolean, deniedBefore: Boolean): NotificationPermission = when {
    rationale -> NotificationPermission.DENIED
    deniedBefore -> NotificationPermission.DENIED_PERMANENTLY
    else -> NotificationPermission.NOT_ASKED
}
