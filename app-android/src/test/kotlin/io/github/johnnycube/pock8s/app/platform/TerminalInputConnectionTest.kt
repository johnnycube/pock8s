package io.github.johnnycube.pock8s.app.platform

import android.os.Build
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.feature.terminal.TerminalFrame
import io.github.johnnycube.pock8s.feature.terminal.TerminalIdentity
import io.github.johnnycube.pock8s.feature.terminal.TerminalIntent
import io.github.johnnycube.pock8s.feature.terminal.TerminalPhase
import io.github.johnnycube.pock8s.feature.terminal.TerminalScreen
import io.github.johnnycube.pock8s.feature.terminal.TerminalScreenState
import io.github.johnnycube.pock8s.terminal.TerminalKey
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The terminal's hidden field as a soft keyboard drives it, through Compose's real input connection: the emulator check
 * S11 saw `echechos11ok` reach the shell for `echo s11ok` in 1 line of 3. A keyboard that holds a word open while it is
 * typed sends the whole word again with every key (`setComposingText`) and commits it at the end. The field reverted
 * every edit at once and so threw the open word away; each update then arrived whole (`eecechecho` for `echo`, every
 * word garbled) until the field kept the open word. That is a fault of the field, but not S11's output. A keyboard with a
 * stale copy of the text gives the shape of that output, and the last test pins it; the cause of S11 is not known. Under
 * [ProvideKeyboardPrivacy], as in the app. On API 30, like the other activity tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.R])
class TerminalInputConnectionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val intents = mutableListOf<TerminalIntent>()

    /** What the shell got: typed text appended, a Backspace takes one character back, Enter is a line break. */
    private val shell: String
        get() = buildString {
            intents.forEach { intent ->
                when {
                    intent is TerminalIntent.Type -> append(intent.text)
                    intent is TerminalIntent.Key && intent.key == TerminalKey.Backspace -> if (isNotEmpty()) deleteCharAt(length - 1)
                    intent is TerminalIntent.Key && intent.key == TerminalKey.Enter -> append('\n')
                    intent is TerminalIntent.Paste -> append(intent.text)
                }
            }
        }

    private fun connection(onPaste: () -> String? = { null }): InputConnection {
        val state = TerminalScreenState(TerminalIdentity("LAB", Environment.LAB, "shop", "api-7d9c-x1", "api"), TerminalPhase.Running)
        compose.setContent {
            ProvideKeyboardPrivacy {
                Pock8sTheme(ThemeVariant.LIGHT) {
                    TerminalScreen(state, TerminalFrame.blank(80, 24), onIntent = { intents += it }, onPaste = onPaste)
                }
            }
        }
        compose.onNodeWithTag(INPUT).performClick()
        compose.waitForIdle()
        intents.clear()
        val view = assertNotNull(compose.activity.window.decorView.findFocus(), "the field's view has the focus")
        return assertNotNull(view.onCreateInputConnection(EditorInfo()), "an input session is open")
    }

    private fun InputConnection.on(edit: InputConnection.() -> Unit) {
        compose.runOnUiThread { edit() }
        compose.waitForIdle()
    }

    /** Gboard with its suggestions: the word is held open and grows, then committed with the space after it. */
    @Test
    fun aWordHeldOpenWhileTypedReachesTheShellOnce() {
        val input = connection()
        listOf("e", "ec", "ech", "echo").forEach { word -> input.on { setComposingText(word, 1) } }
        input.on { commitText("echo", 1) }
        input.on { commitText(" ", 1) }
        listOf("s", "s1", "s11", "s11o", "s11ok").forEach { word -> input.on { setComposingText(word, 1) } }
        input.on { finishComposingText() }
        assertEquals("echo s11ok", shell)
    }

    /** A Backspace inside the open word takes the last key back, once. */
    @Test
    fun aBackspaceInsideTheOpenWordTakesOneKeyBack() {
        val input = connection()
        listOf("l", "ls", "lsx", "ls").forEach { word -> input.on { setComposingText(word, 1) } }
        input.on { commitText("ls", 1) }
        assertEquals("ls", shell)
    }

    /** A keyboard that corrects the open word on commit sends what changed, as Backspaces and keys. */
    @Test
    fun aWordCommittedOtherThanItWasHeldSendsTheDifference() {
        val input = connection()
        listOf("k", "ku", "kub").forEach { word -> input.on { setComposingText(word, 1) } }
        input.on { commitText("kube", 1) }
        assertEquals("kube", shell)
    }

    /** A keyboard of keys, as the field asks for: each key committed on its own, and Enter as a key. */
    @Test
    fun keysCommittedOneByOneReachTheShellOnce() {
        val input = connection()
        "echo s11ok".forEach { char -> input.on { commitText(char.toString(), 1) } }
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)) }
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)) }
        assertEquals("echo s11ok\n", shell)
    }

    /** A Backspace key with nothing held open still reaches the shell (the field keeps its two spaces for it). */
    @Test
    fun aDeleteWithNothingOpenReachesTheShell() {
        val input = connection()
        input.on { commitText("ab", 1) }
        input.on { deleteSurroundingText(1, 0) }
        input.on { deleteSurroundingText(1, 0) }
        assertEquals(listOf(TerminalIntent.Key(TerminalKey.Backspace), TerminalIntent.Key(TerminalKey.Backspace)), intents.drop(1))
    }

    /** A clipboard chip commits the line at once, then Enter: the line goes once, then the Enter. */
    @Test
    fun aLineCommittedAtOnceThenEnterReachesTheShell() {
        val input = connection()
        input.on { commitText("echo s11paste", 1) }
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)) }
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)) }
        assertEquals("echo s11paste\n", shell)
    }

    /**
     * S11's paste: a line from Actions > Paste, then Enter on the keyboard, which stayed up. The menu takes the focus from
     * the field for a moment; the Enter still reaches the shell after the line, as a key event or as a committed line
     * break (AOSP's keyboard commits Enter as text). On the emulator the line printed nothing; this does not show it, so
     * the notes keep it as a known problem until an emulator says more.
     */
    @Test
    fun aPasteFromActionsThenTheKeyboardsEnterKeyReachesTheShell() {
        val input = pasteFromActions()
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)) }
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)) }
        assertEquals("echo s11paste\n", shell, "$intents")
    }

    @Test
    fun aPasteFromActionsThenACommittedLineBreakReachesTheShell() {
        val input = pasteFromActions()
        input.on { commitText("\n", 1) }
        assertEquals("echo s11paste\n", shell, "$intents")
        assertEquals(TerminalIntent.Type("\n"), intents.last(), "one character, so Enter, not a paste")
    }

    /** Enter with a word held open: the keyboard commits the word, then the line break; the word goes once. */
    @Test
    fun enterWithAWordHeldOpenSendsTheWordOnceThenEnter() {
        val input = connection()
        listOf("l", "ls").forEach { word -> input.on { setComposingText(word, 1) } }
        input.on { commitText("ls", 1) }
        input.on { commitText("\n", 1) }
        assertEquals("ls\n", shell)
    }

    /**
     * A keyboard that keeps its own copy of the text and did not take in the field's reset: it believes `ech`, typed key by
     * key, is still before the cursor, opens a word over it (`setComposingRegion`) and sends `echo`. The field holds only
     * its two spaces, so Compose ignores the region and the whole word is new text: the shell gets `ech` and then `echo`,
     * the shape of S11's `echechos11ok`. The field cannot tell this from a word typed anew, so it is not fixed; this pins
     * what happens, and the notes and the guide keep "look at the echo" until an emulator with Gboard shows more.
     */
    @Test
    fun aKeyboardThatOpensAWordOverTextTheFieldNoLongerHoldsSendsTheWordAgain() {
        val input = connection()
        "ech".forEach { char -> input.on { commitText(char.toString(), 1) } }
        input.on { setComposingRegion(2, 5) }
        input.on { setComposingText("echo", 1) }
        input.on { commitText("echo", 1) }
        input.on { commitText(" ", 1) }
        assertEquals("echecho ", shell, "$intents")
    }

    private fun pasteFromActions(): InputConnection {
        val input = connection(onPaste = { "echo s11paste" })
        compose.onNodeWithTag(ACTIONS).performClick()
        compose.onNodeWithTag(PASTE).performClick()
        compose.waitForIdle()
        return input
    }

    private companion object {
        const val ACTIONS = "terminal-actions"
        const val PASTE = "terminal-paste"
        const val INPUT = "terminal-input"
    }
}
