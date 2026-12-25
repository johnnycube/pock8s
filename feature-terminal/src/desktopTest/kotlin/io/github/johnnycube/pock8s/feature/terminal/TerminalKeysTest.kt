package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import io.github.johnnycube.pock8s.terminal.KeyModifiers
import io.github.johnnycube.pock8s.terminal.TerminalKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which keys of a hardware keyboard are the program's and which the terminal's own. */
@OptIn(InternalComposeUiApi::class)
class TerminalKeysTest {
    private fun tab(ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false, type: KeyEventType = KeyEventType.KeyDown) =
        KeyEvent(Key.Tab, type, isCtrlPressed = ctrl, isShiftPressed = shift, isAltPressed = alt)

    @Test
    fun ctrlWithTabIsTheTerminalsOwnAndTabAloneTheShells() {
        assertEquals(FocusDirection.Next, leavesTerminal(tab(ctrl = true)))
        assertEquals(FocusDirection.Previous, leavesTerminal(tab(ctrl = true, shift = true)))
        assertNull(hardwareKey(tab(ctrl = true)))
        assertNull(hardwareKey(tab(ctrl = true, shift = true)))

        listOf(tab(), tab(shift = true), tab(alt = true), tab(ctrl = true, alt = true)).forEach { assertNull(leavesTerminal(it)) }
        assertEquals(TerminalIntent.Key(TerminalKey.Tab, KeyModifiers()), hardwareKey(tab()))
        assertEquals(TerminalIntent.Key(TerminalKey.Tab, KeyModifiers(shift = true)), hardwareKey(tab(shift = true)))
        assertNull(leavesTerminal(tab(ctrl = true, type = KeyEventType.KeyUp)), "once for a press")
    }
}
