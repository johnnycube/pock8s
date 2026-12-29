package io.github.johnnycube.pock8s.app.clusters

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityManager.AppTask
import android.app.ActivityManager.RecentTaskInfo
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BadParcelableException
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.MainActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAppTask
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The exported entry through which another app asks pock8s to open a cluster (spec, "Open from another app"): what
 * Android routes to it, what it reads of an intent, and that it answers every intent the same way. The contract's names
 * are poctos's `AndroidPock8sApp` constants; its `Pock8sBridgeTest` pins what it sends.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = RecordingOpenClusterApplication::class)
class OpenClusterTest {
    private val context = ApplicationProvider.getApplicationContext<RecordingOpenClusterApplication>()
    private val component = ComponentName(context, OpenClusterActivity::class.java)

    private fun request(vararg servers: String?): Intent =
        Intent(ACTION).setPackage(context.packageName).putExtra(EXTRA, arrayOf(*servers))

    private fun resolves(intent: Intent): Boolean =
        context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.name == component.className }

    private fun open(intent: Intent, saved: Bundle? = null): Activity =
        Robolectric.buildActivity(OpenClusterActivity::class.java, intent.setComponent(component)).create(saved).get()

    @Test
    fun `the names are the contract's`() {
        assertEquals("io.github.johnnycube.pock8s.action.OPEN_CLUSTER", OpenClusterActivity.ACTION_OPEN_CLUSTER)
        assertEquals("io.github.johnnycube.pock8s.extra.SERVERS", OpenClusterActivity.EXTRA_SERVERS)
        assertEquals("io.github.johnnycube.pock8s.app.clusters.OpenClusterActivity", component.className)
    }

    @Test
    fun `android routes the action and nothing a web page can send`() {
        // What poctos sends: the package and the action, no class; startActivity adds DEFAULT.
        assertTrue(resolves(request("https://k8s.example:6443")))
        assertTrue(resolves(Intent(ACTION).setPackage(context.packageName)))
        assertFalse(resolves(Intent(ACTION).addCategory(Intent.CATEGORY_BROWSABLE)), "no BROWSABLE: no link reaches it")
        assertFalse(resolves(Intent(ACTION, Uri.parse("https://k8s.example:6443"))), "no data")
        assertFalse(resolves(Intent(Intent.ACTION_VIEW, Uri.parse("https://k8s.example:6443"))))
        assertFalse(resolves(Intent(Intent.ACTION_MAIN)))
    }

    @Test
    fun `the entry is exported without a permission, in no task of another app, and leaves no trace`() {
        val info: ActivityInfo = context.packageManager.getActivityInfo(component, 0)
        assertTrue(info.exported)
        assertNull(info.permission, "no permission: it can do no more than the launcher")
        assertTrue(info.taskAffinity.isNullOrEmpty(), "empty task affinity")
        assertTrue(info.flags and ActivityInfo.FLAG_NO_HISTORY != 0, "noHistory")
        assertTrue(info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0, "excludeFromRecents")
        assertEquals(android.R.style.Theme_Translucent_NoTitleBar, info.themeResource)
        val filter = shadowOf(context.packageManager).getIntentFiltersForActivity(component).single()
        assertEquals(listOf(ACTION), (0 until filter.countActions()).map(filter::getAction))
        assertEquals(listOf(Intent.CATEGORY_DEFAULT), (0 until filter.countCategories()).map(filter::getCategory))
        assertEquals(0, filter.countDataSchemes() + filter.countDataAuthorities() + filter.countDataPaths() + filter.countDataTypes())
    }

    @Test
    fun `only the string array of the servers is read, at most eight entries`() {
        assertEquals(listOf("https://k8s.example:6443"), OpenClusterIntents.servers(request("https://k8s.example:6443")))
        assertEquals(listOf(null, "x", null), OpenClusterIntents.servers(request(null, "x", null)), "nulls are the domain's to skip")
        val nine = (1..9).map { "https://c$it.example" }.toTypedArray()
        assertEquals(nine.take(8), OpenClusterIntents.servers(request(*nine)))
        assertEquals(256, OpenClusterIntents.servers(request("x".repeat(256))).single()?.length, "the length is the domain's check")
    }

    @Test
    fun `another action, no extra or another type is no request`() {
        val server = "https://k8s.example:6443"
        val none = listOf(
            null,
            Intent(),
            Intent(ACTION),
            Intent(Intent.ACTION_VIEW).putExtra(EXTRA, arrayOf(server)),
            Intent().putExtra(EXTRA, arrayOf(server)),
            Intent(ACTION).putExtra(EXTRA, server),
            Intent(ACTION).putExtra(EXTRA, arrayListOf(server)),
            Intent(ACTION).putExtra(EXTRA, intArrayOf(1, 2)),
            Intent(ACTION).putExtra(EXTRA, arrayOf<CharSequence>(server)),
            Intent(ACTION).putExtra(EXTRA, arrayOf<Parcelable>(Bundle())),
            Intent(ACTION).putExtra(EXTRA, Bundle().apply { putString("server", server) }),
            Intent(ACTION).putExtra("servers", arrayOf(server)),
            Intent(ACTION, Uri.parse(server)),
        )
        for (intent in none) {
            assertEquals(emptyList(), OpenClusterIntents.servers(intent), "$intent")
        }
    }

    @Test
    fun `a parcel that does not unparcel is no request and no crash`() {
        val broken = object : Intent(ACTION) {
            override fun getExtras(): Bundle? = throw BadParcelableException("hostile")
        }
        assertEquals(emptyList(), OpenClusterIntents.servers(broken))

        // A real round trip through a Parcel, with a value whose class cannot be read back.
        val parcel = Parcel.obtain()
        try {
            Intent(ACTION).putExtra(EXTRA, arrayOf("https://k8s.example")).putExtra("bomb", Bomb()).writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val received = Intent.CREATOR.createFromParcel(parcel)
            assertEquals(emptyList(), OpenClusterIntents.servers(received))
            // Activity.startActivity reads the activity's own intent: the entry must drop it before it starts the app.
            val activity = open(received)
            assertTrue(activity.isFinishing)
            assertEquals(MainActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun `a huge array is read no further than its eighth entry`() {
        val huge = Array(100_000) { "x".repeat(10) }
        huge[0] = "y".repeat(100_000)
        val read = OpenClusterIntents.servers(request(*huge))
        assertEquals(8, read.size)
    }

    @Test
    fun `every intent ends the same way, with no result and the app started as its icon does`() {
        context.received.clear()
        val intents = listOf(
            request("https://k8s.example:6443"),
            request("http://k8s.example", "https://user@k8s.example"),
            request(*(1..9).map { "https://c$it.example" }.toTypedArray()),
            Intent(ACTION).putExtra(EXTRA, "https://k8s.example:6443"),
            Intent(ACTION),
            Intent(),
            object : Intent(ACTION) {
                override fun getExtras(): Bundle? = throw BadParcelableException("hostile")
            },
        )
        for (intent in intents) {
            val activity = open(intent)
            val shadow = shadowOf(activity)
            assertTrue(activity.isFinishing, "$intent")
            assertEquals(Activity.RESULT_CANCELED, shadow.resultCode, "no result is ever set")
            assertNull(shadow.resultIntent, "nothing goes back to the caller")
            val started = shadow.nextStartedActivity
            assertEquals(MainActivity::class.java.name, started.component?.className)
            assertEquals(Intent.ACTION_MAIN, started.action)
            assertEquals(setOf(Intent.CATEGORY_LAUNCHER), started.categories)
            assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, started.flags, "the launcher's start: no CLEAR_TOP closes a login's tab")
            assertNull(started.extras, "nothing of the request goes on")
            assertNull(started.data)
            assertNull(shadow.nextStartedActivity, "one start only")
        }
        assertEquals(
            listOf(
                listOf("https://k8s.example:6443"),
                listOf("http://k8s.example", "https://user@k8s.example"),
                (1..8).map { "https://c$it.example" },
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
            ),
            context.received,
        )
    }

    /**
     * Regression: only the launcher's intent finds a task that the launcher started. For any other, Android put a second
     * MainActivity over the one that had taken the request, and its question stayed underneath.
     */
    @Test
    fun `a task of the app comes to the front as it is, whatever started it`() {
        fun task(of: Class<*>, action: String?): AppTask = ShadowAppTask.newInstance().also { task ->
            shadowOf(task).setTaskInfo(RecentTaskInfo().apply { baseIntent = Intent(action).setComponent(ComponentName(context, of)) })
        }
        for (action in listOf(null, Intent.ACTION_MAIN)) {
            val own = task(OpenClusterActivity::class.java, ACTION)
            val app = task(MainActivity::class.java, action)
            shadowOf(context.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(own, app))
            context.received.clear()
            val activity = open(request("https://k8s.example:6443"))
            assertTrue(shadowOf(app).hasMovedToFront(), "$action")
            assertFalse(shadowOf(own).hasMovedToFront(), "not the entry's own task")
            assertNull(shadowOf(activity).nextStartedActivity, "no second MainActivity")
            assertTrue(activity.isFinishing)
            assertEquals(1, context.received.size)
        }
    }

    @Test
    fun `a restored instance hands nothing in again`() {
        context.received.clear()
        val activity = open(request("https://k8s.example:6443"), saved = Bundle())
        assertTrue(activity.isFinishing)
        assertEquals(emptyList(), context.received)
    }

    /** A value whose class reads back as a failure: another app's Parcel can hold anything. */
    class Bomb : Parcelable {
        override fun describeContents(): Int = 0

        override fun writeToParcel(dest: Parcel, flags: Int) = dest.writeInt(1)

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<Bomb> = object : Parcelable.Creator<Bomb> {
                override fun createFromParcel(source: Parcel): Bomb = throw IllegalStateException("hostile")

                override fun newArray(size: Int): Array<Bomb?> = arrayOfNulls(size)
            }
        }
    }

    private companion object {
        const val ACTION = OpenClusterActivity.ACTION_OPEN_CLUSTER
        const val EXTRA = OpenClusterActivity.EXTRA_SERVERS
    }
}

/** Plays the application: records what the entry hands in. */
class RecordingOpenClusterApplication :
    Application(),
    OpenClusterReceiver {
    val received = mutableListOf<List<String?>>()

    override fun receiveOpenCluster(servers: List<String?>) {
        received += servers
    }
}

/** A plain Application: the entry must cope without the app's graph and its receiver. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class OpenClusterWithoutReceiverTest {
    @Test
    fun `it still only opens the app`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(OpenClusterActivity.ACTION_OPEN_CLUSTER)
            .putExtra(OpenClusterActivity.EXTRA_SERVERS, arrayOf("https://k8s.example"))
            .setComponent(ComponentName(context, OpenClusterActivity::class.java))
        val activity = Robolectric.buildActivity(OpenClusterActivity::class.java, intent).create().get()
        assertTrue(activity.isFinishing)
        assertEquals(MainActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
    }
}
