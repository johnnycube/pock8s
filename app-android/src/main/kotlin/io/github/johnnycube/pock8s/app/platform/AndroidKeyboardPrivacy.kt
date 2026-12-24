package io.github.johnnycube.pock8s.app.platform

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import io.github.johnnycube.pock8s.feature.terminal.LocalTerminalKeyboard
import io.github.johnnycube.pock8s.ui.input.KeyboardPrivacy
import io.github.johnnycube.pock8s.ui.input.LocalKeyboardPrivacy

/**
 * Asks the keyboard not to learn from or suggest for the text fields it wraps (M4-1): Compose's `KeyboardOptions`
 * has no switch for `IME_FLAG_NO_PERSONALIZED_LEARNING`, so each input session's request is wrapped and the flags are
 * set on its `EditorInfo` after Compose filled it in. A field of keys (`keysOnly`) also gets the input type of a visible
 * password, which keyboards answer with keys alone, as Termux's terminal asks: Gboard honoured the learning flag but not
 * `TYPE_TEXT_FLAG_NO_SUGGESTIONS` and kept its strip in the kind picker and the terminal (emulator check S11). It
 * changes the request to the keyboard only; the field's semantics do not mark it as a password. A keyboard that ignores
 * all of it is outside pock8s's reach, as in every app.
 */
@OptIn(ExperimentalComposeUiApi::class)
object AndroidKeyboardPrivacy : KeyboardPrivacy {
    @Composable
    override fun Private(keysOnly: Boolean, content: @Composable () -> Unit) {
        InterceptPlatformTextInput(
            interceptor = { request, next -> next.startInputMethod(PrivateRequest(request, keysOnly)) },
            content = content,
        )
    }
}

/**
 * Gives every `PrivateKeyboard` below [content] the Android request (A4 security review L1). The app's root wraps all of
 * it, so every screen's private fields, the confirmation sheets' included, get it without providing it themselves. The
 * terminal's own input for Android ([AndroidTerminalKeyboard]) comes with it, so neither can be left out alone.
 */
@Composable
fun ProvideKeyboardPrivacy(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalKeyboardPrivacy provides AndroidKeyboardPrivacy,
        LocalTerminalKeyboard provides AndroidTerminalKeyboard,
        content = content,
    )
}

/**
 * [request], with the keyboard asked for no personalised learning and no suggestions; with [keysOnly], a text field also
 * asks for a visible password's keyboard.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal class PrivateRequest(
    private val request: PlatformTextInputMethodRequest,
    private val keysOnly: Boolean = false,
) : PlatformTextInputMethodRequest by request {
    override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
        val connection = request.createInputConnection(outAttributes)
        applyTo(outAttributes, keysOnly)
        return connection
    }

    companion object {
        fun applyTo(attributes: EditorInfo, keysOnly: Boolean = false) {
            attributes.imeOptions = attributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            if (attributes.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT) {
                attributes.inputType = attributes.inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                // No correction either: Compose sets it from the field's options, which the editor turns off already.
                attributes.inputType = attributes.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT.inv()
                if (keysOnly) {
                    // The variation only: the class and the flags, multi-line for the terminal, stay as Compose set them.
                    attributes.inputType = attributes.inputType and InputType.TYPE_MASK_VARIATION.inv() or
                        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                }
            }
        }
    }
}
