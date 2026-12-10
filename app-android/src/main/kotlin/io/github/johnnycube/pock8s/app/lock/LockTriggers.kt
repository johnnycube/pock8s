package io.github.johnnycube.pock8s.app.lock

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

/**
 * Feeds the platform's lock events into [LockSignals]: the process going to the background and coming back
 * (`ProcessLifecycleOwner`, which ignores configuration changes), the screen turning off, and a device that is locked
 * when the app comes back (for example locked remotely while the screen stayed on). Registered once from
 * `Application.onCreate`.
 */
class LockTriggers(private val context: Context, private val signals: LockSignals) : DefaultLifecycleObserver {
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // No wait for a refresh in flight: the device may suspend right after the screen went off (M2-8).
            if (intent.action == Intent.ACTION_SCREEN_OFF) signals.lockNow(waitForRefreshes = false)
        }
    }

    fun register(lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get()) {
        lifecycleOwner.lifecycle.addObserver(this)
        // A protected system broadcast: no other app can send it, so the receiver needs no export.
        context.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
    }

    override fun onStart(owner: LifecycleOwner) {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        if (keyguard?.isDeviceLocked == true) signals.lockNow(waitForRefreshes = false) else signals.onForeground()
    }

    override fun onStop(owner: LifecycleOwner) {
        signals.onBackground()
    }
}

/** The screen is on and the device's own lock screen is not showing: a prompt now is one the user sees. */
fun screenOnAndDeviceUnlocked(context: Context): Boolean {
    val power = context.getSystemService(PowerManager::class.java)
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    return power?.isInteractive != false && keyguard?.isKeyguardLocked != true
}
