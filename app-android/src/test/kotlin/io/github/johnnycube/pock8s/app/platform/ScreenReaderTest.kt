package io.github.johnnycube.pock8s.app.platform

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.os.Build
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.view.children
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.johnnycube.pock8s.ui.keys.LocalPaneTitles
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.LocalScreenReader
import io.github.johnnycube.pock8s.ui.keys.PaneTitles
import io.github.johnnycube.pock8s.ui.keys.ReaderPlace
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Where a screen reader is, as Android's own tree says it: TalkBack gives a control the accessibility focus, and the app
 * learns the control's test tag and can put the reader back on it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenReaderTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(AccessibilityManager::class.java)

    init {
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        shadowOf(manager).run {
            // Compose sends its events only to a service that is there.
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var on: Boolean? = null
    private lateinit var place: ReaderPlace
    private var secondIsThere by mutableStateOf(true)
    private val scroll = ScrollState(0)
    private val keyboard = FocusRequester()

    private fun show() {
        compose.setContent {
            ProvideScreenReader {
                on = LocalScreenReader.current
                place = LocalReaderPlace.current
                Column(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                    Button(onClick = {}, Modifier.testTag("first")) { Text("First") }
                    if (secondIsThere) Button(onClick = {}, Modifier.testTag("second")) { Text("Second") }
                    Box(Modifier.size(48.dp).semantics { contentDescription = "No tag" })
                    Column(Modifier.height(200.dp).verticalScroll(scroll)) {
                        Box(Modifier.testTag("line").size(48.dp).focusRequester(keyboard).focusable())
                        Box(Modifier.size(2_000.dp))
                    }
                }
            }
        }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        // Compose looks for what to tell the service every 100 ms of its own clock.
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private val composeView: View
        get() = views(compose.activity.window.decorView).first { it.accessibilityNodeProvider != null }

    private fun views(view: View): Sequence<View> =
        sequenceOf(view) + ((view as? ViewGroup)?.children?.flatMap(::views) ?: emptySequence())

    private fun act(tag: String, action: Int) {
        val id = compose.onNodeWithTag(tag).fetchSemanticsNode().id
        compose.runOnUiThread { composeView.accessibilityNodeProvider.performAction(id, action, null) }
        settle()
    }

    /** As TalkBack goes to a control. */
    private fun readAt(tag: String) = act(tag, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)

    private val readerIsOn: String?
        get() = composeView.accessibilityNodeProvider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.viewIdResourceName

    @Test
    fun theTagOfTheControlBeingReadIsKnown() {
        show()
        assertEquals(true, on)
        assertNull(place.tag)
        readAt("first")
        assertEquals("first", place.tag)
        readAt("second")
        assertEquals("second", place.tag)
        act("second", AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
        assertNull(place.tag)
    }

    @Test
    fun theReaderIsBroughtBackToTheControlItWasOn() {
        show()
        assertNull(place.mark())
        readAt("first")
        val mark = assertNotNull(place.mark())
        readAt("second")
        assertTrue(compose.runOnUiThread { place.bring(mark) })
        settle()
        assertEquals("first", readerIsOn)
        assertEquals("first", place.tag)
        // It is there already: nothing to do, and no reason to look for another place.
        assertTrue(compose.runOnUiThread { place.bring(mark) })
        assertEquals("first", readerIsOn)
    }

    @Test
    fun aControlThatIsGoneBringsNothingBack() {
        show()
        readAt("second")
        val mark = assertNotNull(place.mark())
        readAt("first")
        secondIsThere = false
        settle()
        assertFalse(compose.runOnUiThread { place.bring(mark) })
        settle()
        assertEquals("first", readerIsOn)
    }

    /** Compose reports nothing of the reader when its control goes, as a log line that is dropped or a screen that is left. */
    @Test
    fun theTagGoesWithItsControl() {
        show()
        readAt("second")
        secondIsThere = false
        settle()
        assertNull(readerIsOn)
        assertNull(place.tag)
        assertNull(place.mark())
        readAt("first")
        assertEquals("first", place.tag)
    }

    @Test
    fun theTagStaysWhenAnotherControlGoes() {
        show()
        readAt("first")
        secondIsThere = false
        settle()
        assertEquals("first", readerIsOn)
        assertEquals("first", place.tag)
    }

    @Test
    fun theListenerGoesWithTheScreenReader() {
        show()
        readAt("first")
        val mark = assertNotNull(place.mark())
        val parent = composeView.parent as ViewGroup
        assertNotNull(parent.accessibilityDelegate)
        compose.runOnUiThread { shadowOf(manager).setTouchExplorationEnabled(false) }
        settle()
        assertEquals(false, on)
        assertNull(parent.accessibilityDelegate)
        assertNull(place.tag)
        assertNull(place.mark())
        assertFalse(place.bring(mark))
    }

    @Test
    fun aScreenReaderThatComesLaterIsHeardToo() {
        shadowOf(manager).setTouchExplorationEnabled(false)
        show()
        assertEquals(false, on)
        compose.runOnUiThread { shadowOf(manager).setTouchExplorationEnabled(true) }
        settle()
        assertEquals(true, on)
        readAt("first")
        assertEquals("first", place.tag)
    }

    /** In keyboard mode, which a typed PIN is enough for, Compose would report the reader at the control with the focus. */
    @Test
    fun whatScrollsLeavesTheReaderInPlace() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        // A window learns of the mode as it opens.
        compose.activityRule.scenario.recreate()
        show()
        compose.runOnUiThread { keyboard.requestFocus() }
        settle()
        compose.onNodeWithTag("line").assertIsFocused()
        assertFalse(composeView.isInTouchMode)
        readAt("first")
        val before = shadowOf(manager).sentAccessibilityEvents.size
        repeat(3) {
            compose.runOnUiThread { scroll.dispatchRawDelta(20f) }
            settle()
        }
        // Robolectric moves no reader by an event, as Android does: the events themselves must not name another control.
        val sent = shadowOf(manager).sentAccessibilityEvents.drop(before).map { it.eventType }
        assertTrue(AccessibilityEvent.TYPE_VIEW_SCROLLED in sent, "$sent")
        assertFalse(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED in sent, "$sent")
        assertEquals("first", place.tag)
    }

    /** A title is no control with a tag: the app names it by a mark, and Android's own tree is asked to put the reader there. */
    @Test
    fun theReaderIsBroughtToATitle() {
        val titles = PaneTitles()
        compose.setContent {
            ProvideScreenReader {
                place = LocalReaderPlace.current
                CompositionLocalProvider(LocalPaneTitles provides titles) {
                    Column(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                        Button(onClick = {}, Modifier.testTag("first")) { Text("First") }
                        Text("Settings", Modifier.testTag("title").screenTitle())
                    }
                }
            }
        }
        settle()
        readAt("first")
        assertTrue(compose.runOnUiThread { titles.request(place) })
        settle()
        assertEquals("title", readerIsOn)
    }
}
