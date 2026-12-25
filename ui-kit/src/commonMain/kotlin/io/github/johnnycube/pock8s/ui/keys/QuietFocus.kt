package io.github.johnnycube.pock8s.ui.keys

import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged

/**
 * Lets the focus go to a control when the app asks for it, also in touch mode, where Compose gives a button none: a
 * screen reader follows the focus there. A touch on it asks for nothing, and a focus that came by a key ends with the next
 * touch as ever. [only]: nothing but the app gives it the focus, so Tab passes it.
 *
 * Once given it is allowed for as long as it lasts, and by one modifier for good: Compose asks `canFocus` again whenever
 * the modifier is renewed and takes the focus away on a no.
 */
internal class AskedFocus(private val only: Boolean = false) {
    private val requester = FocusRequester()
    private var asked = false
    private var keeps = only

    /** The focus is here itself, not on a control inside. */
    var active = false
        private set

    /** [inTouch]: asked for in touch mode, for a screen reader. */
    fun request(inTouch: Boolean = false): Boolean {
        asked = true
        try {
            if (inTouch) keeps = true
            return requester.requestFocusIfThere()
        } finally {
            asked = false
        }
    }

    fun modifier(onFocused: () -> Unit = {}): Modifier = Modifier
        .focusRequester(requester)
        .onFocusChanged {
            if (it.isFocused && !active) onFocused()
            if (!it.isFocused && active) keeps = only
            active = it.isFocused
        }
        .focusProperties {
            if (asked || (active && keeps)) {
                canFocus = true
            } else if (only) {
                canFocus = false
            }
        }
}

/**
 * A place that can hold the focus without being a stop: the start of a pane or a sheet, so that keys still arrive and
 * the next Tab goes to the first control after it. Tab never stops here, and a screen reader knows nothing of it.
 */
@Stable
class QuietFocus {
    private val focus = AskedFocus(only = true)

    /** The focus is here itself, not on a control inside. */
    internal val active: Boolean get() = focus.active

    fun request(): Boolean = focus.request()

    internal val modifier: Modifier = focus.modifier().focusTarget()
}

fun Modifier.quietFocus(focus: QuietFocus): Modifier = then(focus.modifier)

/**
 * Asks for the focus only of a control that is there after the frame: it may be gone or disabled meanwhile, and a
 * request without a control throws on some Compose versions. Then the focus stays put, and the answer is false.
 */
fun FocusRequester.requestFocusIfThere(): Boolean = try {
    requestFocus()
} catch (_: IllegalStateException) {
    false
}
