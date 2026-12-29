package io.github.johnnycube.pock8s.app.platform

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.establishTextInputSession
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.insertTextAtCursor
import androidx.compose.ui.semantics.isEditable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setText
import androidx.compose.ui.text.AnnotatedString
import io.github.johnnycube.pock8s.feature.terminal.TerminalInputLink
import io.github.johnnycube.pock8s.feature.terminal.TerminalInputListener
import io.github.johnnycube.pock8s.feature.terminal.TerminalIntent
import io.github.johnnycube.pock8s.feature.terminal.TerminalKeyboard
import io.github.johnnycube.pock8s.feature.terminal.edits
import io.github.johnnycube.pock8s.feature.terminal.hardwareKey
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

/**
 * The terminal's input on Android: an input connection of its own ([TerminalInputConnection]) in place of a text field.
 *
 * The terminal's text field was emptied after every word and every key, and the keyboard heard of it only as a moved cursor
 * (Compose restarts the keyboard for such a change only while a word is held open). A keyboard that still held `ech` for
 * the text before the cursor then opened a word over it and sent `echo`: the field had nothing there to replace, so the
 * shell got `echecho`, the doubling seen on an emulator (`echechos11ok` for `echo s11ok`; why the space was missing
 * there is not known). Here what the keyboard remembers of the line is what the connection holds, and nothing the
 * terminal does restarts the keyboard.
 */
object AndroidTerminalKeyboard : TerminalKeyboard {
    @Composable
    override fun Input(onIntent: (TerminalIntent) -> Unit, link: TerminalInputLink, modifier: Modifier) {
        val latest by rememberUpdatedState(onIntent)
        val input = remember { TerminalInput { latest(it) } }
        DisposableEffect(link, input) {
            link.listener = input
            onDispose { if (link.listener === input) link.listener = null }
        }
        Box(
            modifier
                .semantics {
                    // An editable node without text: what is typed is never kept here for an accessibility service to read.
                    isEditable = true
                    editableText = AnnotatedString("")
                    setText { input.insert(it.text) }
                    insertTextAtCursor { input.insert(it.text) }
                }
                .onPreviewKeyEvent(input::onHardwareKey)
                .then(TerminalInputElement(input))
                .focusable(),
        )
    }
}

/** What the keyboard, a hardware keyboard and an accessibility service share: where the keys go, and the connection open now. */
internal class TerminalInput(val send: (TerminalIntent) -> Unit) : TerminalInputListener {
    var connection: TerminalInputConnection? = null

    /** The accent of a dead key, waiting for its letter. */
    private var accent = 0

    override fun lineChanged() {
        connection?.forget()
    }

    fun insert(text: String): Boolean {
        connection?.forget()
        if (text.isNotEmpty()) send(TerminalIntent.Type(text))
        return true
    }

    override fun onHardwareKey(event: ComposeKeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val intent = hardwareKey(event) ?: when (val typed = character(event.nativeKeyEvent)) {
            null -> return false
            // A dead key: taken, and nothing to send yet.
            "" -> return true
            else -> TerminalIntent.Type(typed)
        }
        // Keys the soft keyboard did not send: what it holds of the line is no longer what the shell has.
        connection?.forget()
        send(intent)
        return true
    }

    /** The text of a key, joined with the dead key before it; empty for a dead key, null for a key without text. */
    fun character(event: KeyEvent): String? {
        val code = event.unicodeChar
        if (code and KeyCharacterMap.COMBINING_ACCENT != 0) {
            accent = code and KeyCharacterMap.COMBINING_ACCENT_MASK
            return ""
        }
        if (code < SPACE || event.isMetaPressed) return null
        val joined = if (accent != 0) KeyCharacterMap.getDeadChar(accent, code) else 0
        accent = 0
        return String(Character.toChars(if (joined != 0) joined else code))
    }

    private companion object {
        const val SPACE = 0x20
    }
}

private data class TerminalInputElement(val input: TerminalInput) : ModifierNodeElement<TerminalInputNode>() {
    override fun create() = TerminalInputNode(input)

    override fun update(node: TerminalInputNode) {
        node.input = input
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "terminalInput"
    }
}

/**
 * Keeps an input session open while the terminal has the focus. Compose may end a session when the system closes its
 * connection, as it does when another window (the Actions menu, a dialog, another app) takes the focus. The terminal keeps
 * the focus within its own window then, so no focus event follows: the session is opened again when the window has the focus
 * again, as a text field does. A tap asks for the focus once more, and that does send a focus event.
 */
private class TerminalInputNode(var input: TerminalInput) :
    Modifier.Node(),
    PlatformTextInputModifierNode,
    FocusEventModifierNode,
    CompositionLocalConsumerModifierNode,
    ObserverModifierNode {
    private var session: Job? = null
    private var focused = false

    override fun onAttach() {
        onObservedReadsChanged()
    }

    override fun onObservedReadsChanged() {
        var inWindow = false
        observeReads { inWindow = currentValueOf(LocalWindowInfo).isWindowFocused }
        if (inWindow) open()
    }

    private fun open() {
        if (!focused || session?.isActive == true) return
        session = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            establishTextInputSession { startInputMethod(TerminalInputRequest(view) { input }) }
        }
    }

    override fun onFocusEvent(focusState: FocusState) {
        focused = focusState.isFocused
        if (focused) {
            open()
        } else {
            session?.cancel()
            session = null
        }
    }

    override fun onDetach() {
        session = null
        focused = false
        input.connection = null
    }
}

/** What the terminal asks of the keyboard; `AndroidKeyboardPrivacy` adds the keys-only type and the no-learning flags. */
private class TerminalInputRequest(private val view: View, private val input: () -> TerminalInput) : PlatformTextInputMethodRequest {
    override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
        // Several lines, so Enter is a line break and never an action of the field; ASCII; nothing before the cursor.
        outAttributes.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        outAttributes.imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_FORCE_ASCII or
            EditorInfo.IME_FLAG_NO_FULLSCREEN
        outAttributes.initialSelStart = 0
        outAttributes.initialSelEnd = 0
        outAttributes.setInitialSurroundingText("")
        return TerminalInputConnection(view, input()).also { input().connection = it }
    }
}

/**
 * The keyboard's side of the terminal. It keeps the text typed since the last line end, as an editor would, and after each
 * edit of the keyboard sends the shell the difference ([edits]): Backspaces and what is new. So a word held open while it is
 * typed, a word opened again over letters typed before, and a correction all reach the shell as the keys they stand for,
 * and the keyboard's own copy of the line stays true.
 *
 * The shell's cursor is taken to be at the end of that text. The text is dropped at a line end, at every key that is no text
 * (arrows, Tab, Ctrl with a letter), and when the screen says that something else reached the shell (the key row, a paste, a
 * latched Ctrl or Alt), after which nobody here knows the line: Backspaces counted against the old text would hit what the
 * shell has now. The keyboard is told by a selection update, never by a restart. The text lives in this object only, is never
 * saved, and goes with the connection.
 *
 * Every edit [BaseInputConnection] makes is inside a batch, so the end of the outermost batch is the one place that sends.
 */
internal class TerminalInputConnection(private val view: View, private val input: TerminalInput) : BaseInputConnection(view, true) {
    private val keyboards = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val line: Editable get() = checkNotNull(editable)

    /** What the shell was told of [line]. */
    private var sent = ""
    private var batches = 0
    private var closed = false

    /** While the shell is sent an edit, [forget] waits, so the keyboard first hears of its edit and then of the drop. */
    private var sending = false
    private var forgetNext = false

    override fun beginBatchEdit(): Boolean {
        batches++
        return true
    }

    override fun endBatchEdit(): Boolean {
        if (batches > 0) batches--
        if (batches == 0) flush()
        return batches > 0
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        beginBatchEdit()
        val moved = super.setSelection(start, end)
        endBatchEdit()
        return moved
    }

    /** With nothing held, a Backspace still goes to the shell: its line may have text this connection never saw. */
    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
        if (beforeLength > 0 && line.isEmpty()) backspace() else super.deleteSurroundingText(beforeLength, afterLength)

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
        if (beforeLength > 0 && line.isEmpty()) backspace() else super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)

    /**
     * Handled here and at once. The platform's way posts the key to the window, behind text the keyboard has committed
     * since, so an Enter typed quickly could arrive after the first letters of the next line.
     */
    override fun sendKeyEvent(event: KeyEvent?): Boolean {
        if (event == null || event.action != KeyEvent.ACTION_DOWN) return super.sendKeyEvent(event)
        if (event.keyCode == KeyEvent.KEYCODE_DEL && event.hasNoModifiers()) return backspace()
        val key = hardwareKey(ComposeKeyEvent(event))
        if (key != null) {
            flush()
            input.send(key)
            forget()
            return true
        }
        val text = input.character(event) ?: return super.sendKeyEvent(event)
        if (text.isEmpty()) return true
        beginBatchEdit()
        finishComposingText()
        commitText(text, 1)
        endBatchEdit()
        return true
    }

    override fun closeConnection() {
        closed = true
        if (input.connection === this) input.connection = null
        super.closeConnection()
    }

    /** Drops the text held, without a key to the shell. */
    fun forget() {
        if (sending) {
            forgetNext = true
            return
        }
        removeComposingSpans(line)
        line.clear()
        Selection.setSelection(line, 0)
        sent = ""
        report()
    }

    private fun backspace(): Boolean {
        val end = line.length
        if (end == 0) {
            input.send(BACKSPACE)
            return true
        }
        beginBatchEdit()
        line.delete(Character.offsetByCodePoints(line, end, -1), end)
        endBatchEdit()
        return true
    }

    /** Sends what the edits since the last call changed, and tells the keyboard where the cursor is. */
    private fun flush() {
        val now = line.toString()
        val before = sent
        sent = now
        if (!closed) {
            sending = true
            edits(before, now).forEach(input.send)
            sending = false
        }
        val open = getComposingSpanStart(line) >= 0
        // A cursor moved into the line would be out of step with the shell's; a selection stays, for the text that replaces it.
        if (Selection.getSelectionStart(line) == Selection.getSelectionEnd(line)) Selection.setSelection(line, line.length)
        report()
        // A line end, or a control character such as Tab, which the shell may answer with text of its own.
        val lost = forgetNext || now.any { it.isISOControl() } || (now.length > MAX_LINE && !open)
        forgetNext = false
        if (lost) forget()
    }

    private fun report() {
        if (closed) return
        keyboards.updateSelection(
            view,
            Selection.getSelectionStart(line),
            Selection.getSelectionEnd(line),
            getComposingSpanStart(line),
            getComposingSpanEnd(line),
        )
    }

    private companion object {
        /** Longer than any line a person types; past it the text is dropped at the next word. */
        const val MAX_LINE = 1_000
        val BACKSPACE = edits(" ", "").single()
    }
}
