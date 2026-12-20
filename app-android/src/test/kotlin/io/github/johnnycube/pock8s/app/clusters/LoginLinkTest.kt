package io.github.johnnycube.pock8s.app.clusters

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.MainActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The exported login link activity (M2-4): which URLs Android routes to it, what it takes from an intent, and that an
 * intent no login waits for is ignored. Whether a URL completes a login is the gateway's test (`OidcLoginTest`, a forged
 * app link logs nobody in) and the library's (`AppLinkRedirectsTest`).
 */
@RunWith(RobolectricTestRunner::class)
// A plain Application: the activity must cope without the app's graph, and no Keystore is needed.
@Config(sdk = [30], application = Application::class)
class LoginLinkTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val activity = ComponentName(context, LoginLinkActivity::class.java)

    private fun browsable(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)

    private fun routesToTheApp(url: String): Boolean =
        context.packageManager.queryIntentActivities(browsable(url), PackageManager.MATCH_ALL).any {
            it.activityInfo.name ==
                activity.className
        }

    @Test
    fun `android routes exactly the callback address of the pock8s site to the activity`() {
        assertTrue(routesToTheApp("https://pock8s.johanneskueber.com/oidc/callback?code=c&state=s"))
        assertTrue(routesToTheApp("https://pock8s.johanneskueber.com/oidc/callback"))
        for (url in listOf(
            "http://pock8s.johanneskueber.com/oidc/callback?code=c&state=s",
            "https://pock8s.johanneskueber.com/oidc/callback/x",
            "https://pock8s.johanneskueber.com/oidc",
            "https://pock8s.johanneskueber.com/",
            "https://johanneskueber.com/oidc/callback",
            "https://evil.example/oidc/callback",
            "pock8s://oidc/callback",
        )) {
            assertFalse(routesToTheApp(url), url)
        }
    }

    @Test
    fun `the filter is a verified app link with one scheme, host and path`() {
        val filter = shadowOf(context.packageManager).getIntentFiltersForActivity(activity).single()
        // Hidden API on the device; the shadow keeps what the manifest declares.
        assertTrue(IntentFilter::class.java.getMethod("getAutoVerify").invoke(filter) as Boolean, "autoVerify")
        assertEquals(listOf(Intent.ACTION_VIEW), (0 until filter.countActions()).map(filter::getAction))
        assertEquals(listOf("https"), (0 until filter.countDataSchemes()).map(filter::getDataScheme))
        assertEquals(listOf("pock8s.johanneskueber.com"), (0 until filter.countDataAuthorities()).map { filter.getDataAuthority(it).host })
        assertEquals(listOf("/oidc/callback"), (0 until filter.countDataPaths()).map { filter.getDataPath(it).path })
    }

    @Test
    fun `only the URL of a VIEW intent is handed on`() {
        val handed = mutableListOf<String>()
        val handoff = LoginLinkHandoff {
            handed += it
            true
        }
        val url = "https://pock8s.johanneskueber.com/oidc/callback?code=c&state=s"

        assertTrue(handoff.handOff(Intent(Intent.ACTION_VIEW, Uri.parse(url))))
        assertFalse(handoff.handOff(null))
        assertFalse(handoff.handOff(Intent(Intent.ACTION_VIEW)))
        assertFalse(handoff.handOff(Intent(Intent.ACTION_SEND, Uri.parse(url))))
        assertFalse(handoff.handOff(Intent().setData(Uri.parse(url))))
        assertFalse(handoff.handOff(Intent(Intent.ACTION_VIEW).putExtra("url", url)))
        assertEquals(listOf(url), handed)
    }

    @Test
    fun `a link no login waits for shows nothing, opens nothing and finishes`() {
        for (intent in listOf(
            browsable("https://pock8s.johanneskueber.com/oidc/callback?code=attacker&state=forged"),
            Intent(Intent.ACTION_VIEW),
            Intent(),
        )) {
            val controller = Robolectric.buildActivity(LoginLinkActivity::class.java, intent.setComponent(activity)).create()
            assertTrue(controller.get().isFinishing)
            assertNull(shadowOf(controller.get()).nextStartedActivity, "the app does not come to the front for it")
        }
    }
}

/**
 * With a login waiting: the app comes to the front only for the URL that login took as its answer. A forged one must
 * not, because bringing the app forward closes the Custom Tab the user signs in with (security review of M2-4, finding 2).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = WaitingLoginApplication::class)
class LoginLinkWithAWaitingLoginTest {
    private val context = ApplicationProvider.getApplicationContext<WaitingLoginApplication>()

    private fun open(url: String): LoginLinkActivity {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .setComponent(ComponentName(context, LoginLinkActivity::class.java))
        return Robolectric.buildActivity(LoginLinkActivity::class.java, intent).create().get()
    }

    @Test
    fun `a forged link does not bring the app forward over the browser`() {
        for (url in listOf(
            "https://pock8s.johanneskueber.com/oidc/callback?code=attacker&state=forged",
            "https://pock8s.johanneskueber.com/oidc/callback?a=1&a=2",
            "https://pock8s.johanneskueber.com/oidc/callback?x=%ZZ",
        )) {
            val activity = open(url)
            assertTrue(activity.isFinishing, url)
            assertNull(shadowOf(activity).nextStartedActivity, url)
        }
        assertEquals(3, context.received.size, "each was handed to the waiting login, which refused it")
    }

    @Test
    fun `the answer of the waiting login brings the app forward in its own task`() {
        val activity = open("https://pock8s.johanneskueber.com/oidc/callback?code=c&state=${WaitingLoginApplication.STATE}")
        assertTrue(activity.isFinishing)
        val started = shadowOf(activity).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        assertEquals(flags, started.flags and flags)
        assertNull(started.data, "nothing of the URL goes on")
    }
}

/** Plays the gateway with one waiting login: it takes the URL that holds its state, as `AppLinkRedirects` does. */
class WaitingLoginApplication :
    Application(),
    LoginLinkReceiver {
    val received = mutableListOf<String>()

    override fun receiveLoginLink(url: String): Boolean {
        received += url
        return Uri.parse(url).getQueryParameters("state") == listOf(STATE)
    }

    companion object {
        const val STATE = "the-state"
    }
}
