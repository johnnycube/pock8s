package io.github.johnnycube.pock8s.ui.input

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * What a text field shows, owned by the field. A view model hears of each change and answers later, after other threads
 * and flows: its answer to the last letter but one must not go back into the field, or the letters typed since are lost
 * (seen on an emulator: "deploy shop" became "deoy ").
 *
 * So each change carries a number, higher than any before it, and the model's state says up to which number it has heard
 * ([rememberFieldText], `typed`). While that is older than the field's last change the answer is late and left alone. Once
 * the model has heard it, its text is the truth, whatever it is: the same text back, a normalised one, a completion, a
 * cleared filter. A model that changes the text by itself keeps the number it has.
 *
 * Every field whose value comes from a view model uses it; a field that keeps its text in the composition needs nothing.
 */
class FieldText internal constructor(
    /** For the text field's `value`. */
    val value: TextFieldValue,
    private val onValue: (TextFieldValue) -> Unit,
) {
    val text: String get() = value.text
    val caret: Int get() = value.selection.end

    /** For the text field's `onValueChange`. */
    fun change(new: TextFieldValue) = onValue(new)

    /** Puts [text] into the field as if it was typed, for a key beside the field. */
    fun set(text: String, caret: Int) = change(fieldValue(text, caret))
}

/**
 * [FieldText] for a model that keeps the text alone. [typed] is the number of the last change the model has heard, from the
 * same state as [text]; [onChange] hands it the text and the number of a change. [clean] is what the model makes of a text
 * (digits only, capitals, a length): the very function the model uses, so that nothing it would drop gets into the field.
 */
@Composable
fun rememberFieldText(text: String, typed: Int, clean: (String) -> String = { it }, onChange: (String, Int) -> Unit): FieldText =
    rememberField(text, null, typed, clean) { new, _, edit -> onChange(new, edit) }

/** [FieldText] for a model that keeps the text and the caret. */
@Composable
fun rememberFieldText(
    text: String,
    caret: Int,
    typed: Int,
    clean: (String) -> String = { it },
    onChange: (text: String, caret: Int, edit: Int) -> Unit,
): FieldText = rememberField(text, caret, typed, clean, onChange)

@Composable
private fun rememberField(
    text: String,
    caret: Int?,
    typed: Int,
    clean: (String) -> String,
    onChange: (String, Int, Int) -> Unit,
): FieldText {
    val field = remember { FieldState(text, caret, typed) }
    val currentClean by rememberUpdatedState(clean)
    val send by rememberUpdatedState(onChange)
    val answer = ModelText(text, caret, typed)
    val value = field.shown(answer)
    SideEffect { field.heard(answer) }
    return remember(field, value) {
        FieldText(value) { new -> field.change(new, currentClean)?.let { edit -> send(field.value.text, field.value.selection.end, edit) } }
    }
}

/** The model's word: its text, its caret when it keeps one, and the last change it has heard. */
internal data class ModelText(val text: String, val caret: Int?, val typed: Int)

/** The field's side of [FieldText]: what it shows and the number of its last change. */
internal class FieldState(text: String, caret: Int?, typed: Int) {
    private data class Own(val value: TextFieldValue, val edit: Int)

    private val withCaret = caret != null
    private var own by mutableStateOf(Own(fieldValue(text, caret ?: 0), 0))

    /** The number the model had at its last word. A lower one comes from another model, which has heard nothing yet. */
    private var last = typed

    val value: TextFieldValue get() = own.value

    /** What to show with [answer] as the model's word. Changes nothing, so a composition may ask. */
    fun shown(answer: ModelText): TextFieldValue {
        val own = own
        if (answer.typed < own.edit && answer.typed >= last) return own.value
        val same = own.value.text == answer.text && (answer.caret == null || answer.caret == own.value.selection.end)
        // Without a caret of the model's the field's own stays: at the end, a long name would scroll out at its start.
        return if (same) own.value else fieldValue(answer.text, answer.caret ?: own.value.selection.end)
    }

    /** [answer] is on screen. */
    fun heard(answer: ModelText) {
        val value = shown(answer)
        val edit = if (answer.typed < last) minOf(own.edit, answer.typed) else own.edit
        last = answer.typed
        val next = Own(value, edit)
        if (next != own) own = next
    }

    /** The user's change to [new]: the number to send it with, or null when there is nothing to send. */
    fun change(new: TextFieldValue, clean: (String) -> String): Int? {
        val text = clean(new.text)
        val before = own
        val value = if (text == new.text) new else fieldValue(text, clean(new.text.take(new.selection.end)).length)
        val moved = withCaret && value.selection.end != before.value.selection.end
        if (value.text == before.value.text && !moved) {
            own = before.copy(value = value)
            return null
        }
        return nextEdit().also { own = Own(value, it) }
    }
}

private fun fieldValue(text: String, caret: Int) = TextFieldValue(text, TextRange(caret.coerceIn(0, text.length)))

/**
 * One count for all fields of the app, so that a model with several of them needs a single number, and a field that is
 * composed anew never starts below what its model has heard. Fields change on the main thread only.
 *
 * It holds only as long as the intents reach the model synchronously and in order. A model that hears of change 8 before
 * change 7, through a channel or a coroutine for each, would say 8 with the text of 7, and the field would take it.
 */
private fun nextEdit(): Int = ++edits

private var edits = 0
