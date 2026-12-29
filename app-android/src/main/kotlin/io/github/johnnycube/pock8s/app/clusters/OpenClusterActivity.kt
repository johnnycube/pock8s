package io.github.johnnycube.pock8s.app.clusters

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import io.github.johnnycube.pock8s.app.MainActivity
import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest

/**
 * The entry through which another app asks pock8s to open a cluster by the address of its Kubernetes API server (spec,
 * "Open from another app"; the sender poctos's spec, "Open in pock8s", holds the contract). Exported without a
 * permission, so any app on the phone can start it with anything in the intent.
 *
 * It reads one thing, the string array [EXTRA_SERVERS] of an [ACTION_OPEN_CLUSTER] intent ([OpenClusterIntents]), hands
 * it to the application, which keeps it in memory for the shell to match after the unlock, and brings pock8s to the
 * front as it was, or starts it as its icon does. Then it finishes. It is the same path for every intent, a valid one, a
 * hostile one and none: it sets no result, shows nothing, logs nothing, and never reads the caller (`getReferrer`), so the
 * caller cannot tell whether pock8s knows a cluster or is locked.
 */
class OpenClusterActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A restored instance handed its request in already, and it would be older than its minute by then anyway.
        if (savedInstanceState == null) {
            (application as? OpenClusterReceiver)?.receiveOpenCluster(OpenClusterIntents.servers(intent))
        }
        // Nothing of the caller's intent stays: Activity.startActivity reads extras of the activity's own intent (autofill's
        // restore keys), and a Parcel made not to unparcel would throw there, outside the catch above.
        intent = Intent()
        // The app's task as it is, with a login's tab or the scanner still on top. Only without one the launcher's own intent
        // starts the app: for a task that began with any other intent Android puts a second MainActivity on top of the first,
        // which had taken the request and showed its question underneath. CLEAR_TOP would let any app close the browser tab of
        // a login.
        val start = Intent.makeMainActivity(ComponentName(this, MainActivity::class.java))
        if (!bringToFront(start)) startActivity(start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    /** The task that began with [start]'s activity. False when there is none, also none of a process that is gone. */
    private fun bringToFront(start: Intent): Boolean = try {
        val activities = getSystemService(ActivityManager::class.java)
        val task = activities.appTasks.firstOrNull { it.taskInfo?.baseIntent?.component == start.component }
        task?.moveToFront()
        task != null
    } catch (_: IllegalArgumentException) {
        // The task went between the two calls.
        false
    }

    companion object {
        /** The names of the contract; poctos's `AndroidPock8sApp` sends them. */
        const val ACTION_OPEN_CLUSTER: String = "io.github.johnnycube.pock8s.action.OPEN_CLUSTER"
        const val EXTRA_SERVERS: String = "io.github.johnnycube.pock8s.extra.SERVERS"
    }
}

/** Where [OpenClusterActivity] hands what it read: the application, which keeps it for the shell. */
interface OpenClusterReceiver {
    /** The entries as sent, at most eight, unchecked; null entries where the array held one. Never throws. */
    fun receiveOpenCluster(servers: List<String?>)
}

/** What [OpenClusterActivity] takes from an intent: the servers of an `OPEN_CLUSTER` intent, and nothing else. */
internal object OpenClusterIntents {
    /**
     * The first [OpenClusterRequest.MAX_SERVERS] entries of the [OpenClusterActivity.EXTRA_SERVERS] string array; empty for
     * another action, a missing extra, another type, and for extras that do not unparcel. Never throws for any intent.
     */
    fun servers(intent: Intent?): List<String?> = try {
        if (intent?.action != OpenClusterActivity.ACTION_OPEN_CLUSTER) {
            emptyList()
        } else {
            // A copy of the extras that builds no object of any class, so nothing of another app's runs here; Bundle.get does
            // not log a wrong type, as the typed getters do with the key and the class.
            @Suppress("DEPRECATION")
            val value = intent.extras?.refusingEveryClass()?.get(OpenClusterActivity.EXTRA_SERVERS)
            val array = value as? Array<*>
            if (array == null || !array.isArrayOf<String>()) {
                emptyList()
            } else {
                array.take(OpenClusterRequest.MAX_SERVERS).map { it as? String }
            }
        }
    } catch (_: RuntimeException) {
        // A Parcel another app made so it does not unparcel (an unknown class, a broken length), and any value of a class,
        // which refusingEveryClass refuses to build, is no request.
        emptyList()
    }
}
