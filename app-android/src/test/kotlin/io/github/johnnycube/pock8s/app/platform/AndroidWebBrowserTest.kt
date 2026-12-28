package io.github.johnnycube.pock8s.app.platform

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import io.github.johnnycube.pock8s.domain.model.WebLink
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app's own links to the web: what leaves the app, and that nothing does while it is locked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class AndroidWebBrowserTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val browser = AndroidWebBrowser(application)

    private fun sent(): Intent? = shadowOf(application).nextStartedActivity

    @Test
    fun `the intent carries the fixed address and nothing else`() {
        WebLink.entries.forEach { link ->
            assertTrue(browser.open(link))
            val intent = assertNotNull(sent())
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(link.url, intent.dataString)
            assertEquals(setOf(Intent.CATEGORY_BROWSABLE), intent.categories)
            assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, intent.flags)
            assertNull(intent.extras, "no referrer, no headers, nothing about a cluster")
            assertNull(intent.clipData)
            assertNull(intent.type)
            assertNull(intent.`package`)
            assertNull(intent.component)
            assertNull(intent.selector)
            assertNull(sent(), "one intent")
        }
    }

    @Test
    fun `a device without a browser is an answer and no crash`() {
        shadowOf(application).checkActivities(true)
        assertFalse(browser.open(WebLink.PRIVACY))
        assertNull(sent())
    }

    @Test
    fun `a refused start is an answer and no crash`() {
        val refusing = object : ContextWrapper(application) {
            override fun startActivity(intent: Intent) = throw SecurityException("Permission Denial: starting Intent")
        }
        assertFalse(AndroidWebBrowser(refusing).open(WebLink.PRIVACY))
    }

    /** The app's real graph, which starts locked: Settings opens nothing until the unlock. */
    @Test
    fun `nothing leaves the locked app`() {
        val graph = createGraphFactory<AppGraph.Factory>().create(application)
        assertFalse(graph.appLock.unlocked)
        assertNull(graph.settingsUseCases.openWebLink(WebLink.PRIVACY))
        assertNull(sent())
    }
}
