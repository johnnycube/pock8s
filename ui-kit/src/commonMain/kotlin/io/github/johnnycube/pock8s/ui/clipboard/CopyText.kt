package io.github.johnnycube.pock8s.ui.clipboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first

/**
 * Where the app's copy buttons put text. Every copy says whether it may hold a secret: a sensitive copy is hidden from
 * the clipboard preview and from keyboards, and taken off the clipboard again after a while (spec, "Security model").
 * The Android app provides one (`SensitiveClipboard`); without one, both kinds go to the platform clipboard as plain
 * text, which is what desktop tests and the targets without an app see. Either way the text loses the control characters
 * a terminal acts on ([pasteSafe]).
 */
fun interface TextCopier {
    /** False when nothing was copied: the platform refused the text as too large, and the clipboard is as it was. */
    fun copy(text: String, sensitive: Boolean): Boolean

    /**
     * A Secret's value the user asked to copy: exactly these characters, never [pasteSafe]'s version of them, flagged
     * sensitive and cleared like any sensitive copy; or nothing, and false. Nothing longer than [SECRET_COPY_LIMIT] is
     * copied. A copier that cannot promise this copies nothing, which is the default.
     */
    fun copySecret(text: String): Boolean = false

    /**
     * Empties the clipboard, whatever it holds: only on the user's own tap of "Clear the clipboard", offered once after a
     * paste whose text held a Secret's values, never unasked. False when it could not, which is the default.
     */
    fun clearClipboard(): Boolean = false

    /**
     * Each time the clipboard may hold something else than it held: its clip changed (another copy, here or in another
     * app), or the app came back from the background, where the user may have copied elsewhere. The offer to clear a
     * pasted text goes then: it would no longer say what the clipboard holds. Nothing by default.
     */
    val clipboardChanges: Flow<Unit> get() = emptyFlow()

    /**
     * Whether a sensitive copy of the app is still on the clipboard as far as the copier knows: true from such a copy
     * until it is cleared or replaced, here or by another app, or the app locks, whose clear runs then or as soon as the
     * app can read the clipboard. A notice that says when the copy will be cleared goes when this turns false
     * ("Copied…" stayed after the lock had cleared it). A state, not an event, since the lock removes the screens that
     * would hear it. Null when the copier cannot tell, which is the default: the notice stays until dismissed.
     */
    val sensitiveCopyHeld: StateFlow<Boolean>? get() = null
}

/**
 * The longest Secret value a copy puts on the clipboard, in characters. Android hands a clip to the system in one Binder
 * transaction, whose buffer is about 1 MiB for the whole process, and a String travels as UTF-16: 256 Ki characters are
 * 512 KiB, which leaves room for the clip's description and other calls under way. A longer value is not copied at all.
 */
const val SECRET_COPY_LIMIT: Int = 256 * 1024

/** The copier of the app; null means plain copies to the platform clipboard. */
val LocalTextCopier: ProvidableCompositionLocal<TextCopier?> = staticCompositionLocalOf { null }

/**
 * Hears of every copy of [rememberCopyText] and [rememberCopySensitiveText] that the platform refused. The shell provides it and
 * says in its notice that nothing was copied, so that no copy button is silent about it.
 */
val LocalCopyRefused: ProvidableCompositionLocal<() -> Unit> = staticCompositionLocalOf { {} }

/**
 * Copies text that holds no secret: names, `kubectl` commands. False when nothing was copied: a screen that says "Copied" does
 * not say it then. That nothing was copied is said by the shell ([LocalCopyRefused]).
 */
@Composable
fun rememberCopyText(): (String) -> Boolean = rememberCopy(sensitive = false)

/**
 * Copies text that may hold a secret: YAML (Secret data is masked there, but a ConfigMap or an environment variable of a
 * pod is not) and log lines, which carry tokens more often than they should. When in doubt, copy with this. On a target
 * without a [TextCopier] (desktop, iOS today) the copy is plain: nothing flags or clears it there. False when nothing was
 * copied, as with [rememberCopyText].
 */
@Composable
fun rememberCopySensitiveText(): (String) -> Boolean = rememberCopy(sensitive = true)

/**
 * Copies a Secret's value exactly ([TextCopier.copySecret]); false when nothing was copied: the value is longer than
 * [SECRET_COPY_LIMIT], or the platform refused the clip. Without a [TextCopier] nothing is copied: the platform clipboard
 * here would take the value plain, never flagged and never cleared, so a missing copier shows as "could not be copied"
 * instead of as a copy that is less safe than it says.
 */
@Composable
fun rememberCopySecret(): (String) -> Boolean {
    val copier = LocalTextCopier.current
    return remember(copier) {
        if (copier != null) {
            { text -> copier.copySecret(text) }
        } else {
            { _ -> false }
        }
    }
}

/**
 * Calls [onGone] once the sensitive copy a notice speaks of has left the clipboard ([TextCopier.sensitiveCopyHeld] false),
 * at once if it is gone already, as after an unlock that found the screen's old notice. Nothing without a copier that
 * can tell. Compose it only while such a notice shows.
 */
@Composable
fun WhenSensitiveCopyGone(onGone: () -> Unit) {
    val held = LocalTextCopier.current?.sensitiveCopyHeld ?: return
    val current by rememberUpdatedState(onGone)
    LaunchedEffect(held) {
        held.first { !it }
        current()
    }
}

/** Empties the clipboard on the user's tap ([TextCopier.clearClipboard]); false without a [TextCopier] or when it could not. */
@Composable
fun rememberClearClipboard(): () -> Boolean {
    val copier = LocalTextCopier.current
    return remember(copier) { { copier?.clearClipboard() == true } }
}

/**
 * The suspend `Clipboard` API has no common way to build a text entry yet, so the fallback uses the older manager, which
 * every target implements.
 */
@Suppress("DEPRECATION")
@Composable
private fun rememberCopy(sensitive: Boolean): (String) -> Boolean {
    val copier = LocalTextCopier.current
    val clipboard = LocalClipboardManager.current
    val refused by rememberUpdatedState(LocalCopyRefused.current)
    return remember(copier, clipboard, sensitive) {
        if (copier != null) {
            { text -> copier.copy(text, sensitive).also { copied -> if (!copied) refused() } }
        } else {
            { text ->
                clipboard.setText(AnnotatedString(pasteSafe(text)))
                true
            }
        }
    }
}
