package io.github.johnnycube.pock8s.app.platform

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import io.github.johnnycube.pock8s.app.Pock8sApplication
import io.github.johnnycube.pock8s.domain.forward.PortForwardEntry
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps the process in the foreground while port-forwards run, so Android does not stop it once the app leaves the
 * screen, and shows the forwards' notification with Stop. It holds no forward itself: they live in the app's registry
 * (`PortForwards`), and this service shows what the registry runs and ends itself when nothing runs any more.
 *
 * Foreground service type `specialUse` (Android 14+), with the subtype in the manifest: a local listener for another
 * app on the device fits none of the defined types (`dataSync` is a transfer that finishes, `connectedDevice` needs a
 * Bluetooth, USB or network device permission, `remoteMessaging` and `mediaPlayback` do not apply).
 *
 * Not exported: only this app starts it, by an explicit intent from `PortForwardHost`, or through the notification's
 * immutable pending intents (Stop, and the swipe that removes it), which are also this app's. Its receiver hears only
 * the system's broadcasts about blocked notifications and is not exported either.
 */
class PortForwardService : Service() {
    private val scope: CoroutineScope = MainScope()
    private var follow: Job? = null
    private var promoted = false
    private val host: PortForwardHost get() = (application as Pock8sApplication).forwardHost

    /**
     * Android says the app's notifications or the forwards' channel were blocked or unblocked: check again at once, and post
     * the notification again, which Android drops while it is blocked.
     */
    private val blocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            host.checkVisible()
            post(running(), host.codes.value)
        }
    }

    private fun running(): List<PortForwardEntry> = (application as Pock8sApplication).graph.portForwards.entries.value
        .filter { it.running }

    override fun onCreate() {
        super.onCreate()
        ForwardNotifications.createChannel(this)
        val filter = IntentFilter().apply {
            addAction(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
            addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED)
        }
        // System broadcasts only; not exported where Android can say so, so no other app can send it a fake one.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(blocked, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(blocked, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val forwards = (application as Pock8sApplication).graph.portForwards
        when (intent?.action) {
            ACTION_STOP_ALL -> forwards.stopAll(PortForwardStopReason.USER)
            ACTION_DISMISSED -> host.notificationDismissed()
        }
        val running = running()
        if (running.isEmpty()) {
            // A service started in the foreground must call startForeground even when it ends at once; it never shows
            // "0 port-forwards running": Stop removes the notification instead of redrawing it.
            if (!promoted) promote(ForwardNotifications.stopping(this))
            end()
            return START_NOT_STICKY
        }
        // Promptly, with the clusters' codes the host already read: a service started in the foreground must call
        // startForeground within seconds. After a swipe on the screen this shows the notification again.
        promote(ForwardNotifications.build(this, running, host.codes.value, System.currentTimeMillis()))
        if (follow == null) {
            follow = scope.launch {
                combine(forwards.entries, host.codes) { entries, codes -> entries.filter { it.running } to codes }.collect { (now, codes) ->
                    // Each change is a chance to see that the notification can no longer show.
                    host.checkVisible()
                    if (now.isEmpty()) {
                        end()
                    } else {
                        post(now, codes)
                    }
                }
            }
            // The first forward starts before the user has answered Android's question about the notification.
            scope.launch { host.granted.collect { post(running(), host.codes.value) } }
        }
        // A process that died took every forward with it: nothing to restart.
        return START_NOT_STICKY
    }

    private fun post(running: List<PortForwardEntry>, codes: Map<ClusterId, String>) {
        if (running.isEmpty()) return
        val notification = ForwardNotifications.build(this, running, codes, System.currentTimeMillis())
        getSystemService(NotificationManager::class.java)?.notify(ForwardNotifications.ID, notification)
    }

    private fun promote(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(ForwardNotifications.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ForwardNotifications.ID, notification)
        }
        promoted = true
    }

    private fun end() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        unregisterReceiver(blocked)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** The notification's Stop: every forward, as the tray's Stop does for one. */
        const val ACTION_STOP_ALL: String = "io.github.johnnycube.pock8s.action.STOP_FORWARDS"

        /** The notification's delete intent: the user swiped it away. */
        const val ACTION_DISMISSED: String = "io.github.johnnycube.pock8s.action.FORWARDS_DISMISSED"
    }
}
