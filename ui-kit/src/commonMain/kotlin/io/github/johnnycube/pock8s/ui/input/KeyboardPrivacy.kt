package io.github.johnnycube.pock8s.ui.input

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * How a text field asks the platform's keyboard not to learn from what is typed into it: a keyboard that learns words
 * keeps them on the device and offers them elsewhere, and in the YAML editor they can be a Secret's key, a token or a
 * password typed by mistake (M4-1).
 *
 * The field's own `KeyboardOptions` turn autocorrect and capitals off everywhere. The rest needs the platform: on
 * Android the app provides [LocalKeyboardPrivacy] with an input interceptor that sets `IME_FLAG_NO_PERSONALIZED_LEARNING`
 * and `TYPE_TEXT_FLAG_NO_SUGGESTIONS` on the field's `EditorInfo`. A field of keys rather than words ([Private]'s
 * `keysOnly`) is also given the input type of a visible password, which keyboards answer with keys only: no strip of
 * suggestions and no word held open while it is typed, and often no microphone or clipboard chip either. Other
 * platforms and tests have nothing to set and draw the field as it is.
 *
 * All of it is a request, which a keyboard may follow, follow in part or ignore. On an emulator (13 December 2026) Gboard
 * went into its incognito mode for the first two flags and still showed its strip of suggestions in the kind picker and
 * the terminal; so no text of the app, the guide or the notes says that no suggestions appear.
 */
interface KeyboardPrivacy {
    /**
     * [content]'s text fields, with the keyboard asked not to learn or suggest; with [keysOnly] also asked for a keyboard
     * of keys, for fields that take names, selectors or commands, never prose.
     */
    @Composable
    fun Private(keysOnly: Boolean, content: @Composable () -> Unit)

    companion object {
        /** Asks nothing of the platform: desktop, tests, and every platform without such a flag. */
        val None: KeyboardPrivacy = object : KeyboardPrivacy {
            @Composable
            override fun Private(keysOnly: Boolean, content: @Composable () -> Unit) = content()
        }
    }
}

val LocalKeyboardPrivacy = staticCompositionLocalOf { KeyboardPrivacy.None }

/**
 * [content]'s text fields, with the platform's keyboard asked not to learn or suggest from them ([KeyboardPrivacy]).
 * [keysOnly] asks for a keyboard of keys as well, for a field of names or commands: the pickers' search, the palette,
 * a list's filter and the terminal.
 */
@Composable
fun PrivateKeyboard(keysOnly: Boolean = false, content: @Composable () -> Unit) =
    LocalKeyboardPrivacy.current.Private(keysOnly, content)
