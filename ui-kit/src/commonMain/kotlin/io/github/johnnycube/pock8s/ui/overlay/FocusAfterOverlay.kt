package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusPropertiesModifierNode
import androidx.compose.ui.focus.FocusRequesterModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.requestFocus
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import io.github.johnnycube.pock8s.ui.keys.FocusRule
import io.github.johnnycube.pock8s.ui.keys.ReaderPlace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Where the focus goes when a sheet closes, or a screen that was opened from another: to the control that had it before, so
 * the keyboard goes on from there. A control takes part with [focusReturnsHere]; the ones of ui-kit do. Without such a
 * control, or once it is gone (a row that scrolled away, a screen that was left), [toShell] gives the focus to the shell's
 * root, so its shortcuts and Esc work.
 *
 * A screen reader has a place of its own, which is not the keyboard's focus: after a sheet it is put back on the control it
 * was on ([reader]), or on the screen's title ([toTitle]) if that is gone.
 *
 * A sheet opened from another one (a confirmation from a list of actions) may outlive it, and its control with it: the
 * focus then goes to the control that opened the first.
 *
 * [scope] is that of the composition the sheets are in; without one, as in a test, the reader stays where it is.
 */
class FocusAfterOverlay(
    private val scope: CoroutineScope? = null,
    private val reader: ReaderPlace? = null,
    private val toTitle: () -> Unit = {},
    private val toShell: () -> Unit,
) {
    /** The control that has the focus now, while it is one that takes part. */
    internal var focused: Opener? = null

    /** The controls on the screen that can be found again by their key. */
    internal val keyed = mutableListOf<Opener>()

    /** The open sheets, the one opened last at the end: it has the focus. */
    private val sheets = mutableListOf<OpenSheet>()

    /** The reader is on its way back to the first of these marks that is still there. */
    private var way: Pair<List<Any>, Job>? = null

    internal fun opened(): OpenSheet {
        // A confirmation takes the place of the actions it was chosen from before the reader is back behind them.
        val marks = way?.takeIf { it.second.isActive }?.first ?: listOfNotNull(reader?.mark?.invoke())
        screenChanged()
        return OpenSheet(opener = focused, marks = marks, below = sheets.lastOrNull()).also { sheets += it }
    }

    internal fun closed(sheet: OpenSheet) {
        val hadFocus = sheets.lastOrNull() === sheet
        sheets -= sheet
        if (!hadFocus) return
        val before = generateSequence(sheet) { it.below }
        if (before.none { it.opener?.takeFocus(inTouch = false) == true }) toShell()
        bringReader(before.flatMap { it.marks }.toList())
    }

    /**
     * Where the focus and the reader are now, or are on their way back to, for something that is no sheet and takes them for a
     * while, as a countdown its Cancel. They stay there until [backTo].
     */
    internal fun place(): OpenSheet {
        val marks = way?.takeIf { it.second.isActive }?.first ?: listOfNotNull(reader?.mark?.invoke())
        screenChanged()
        return OpenSheet(opener = focused, marks = marks, below = null)
    }

    /** Back to a [place], or without one, or where that is gone, to the screen. */
    internal fun backTo(place: OpenSheet?) {
        if (place?.opener?.takeFocus(inTouch = false) != true) toShell()
        bringReader(place?.marks.orEmpty(), orTitle = true)
    }

    private fun bringReader(marks: List<Any>, orTitle: Boolean = false) {
        if (scope == null || reader == null || (marks.isEmpty() && !orTitle)) return
        val job = scope.launch {
            // What the sheet covered is in its reach a frame or two after the sheet went.
            repeat(FRAMES_TO_COMPOSE) {
                withFrameNanos { }
                if (marks.any(reader.bring)) return@launch
            }
            toTitle()
        }
        way = marks to job
    }

    /** Another screen came under the sheet that closed: the reader goes to its title and not back. */
    fun screenChanged() {
        way?.second?.cancel()
        way = null
    }

    /**
     * The key of the control a screen is left by, for [returnTo]: the one the reader is on, or that has the keyboard's
     * focus, itself or in a part of it without a key, as a row's info zone. Ask while that screen is still composed.
     */
    fun leftBy(): String? {
        val focused = keyed.lastOrNull { it.focus?.isFocused == true } ?: keyed.lastOrNull { it.focus?.hasFocus == true }
        return reader?.tag ?: focused?.key
    }

    /** Gives the focus to the control with the [key] of [leftBy] on a screen that came back. False if it is not there. */
    suspend fun returnTo(key: String, rule: FocusRule): Boolean {
        rule.waitUntilKnown()
        repeat(FRAMES_TO_COMPOSE) {
            if (keyed.lastOrNull { it.key == key }?.takeFocus(rule.inTouch) == true) return true
            withFrameNanos { }
        }
        return false
    }

    /** One open sheet: the control that opened it, marks of where the reader was, and the sheet that was open before it. */
    internal class OpenSheet(val opener: Opener?, val marks: List<Any>, val below: OpenSheet?)

    /** A control that can get the focus back. */
    internal interface Opener {
        /** Names it on a screen that is composed anew. */
        val key: String?

        /** Of the control or of what is in it. */
        val focus: FocusState?

        /**
         * False once the control is gone. In touch mode a control takes no focus by itself, so a finger that opened a sheet
         * leaves none behind; [inTouch] gives it one all the same, for a screen reader, which follows it.
         */
        fun takeFocus(inTouch: Boolean): Boolean
    }

    private companion object {
        /** A list, or the row in it, is laid out a frame or two after its pane. */
        const val FRAMES_TO_COMPOSE = 5
    }
}

/** Null where a sheet stands alone, as in a test. */
val LocalFocusAfterOverlay = staticCompositionLocalOf<FocusAfterOverlay?> { null }

/**
 * Before the clickable of a control: a sheet that opens while the control has the keyboard's focus gives it back here. With
 * a [key], Back gives it back here too, from a screen this control opened. The key is the control's test tag, by which a
 * screen reader's place is known.
 */
fun Modifier.focusReturnsHere(key: String? = null): Modifier = this then FocusReturnsHereElement(key)

private data class FocusReturnsHereElement(private val key: String?) : ModifierNodeElement<FocusReturnsHereNode>() {
    override fun create() = FocusReturnsHereNode(key)

    override fun update(node: FocusReturnsHereNode) = node.named(key)

    override fun InspectorInfo.inspectableProperties() {
        name = "focusReturnsHere"
        properties["key"] = key
    }
}

private class FocusReturnsHereNode(override var key: String?) :
    Modifier.Node(),
    FocusEventModifierNode,
    FocusRequesterModifierNode,
    FocusPropertiesModifierNode,
    CompositionLocalConsumerModifierNode,
    FocusAfterOverlay.Opener {
    private var after: FocusAfterOverlay? = null

    override var focus: FocusState? = null
        private set

    /** Asked for in touch mode, and kept for as long as the focus is here. */
    private var asked = false

    fun named(key: String?) {
        this.key = key
        after?.keyed?.remove(this)
        if (key != null) after?.keyed?.add(this)
    }

    override fun onAttach() {
        after = currentValueOf(LocalFocusAfterOverlay)
        named(key)
    }

    override fun onFocusEvent(focusState: FocusState) {
        focus = focusState
        if (focusState.isFocused) {
            after?.focused = this
        } else {
            asked = false
            forget()
        }
    }

    private fun forget() {
        if (after?.focused === this) after?.focused = null
    }

    override fun applyFocusProperties(focusProperties: FocusProperties) {
        if (asked) focusProperties.canFocus = true
    }

    override fun onDetach() {
        forget()
        focus = null
        after?.keyed?.remove(this)
        after = null
        asked = false
    }

    override fun takeFocus(inTouch: Boolean): Boolean {
        if (!isAttached) return false
        asked = inTouch
        return requestFocus().also { if (!it) asked = false }
    }
}
