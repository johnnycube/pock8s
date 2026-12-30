package io.github.johnnycube.pock8s.app

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.os.Build
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.johnnycube.pock8s.app.navigation.rememberRouteViewModels
import io.github.johnnycube.pock8s.app.platform.ProvideKeyboardPrivacy
import io.github.johnnycube.pock8s.app.platform.ProvideScreenReader
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.feature.palette.PaletteScreen
import io.github.johnnycube.pock8s.feature.palette.PaletteState
import io.github.johnnycube.pock8s.feature.palette.PaletteTags
import io.github.johnnycube.pock8s.feature.shell.OpenClusterPrompt
import io.github.johnnycube.pock8s.feature.shell.PaletteRequest
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.ShellState
import io.github.johnnycube.pock8s.feature.shell.ShellTags
import io.github.johnnycube.pock8s.feature.terminal.PendingPaste
import io.github.johnnycube.pock8s.feature.terminal.TerminalFrame
import io.github.johnnycube.pock8s.feature.terminal.TerminalIdentity
import io.github.johnnycube.pock8s.feature.terminal.TerminalIntent
import io.github.johnnycube.pock8s.feature.terminal.TerminalPhase
import io.github.johnnycube.pock8s.feature.terminal.TerminalScreen
import io.github.johnnycube.pock8s.feature.terminal.TerminalScreenState
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.guard.TYPED_CONFIRMATION_TAG
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The keys of a hardware keyboard in the app's shell once a shell runs in a pod: they are the pod's. With the focus nowhere,
 * as after the question was answered by a finger, Android gives it with the first key to the first control of the window: on a
 * tablet the rail's Home, which a space then pressed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class TerminalFocusTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
    private val question = TerminalScreenState(
        TerminalIdentity("LAB", Environment.LAB, "shop", "api-1", "api"),
        TerminalPhase.Confirm(
            WriteTarget("LAB", "homelab", Environment.LAB, "shop", "Pod", listOf("api-1")),
            Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, "api", false),
        ),
    )
    private var terminal by mutableStateOf(question)
    private var shell by mutableStateOf(
        ShellState(ready = true, stack = DrillStack(Route.Home, listOf(Route.Terminal(ClusterId("lab"), pod, "api")))),
    )
    private val typed = StringBuilder()

    /** Every key and text the terminal was handed. */
    private val reached = mutableListOf<TerminalIntent>()
    private val asked = mutableListOf<ShellIntent>()

    /** How often the terminal was left, which ends its shell. */
    private var left = 0

    private fun settle() {
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        compose.waitForIdle()
    }

    private fun press(vararg codes: Int) {
        for (code in codes) {
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                compose.runOnUiThread { compose.activity.window.decorView.dispatchKeyEvent(KeyEvent(action, code)) }
            }
        }
        settle()
    }

    private val readers get() = compose.activity.getSystemService(AccessibilityManager::class.java)
    private val keyboards get() = compose.activity.getSystemService(InputMethodManager::class.java)

    /** The shell runs once the question is answered by a finger. */
    private fun openShell() {
        compose.setContent {
            Pock8sTheme {
                ProvideKeyboardPrivacy {
                    ProvideScreenReader {
                        AdaptiveLayout(Modifier.fillMaxSize()) {
                            BackHandler { left++ }
                            ShellHost(
                                state = shell,
                                onIntent = { if (it !is ShellIntent.ShellOnScreen) asked += it },
                                routes = rememberRouteViewModels(),
                                palette = { PaletteScreen(PaletteState(kindsKnown = true), onIntent = {}) },
                                routeContent = {
                                    TerminalScreen(
                                        terminal,
                                        TerminalFrame.blank(80, 24),
                                        onIntent = {
                                            if (it is TerminalIntent.Type) typed.append(it.text)
                                            if (it is TerminalIntent.Type || it is TerminalIntent.Key) reached += it
                                            if (it == TerminalIntent.CancelPaste) terminal = terminal.copy(paste = null)
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
        settle()
        compose.onNodeWithTag(TYPED_CONFIRMATION_TAG).performClick().performTextInput("api")
        settle()
        terminal = question.copy(phase = TerminalPhase.Connecting)
        settle()
        terminal = question.copy(phase = TerminalPhase.Running)
        settle()
    }

    private fun theKeysAreTheShells() {
        openShell()
        compose.onNodeWithTag(INPUT).assertIsFocused()
        press(KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_SPACE)
        assertEquals("ls ", typed.toString())

        shell = shell.copy(palette = PaletteRequest(1))
        settle()
        compose.onNodeWithTag(PaletteTags.INPUT).assertIsFocused()
        shell = shell.copy(palette = null)
        settle()
        press(KeyEvent.KEYCODE_L)
        assertEquals("ls l", typed.toString())
        assertEquals(emptyList(), asked)
    }

    /** The connection of the soft keyboard, which may hold it for longer than the terminal has the focus. */
    private fun connection(): InputConnection? {
        val attributes = EditorInfo()
        return compose.runOnUiThread { compose.activity.window.decorView.findFocus()?.onCreateInputConnection(attributes) }
    }

    /** While [open] stands over a running shell neither keyboard reaches it; after [close] both do. */
    private fun theKeyboardsStayOutOfTheShellUnder(open: () -> Unit, close: () -> Unit) {
        openShell()
        val soft = assertNotNull(connection(), "the terminal is typed into")
        compose.runOnUiThread { soft.setComposingText("l", 1) }
        settle()
        assertEquals("l", typed.toString())
        reached.clear()

        compose.runOnUiThread { open() }
        settle()
        compose.onNodeWithTag(INPUT, useUnmergedTree = true).assertIsNotFocused()
        press(KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP)
        compose.runOnUiThread {
            soft.setComposingText("ls", 1)
            soft.commitText("ls", 1)
            soft.commitText("\n", 1)
            soft.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        }
        settle()
        assertEquals(emptyList(), reached)
        assertEquals(emptyList(), asked)

        compose.runOnUiThread { close() }
        settle()
        compose.onNodeWithTag(INPUT).assertIsFocused()
        press(KeyEvent.KEYCODE_S)
        val again = assertNotNull(connection(), "the terminal is typed into again")
        compose.runOnUiThread { again.commitText("h", 1) }
        settle()
        assertEquals(listOf<TerminalIntent>(TerminalIntent.Type("s"), TerminalIntent.Type("h")), reached)
    }

    private fun theKeyboardsStayOutUnderThePaste() = theKeyboardsStayOutOfTheShellUnder(
        open = { terminal = terminal.copy(paste = PendingPaste("echo one\necho two\n")) },
        close = { terminal = terminal.copy(paste = null) },
    )

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `nothing typed reaches the shell under the question of a paste on a tablet`() = theKeyboardsStayOutUnderThePaste()

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `nothing typed reaches the shell under the question of a paste on a phone`() = theKeyboardsStayOutUnderThePaste()

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `nothing typed reaches the shell under the palette`() = theKeyboardsStayOutOfTheShellUnder(
        open = { shell = shell.copy(palette = PaletteRequest(1)) },
        close = { shell = shell.copy(palette = null) },
    )

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `nothing typed reaches the shell under another app's question`() = theKeyboardsStayOutOfTheShellUnder(
        open = { shell = shell.copy(openCluster = OpenClusterPrompt.NotFound(listOf("https://10.0.2.2:6443"))) },
        close = { shell = shell.copy(openCluster = null) },
    )

    /** With a keyboard the question of a paste is answered as every other: Tab goes round in it, Enter presses. */
    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `the question of a paste is answered by keys`() {
        inTouchMode(false)
        openShell()
        reached.clear()
        terminal = terminal.copy(paste = PendingPaste("echo one\necho two\n"))
        settle()
        repeat(3) { press(KeyEvent.KEYCODE_TAB) }
        compose.onNodeWithText("Keep it out").assertIsFocused()
        // Elsewhere a shortcut of the app.
        press(KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_ENTER)
        assertNull(terminal.paste)
        assertEquals(emptyList(), reached)
        assertEquals(emptyList(), asked)
        compose.onNodeWithTag(INPUT).assertIsFocused()
        press(KeyEvent.KEYCODE_L)
        assertEquals(listOf<TerminalIntent>(TerminalIntent.Type("l")), reached)
    }

    /** Esc and Back mean "Keep it out", also with the focus beside the question; before, they left the terminal. */
    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `esc and back keep a paste out and the shell stays`() {
        inTouchMode(false)
        openShell()
        reached.clear()
        val answers = listOf(
            { press(KeyEvent.KEYCODE_ESCAPE) },
            {
                compose.onNodeWithTag(ACTIONS).requestFocus().assertIsFocused()
                press(KeyEvent.KEYCODE_ESCAPE)
            },
            { compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() } },
        )
        answers.forEachIndexed { index, answer ->
            terminal = terminal.copy(paste = PendingPaste("echo one\necho two\n"))
            settle()
            answer()
            settle()
            assertNull(terminal.paste, "answer $index")
            assertEquals(0, left, "answer $index")
        }
        assertEquals(emptyList(), reached)
        assertEquals(emptyList(), asked)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, left, "without the question Back leaves")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `with a screen reader no key reaches the shell under the question of a paste`() {
        withAReader()
        openShell()
        terminal = terminal.copy(paste = PendingPaste("echo one\necho two\n"))
        settle()
        press(KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_ENTER)
        assertEquals(emptyList(), reached)
        press(KeyEvent.KEYCODE_ESCAPE)
        assertNull(terminal.paste)
        assertEquals(0, left)
        press(KeyEvent.KEYCODE_L)
        assertEquals(listOf<TerminalIntent>(TerminalIntent.Type("l")), reached)
    }

    /** The palette over the question: once it is closed, the keys are the question's again. */
    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `the question of a paste has the keys again after the palette`() {
        inTouchMode(false)
        openShell()
        reached.clear()
        terminal = terminal.copy(paste = PendingPaste("echo one\necho two\n"))
        settle()
        shell = shell.copy(palette = PaletteRequest(1))
        settle()
        compose.onNodeWithTag(PaletteTags.INPUT).assertIsFocused()
        shell = shell.copy(palette = null)
        settle()
        press(KeyEvent.KEYCODE_TAB)
        compose.onNodeWithText("Keep it out").assertIsFocused()
        assertEquals(emptyList(), reached)
    }

    private fun withAReader() = shadowOf(readers).run {
        setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        setEnabled(true)
        setTouchExplorationEnabled(true)
    }

    /** Buttons take the focus only while not [on], as once a key was pressed. A window learns of it as it opens. */
    private fun inTouchMode(on: Boolean) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(on)
        compose.activityRule.scenario.recreate()
    }

    private fun assertNothingTyped() {
        // Under an overlay the tree a screen reader sees has no field.
        compose.onNodeWithTag(INPUT, useUnmergedTree = true).assertIsNotFocused()
        assertEquals("", typed.toString())
    }

    /** TalkBack follows the focus, so it stays on the screen's title, and no keyboard opens; the first key takes it along. */
    private fun theReaderStaysOnTheTitleAndTheKeysAreTheShells() {
        withAReader()
        openShell()
        val title = compose.onNodeWithContentDescription("Shell in api-1/api")
        title.assertIsFocused()
        compose.onNodeWithTag(INPUT).assertIsNotFocused()
        assertFalse(shadowOf(keyboards).isSoftInputVisible, "a keyboard nobody asked for")

        shell = shell.copy(palette = PaletteRequest(1))
        settle()
        shell = shell.copy(palette = null)
        settle()
        compose.onNodeWithTag(INPUT).assertIsNotFocused()
        // Elsewhere the app's shortcut for the logs.
        press(KeyEvent.KEYCODE_L)
        compose.onNodeWithTag(INPUT).assertIsFocused()
        press(KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_SPACE)
        assertEquals("ls ", typed.toString())
        assertEquals(emptyList(), asked)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a screen reader stays on the title and the keys go to the shell on a tablet`() =
        theReaderStaysOnTheTitleAndTheKeysAreTheShells()

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `a screen reader stays on the title and the keys go to the shell on a phone`() =
        theReaderStaysOnTheTitleAndTheKeysAreTheShells()

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `the keys go to the shell on a tablet and again after the palette`() = theKeysAreTheShells()

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `the keys go to the shell on a phone and again after the palette`() = theKeysAreTheShells()

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `tab on the title goes to the next control and not to the shell`() {
        inTouchMode(false)
        withAReader()
        openShell()
        compose.onNodeWithContentDescription("Shell in api-1/api").assertIsFocused()
        press(KeyEvent.KEYCODE_TAB)
        assertNothingTyped()
        compose.onNodeWithTag(ACTIONS).assertIsFocused()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a letter on another control does not go to the shell`() {
        inTouchMode(false)
        withAReader()
        openShell()
        val actions = compose.onNodeWithTag(ACTIONS).requestFocus().assertIsFocused()
        press(KeyEvent.KEYCODE_X)
        assertNothingTyped()
        actions.assertIsFocused()
    }

    /** Also where the focus is on nothing of the overlay: in touch mode Android may give it to the root, as after another activity. */
    private fun aLetterStaysOutOfTheShellUnder(overlay: (ShellState) -> ShellState) {
        inTouchMode(true)
        withAReader()
        openShell()
        shell = overlay(shell)
        settle()
        press(KeyEvent.KEYCODE_X)
        assertNothingTyped()
        compose.onNodeWithTag(ShellTags.ROOT).requestFocus().assertIsFocused()
        press(KeyEvent.KEYCODE_X)
        assertNothingTyped()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a letter does not go to the shell under the palette`() = aLetterStaysOutOfTheShellUnder { it.copy(palette = PaletteRequest(1)) }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a letter does not go to the shell under a question`() =
        aLetterStaysOutOfTheShellUnder { it.copy(openCluster = OpenClusterPrompt.NotFound(listOf("https://10.0.2.2:6443"))) }

    private companion object {
        /** The hidden field of the terminal. */
        const val INPUT = "terminal-input"
        const val ACTIONS = "terminal-actions"
    }
}
