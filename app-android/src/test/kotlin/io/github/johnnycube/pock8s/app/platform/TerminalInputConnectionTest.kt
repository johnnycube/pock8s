package io.github.johnnycube.pock8s.app.platform

import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowInputMethodManager
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The terminal's input as a soft keyboard drives it, through the real input connection ([AndroidTerminalKeyboard]): on
 * an emulator, `echechos11ok` reached the shell for `echo s11ok` in 1 line of 3. A keyboard that holds a word open
 * while it is typed sends the whole word again with every key (`setComposingText`) and commits it at the end; one that
 * remembers what it typed opens a word over it again. Every one of them must reach the shell as the keys it stands for, and
 * nothing the terminal does may restart the keyboard. Under [ProvideKeyboardPrivacy], as in the app. On API 30, like the
 * other activity tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.R], shadows = [CountingInputMethodManager::class])
class TerminalInputConnectionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val intents = mutableListOf<TerminalIntent>()

    /** What the last connection asked of the keyboard. */
    private val attributes = EditorInfo()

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

    private fun connection(ctrl: Boolean = false, onPaste: () -> String? = { null }): InputConnection {
        show(ctrl, onPaste)
        return open()
    }

    private fun show(
        ctrl: Boolean = false,
        onPaste: () -> String? = { null },
        around: @Composable (@Composable () -> Unit) -> Unit = { it() },
    ) {
        val identity = TerminalIdentity("LAB", Environment.LAB, "shop", "api-7d9c-x1", "api")
        val state = TerminalScreenState(identity, TerminalPhase.Running, ctrl = ctrl)
        compose.setContent {
            around {
                ProvideKeyboardPrivacy {
                    Pock8sTheme(ThemeVariant.LIGHT) {
                        TerminalScreen(state, TerminalFrame.blank(80, 24), onIntent = { intents += it }, onPaste = onPaste)
                    }
                }
            }
        }
    }

    private fun open(): InputConnection {
        compose.onNodeWithTag(INPUT).performClick()
        compose.waitForIdle()
        intents.clear()
        val view = assertNotNull(compose.activity.window.decorView.findFocus(), "the field's view has the focus")
        return assertNotNull(view.onCreateInputConnection(attributes), "an input session is open")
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

    /** Ctrl+Tab leaves the terminal, also from a keyboard that sends its keys here; Tab alone is the shell's. */
    @Test
    fun aSoftKeyboardsCtrlTabIsNotTyped() {
        val input = connection()
        fun tab(meta: Int) = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB, 0, meta)
        input.on { sendKeyEvent(tab(0)) }
        assertEquals<TerminalIntent>(TerminalIntent.Key(TerminalKey.Tab), intents.last())
        val before = intents.size
        input.on { sendKeyEvent(tab(KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)) }
        input.on { sendKeyEvent(tab(KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or KeyEvent.META_SHIFT_ON)) }
        assertEquals(before, intents.size, "$intents")
    }

    /** A Backspace key with nothing held open still reaches the shell (there may be text on the line the keyboard never saw). */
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
     * A paste: a line from Actions > Paste, then Enter on the keyboard, which stayed up. The menu takes the focus from
     * the field for a moment; the Enter still reaches the shell after the line, as a key event or as a committed line
     * break (AOSP's keyboard commits Enter as text). On the emulator the line printed nothing; this does not show it,
     * so it stays a known problem until an emulator says more.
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
     * A keyboard that keeps its own copy of the text: it knows that `ech`, typed key by key, is before the cursor, opens a
     * word over it (`setComposingRegion`) and sends `echo`. The text field had been emptied by then, so the shell got `ech`
     * and then `echo`, the shape of the emulator's `echechos11ok`.
     */
    @Test
    fun aKeyboardThatOpensAWordOverTextTypedBeforeSendsOnlyWhatIsNew() {
        val input = connection()
        val start = attributes.initialSelStart
        "ech".forEach { char -> input.on { commitText(char.toString(), 1) } }
        input.on { setComposingRegion(start, start + 3) }
        input.on { setComposingText("echo", 1) }
        input.on { commitText("echo", 1) }
        input.on { commitText(" ", 1) }
        input.on { commitText("s11ok", 1) }
        assertEquals("echo s11ok", shell, "$intents")
    }

    /** The keyboard reads back what it typed on this line, and nothing of the line before. */
    @Test
    fun theKeyboardReadsTheLineItTyped() {
        val input = connection()
        input.on { commitText("ls -l", 1) }
        assertEquals("ls -l", read(input))
        input.on { commitText("\n", 1) }
        assertEquals("", read(input))
        input.on { commitText("pwd", 1) }
        assertEquals("pwd", read(input))
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP)) }
        assertEquals("", read(input), "after a key that is no text the line is not known")
        assertEquals("ls -l\npwd", shell)
    }

    /** A keyboard restarted while it is typed on may lose a key or its state; the terminal gives it no reason to. */
    @Test
    fun typingNeverRestartsTheKeyboard() {
        val input = connection()
        CountingInputMethodManager.restarts = 0
        "echo".forEach { char -> input.on { commitText(char.toString(), 1) } }
        input.on { setComposingText("s11", 1) }
        input.on { commitText("s11ok", 1) }
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)) }
        input.on { deleteSurroundingText(1, 0) }
        assertEquals(0, CountingInputMethodManager.restarts)
    }

    /** Keys and text of one go arrive in the order the keyboard sent them. */
    @Test
    fun anEnterKeyStaysBeforeTheTextTypedAfterIt() {
        val input = connection()
        input.on {
            commitText("ls", 1)
            sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            commitText("pwd", 1)
        }
        assertEquals("ls\npwd", shell)
    }

    /** A correction in the middle of the line: the shell's cursor is at the end, so the tail is typed again. */
    @Test
    fun aWordCorrectedInTheMiddleOfTheLineTypesTheTailAgain() {
        val input = connection()
        val start = attributes.initialSelStart
        input.on { commitText("gti status", 1) }
        input.on {
            beginBatchEdit()
            setSelection(start, start + 3)
            commitText("git", 1)
            endBatchEdit()
        }
        assertEquals("git status", shell, "$intents")
    }

    /** The cursor slid along the space bar moves nothing in the shell, so the next key still goes to the end. */
    @Test
    fun aCursorTheKeyboardMovesDoesNotSplitTheLine() {
        val input = connection()
        val start = attributes.initialSelStart
        input.on { commitText("ab", 1) }
        input.on { setSelection(start + 1, start + 1) }
        input.on { commitText("c", 1) }
        assertEquals("abc", shell)
    }

    /** One Backspace takes a whole character, also one outside the first plane. */
    @Test
    fun aBackspaceTakesAWholeCharacter() {
        val input = connection()
        input.on { commitText("a\uD83D\uDE00", 1) }
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)) }
        input.on { deleteSurroundingTextInCodePoints(1, 0) }
        input.on { deleteSurroundingTextInCodePoints(1, 0) }
        val backspace = TerminalIntent.Key(TerminalKey.Backspace)
        assertEquals(listOf(TerminalIntent.Type("a\uD83D\uDE00"), backspace, backspace, backspace), intents)
    }

    /** Digits and signs that a keyboard sends as keys, not as text. */
    @Test
    fun charactersSentAsKeysAreTyped() {
        val input = connection()
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_L)) }
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_L)) }
        input.on { sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_S)) }
        assertEquals("ls", shell)
        assertEquals("ls", read(input))
    }

    /** A hardware keyboard: the keys go through the focused node, and what the soft keyboard held is dropped. */
    @Test
    fun aHardwareKeyboardTypesIntoTheShell() {
        val input = connection()
        input.on { commitText("l", 1) }
        press(KeyEvent.KEYCODE_S)
        press(KeyEvent.KEYCODE_ENTER)
        assertEquals("ls\n", shell)
        assertEquals("", read(input))
        press(KeyEvent.KEYCODE_PAGE_UP, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
        assertEquals(TerminalIntent.ScrollPages(1), intents.last())
    }

    /**
     * The Actions menu is a window of its own: the terminal's loses the focus, and the system closes the connection. Back in
     * the terminal the keyboard must get a new one, or it types into nothing.
     */
    @Test
    fun theKeyboardGetsANewConnectionAfterAnotherWindowHadTheFocus() {
        val input = connection()
        val root = compose.activity.window.decorView
        windowFocus(false)
        input.on { closeConnection() }
        windowFocus(true)
        val again = assertNotNull(root.findFocus().onCreateInputConnection(EditorInfo()), "an input session is open again")
        again.on { commitText("\n", 1) }
        assertEquals("\n", shell)
    }

    /**
     * The same with a Compose that ends the session once the system closed its connection, as its sources mean to: the
     * terminal keeps the focus in its window, so no focus event starts another.
     */
    @Test
    fun aSessionThatEndedStartsAgainWhenTheWindowHasTheFocusAgain() {
        val input = connectionThatEndsItsSession()
        val root = compose.activity.window.decorView
        windowFocus(false)
        input.on { closeConnection() }
        assertNull(root.findFocus().onCreateInputConnection(EditorInfo()), "the session ended")
        windowFocus(true)
        val again = assertNotNull(root.findFocus().onCreateInputConnection(EditorInfo()), "an input session is open again")
        again.on { commitText("ls", 1) }
        assertEquals("ls", shell)
    }

    /** A connection closed while the window keeps the focus: the tap that brings the keyboard up opens a session. */
    @Test
    fun aSessionThatEndedStartsAgainAtATap() {
        val input = connectionThatEndsItsSession()
        val root = compose.activity.window.decorView
        input.on { closeConnection() }
        assertNull(root.findFocus().onCreateInputConnection(EditorInfo()), "the session ended")
        compose.onNodeWithTag(INPUT).performClick()
        compose.waitForIdle()
        val again = assertNotNull(root.findFocus().onCreateInputConnection(EditorInfo()), "an input session is open again")
        again.on { commitText("ls", 1) }
        assertEquals("ls", shell)
    }

    /**
     * Tab on the key row lets the shell complete the word, and the keyboard corrects the word it still holds open: no
     * Backspace may be counted against the line from before the Tab.
     */
    @Test
    fun aKeyOfTheKeyRowEndsTheLineTheKeyboardKnows() {
        val input = connection()
        input.on { setComposingText("gti", 1) }
        compose.onNodeWithContentDescription("Tab").performClick()
        compose.waitForIdle()
        assertEquals("", read(input))
        input.on { setComposingText("git", 1) }
        assertEquals(listOf(TerminalIntent.Type("gti"), TerminalIntent.Key(TerminalKey.Tab), TerminalIntent.Type("git")), intents)
    }

    @Test
    fun aPasteFromActionsEndsTheLineTheKeyboardKnows() {
        val input = connection(onPaste = { "-tool" })
        input.on { setComposingText("gti", 1) }
        compose.onNodeWithTag(ACTIONS).performClick()
        compose.onNodeWithTag(PASTE).performClick()
        compose.waitForIdle()
        assertEquals("", read(input))
        input.on { setComposingText("git", 1) }
        assertEquals(listOf(TerminalIntent.Type("gti"), TerminalIntent.Paste("-tool"), TerminalIntent.Type("git")), intents)
    }

    /** With Ctrl latched the letter is no text on the shell's line. The keyboard hears that its word is gone. */
    @Test
    fun aLetterTypedWithCtrlLatchedEndsTheLineTheKeyboardKnows() {
        val input = connection(ctrl = true)
        CountingInputMethodManager.selections.clear()
        input.on { setComposingText("c", 1) }
        assertEquals("", read(input))
        assertEquals(listOf(listOf(1, 1, 0, 1), listOf(0, 0, -1, -1)), CountingInputMethodManager.selections)
        assertEquals(listOf<TerminalIntent>(TerminalIntent.Type("c")), intents)
    }

    /** A keyboard that commits Tab as text: the shell completes there too. */
    @Test
    fun aTabCommittedAsTextEndsTheLineTheKeyboardKnows() {
        val input = connection()
        input.on { commitText("gti", 1) }
        input.on { commitText("\t", 1) }
        assertEquals("gti\t", shell)
        assertEquals("", read(input))
    }

    /** An accessibility service that types, and one that reads: nothing typed is there to read. */
    @Test
    fun anAccessibilityServiceTypesAndReadsNothingBack() {
        connection()
        compose.onNodeWithTag(INPUT).performTextInput("ls")
        assertEquals("ls", shell)
        compose.onNodeWithTag(INPUT).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    /** What the terminal asks of the keyboard, with the app's privacy on top. */
    @Test
    fun theRequestAsksForKeysWithoutLearning() {
        connection()
        val type = attributes.inputType
        assertEquals(InputType.TYPE_CLASS_TEXT, type and InputType.TYPE_MASK_CLASS)
        assertEquals(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, type and InputType.TYPE_MASK_VARIATION)
        assertTrue(type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0)
        assertTrue(type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)
        assertTrue(attributes.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        assertTrue(attributes.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0)
        assertTrue(attributes.imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII != 0)
    }

    private fun read(input: InputConnection): String {
        val text = compose.runOnUiThread { input.getTextBeforeCursor(100, 0) }
        return text.toString()
    }

    private fun press(code: Int, meta: Int = 0) {
        listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { action ->
            compose.runOnUiThread { compose.activity.window.decorView.dispatchKeyEvent(KeyEvent(0, 0, action, code, 0, meta)) }
        }
        compose.waitForIdle()
    }

    /** As the system does it: the views hear of the focus, and so do the window's listeners, which is where Compose listens. */
    private fun windowFocus(focused: Boolean) {
        val root = compose.activity.window.decorView
        compose.runOnUiThread {
            root.dispatchWindowFocusChanged(focused)
            ReflectionHelpers.callInstanceMethod<Unit>(
                root.viewTreeObserver,
                "dispatchOnWindowFocusChange",
                ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, focused),
            )
        }
        compose.waitForIdle()
    }

    /** Ends the input session when its connection is closed, by the scope that Compose itself cancels for that. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun connectionThatEndsItsSession(): InputConnection {
        val interceptor = PlatformTextInputInterceptor { request, next ->
            next.startInputMethod(
                object : PlatformTextInputMethodRequest {
                    override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
                        object : InputConnectionWrapper(request.createInputConnection(outAttributes), false) {
                            override fun closeConnection() {
                                super.closeConnection()
                                (next as CoroutineScope).cancel()
                            }
                        }
                },
            )
        }
        show { content -> InterceptPlatformTextInput(interceptor, content) }
        return open()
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

/** Counts the restarts of the keyboard an app asks for, and keeps the selection updates it sends. */
@Implements(InputMethodManager::class)
class CountingInputMethodManager : ShadowInputMethodManager() {
    @Implementation
    override fun restartInput(view: View?) {
        restarts++
    }

    @Implementation
    protected fun updateSelection(view: View?, selStart: Int, selEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        selections += listOf(selStart, selEnd, candidatesStart, candidatesEnd)
    }

    companion object {
        var restarts = 0
        val selections = mutableListOf<List<Int>>()
    }
}
