package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import io.github.johnnycube.pock8s.domain.model.NamespaceScope

/** One key press, reduced to what the shortcuts look at. */
data class KeyPress(
    val key: Key,
    val codePoint: Int = 0,
    val ctrl: Boolean = false,
    val meta: Boolean = false,
    val shift: Boolean = false,
    val alt: Boolean = false,
) {
    companion object {
        fun of(event: KeyEvent): KeyPress? = if (event.type != KeyEventType.KeyDown) {
            null
        } else {
            KeyPress(event.key, event.utf16CodePoint, event.isCtrlPressed, event.isMetaPressed, event.isShiftPressed, event.isAltPressed)
        }
    }
}

/**
 * The k9s keys of the shell (spec, "Adaptive layout"): `:` palette, `/` filter, Esc back, `0` all namespaces, `l` logs,
 * Ctrl or Cmd with K for the palette and with 1 to 9 for a cluster. They only see keys no text field consumed, so typing
 * a colon into the palette never reopens it. The app gives Esc to the system's Back, whose handlers include a screen's own.
 *
 * The typed character decides where there is one, because `:` sits on a different key on every layout; the key code is
 * the fallback for keyboards that report no character with a modifier held.
 */
internal object ShellKeys {
    private val digits = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

    fun intentFor(press: KeyPress): ShellIntent? {
        val command = press.ctrl || press.meta
        val char = press.codePoint.takeIf { it > 0 }?.toChar()
        return when {
            command && press.key == Key.K -> ShellIntent.OpenPalette()
            command && press.key in digits -> ShellIntent.SelectClusterAt(digits.indexOf(press.key))
            command || press.alt -> null
            press.key == Key.Escape -> ShellIntent.Back
            char == ':' || (char == null && press.key == Key.Semicolon && press.shift) -> ShellIntent.OpenPalette()
            char == '/' || (char == null && press.key == Key.Slash && !press.shift) -> ShellIntent.OpenPalette(prefill = "/")
            char == '0' || (char == null && press.key == Key.Zero && !press.shift) -> ShellIntent.SelectNamespace(NamespaceScope.All)
            char == 'l' || (char == null && press.key == Key.L && !press.shift) -> ShellIntent.OpenLogs
            else -> null
        }
    }
}
