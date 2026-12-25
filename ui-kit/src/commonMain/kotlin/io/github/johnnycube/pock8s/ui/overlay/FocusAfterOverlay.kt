package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusRequesterModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.requestFocus
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo

/**
 * Where the keyboard's focus goes when a sheet closes: to the control that had it when the sheet opened, so the keyboard
 * goes on from there. A control takes part with [focusReturnsHere]; the ones of ui-kit do. Without such a control, or once
 * it is gone (a row that scrolled away, a screen that was left), [toShell] gives the focus to the shell's root, so its
 * shortcuts and Esc work.
 *
 * A sheet opened from another one (a confirmation from a list of actions) may outlive it, and its control with it: the
 * focus then goes to the control that opened the first.
 */
class FocusAfterOverlay(private val toShell: () -> Unit) {
    /** The control that has the focus now, while it is one that takes part. */
    internal var focused: Opener? = null

    /** The open sheets, the one opened last at the end: it has the focus. */
    private val sheets = mutableListOf<OpenSheet>()

    internal fun opened(): OpenSheet = OpenSheet(opener = focused, below = sheets.lastOrNull()).also { sheets += it }

    internal fun closed(sheet: OpenSheet) {
        val hadFocus = sheets.lastOrNull() === sheet
        sheets -= sheet
        if (!hadFocus) return
        val back = generateSequence(sheet) { it.below }.any { it.opener?.takeFocus() == true }
        if (!back) toShell()
    }

    /** One open sheet: the control that opened it and the sheet that was open before it. */
    internal class OpenSheet(val opener: Opener?, val below: OpenSheet?)

    /** A control that can get the focus back. */
    internal interface Opener {
        /** False once the control is gone, or where it takes no focus (a finger opened the sheet). */
        fun takeFocus(): Boolean
    }
}

/** Null where a sheet stands alone, as in a test. */
val LocalFocusAfterOverlay = staticCompositionLocalOf<FocusAfterOverlay?> { null }

/** Before the clickable of a control: a sheet that opens while the control has the keyboard's focus gives it back here. */
fun Modifier.focusReturnsHere(): Modifier = this then FocusReturnsHereElement

private data object FocusReturnsHereElement : ModifierNodeElement<FocusReturnsHereNode>() {
    override fun create() = FocusReturnsHereNode()

    override fun update(node: FocusReturnsHereNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "focusReturnsHere"
    }
}

private class FocusReturnsHereNode :
    Modifier.Node(),
    FocusEventModifierNode,
    FocusRequesterModifierNode,
    CompositionLocalConsumerModifierNode,
    FocusAfterOverlay.Opener {
    private var after: FocusAfterOverlay? = null

    override fun onFocusEvent(focusState: FocusState) {
        if (focusState.isFocused) {
            after = currentValueOf(LocalFocusAfterOverlay)
            after?.focused = this
        } else if (after?.focused === this) {
            after?.focused = null
        }
    }

    override fun onDetach() {
        if (after?.focused === this) after?.focused = null
    }

    override fun takeFocus(): Boolean = isAttached && requestFocus()
}
