package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.positionChangedIgnoreConsumed
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_obscured
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** Whether another app's window was drawn over the touched window, the signature of a tapjacking attempt. */
internal fun interface ObscuredTouches {
    fun isObscured(event: PointerEvent): Boolean
}

/** The platform's flags on a touch; a platform without other apps' windows over this one refuses nothing. */
internal expect fun platformObscuredTouches(): ObscuredTouches

internal val LocalObscuredTouches = staticCompositionLocalOf { platformObscuredTouches() }

const val OBSCURED_TOUCH_TAG: String = "obscured-touch"

/**
 * [content], a control or a block of them whose tap changes or reveals something, refusing every tap while another app's
 * window covers the screen. A drag that scrolls the page or the sheet around it still does, and is no refusal. What acts
 * before the finger lifts, a hold, sets [wholeGesture]: then nothing of the gesture gets through.
 * The refusal says why above the control, until a touch comes through again: a button that does nothing without a word
 * reads as a broken app. [horizontalAlignment] is the end where the buttons stand at the end of their row,
 * so the control stays where it is when the sentence comes; [reasonPadding] sets the sentence in where the content brings
 * its own margin.
 *
 * The confirmations have it built in: every button of `WriteConfirmation` and `DiffConfirmation`, [HoldToConfirmButton]
 * and the button that opens a write window. Put it around the others whose tap is the decision: a write that off
 * production goes out without a sheet (an action, Next, Undo, a forward, a shell, a paste into it), a value
 * revealed, a server's certificate or login trusted, a descriptor put to use. `ObscuredTouchArchitectureTest` lists them all. It is not
 * applied to whole screens on purpose: a screen dimmer sets the same flags and would make the app unusable, while for
 * these controls a refused tap is the safe answer.
 *
 * On Android 12 and newer the app's windows hide other apps' overlays already (`SecureWindowPolicy`); this is the defence
 * for Android 11 and for windows the platform still lets through, another app's picture-in-picture above all: it is
 * another app's window over this one wherever it lies, so these controls refuse until it is closed. The keyboard, the
 * system bars and an accessibility service's overlay are windows the platform trusts and set neither flag, on Android 11
 * as well.
 */
@Composable
fun ObscuredTouchGuard(
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    reasonPadding: PaddingValues = PaddingValues(0.dp),
    wholeGesture: Boolean = false,
    content: @Composable () -> Unit,
) {
    var refused by remember { mutableStateOf(false) }
    val touches = LocalObscuredTouches.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = horizontalAlignment) {
        if (refused) {
            Text(
                stringResource(Res.string.guard_obscured),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.status(HealthState.FAILED),
                modifier = Modifier.padding(reasonPadding).testTag(OBSCURED_TOUCH_TAG).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        val guard = Modifier.rejectObscuredTouches(touches, wholeGesture, onAccepted = { refused = false }, onRejected = { refused = true })
        Box(guard) { content() }
    }
}

/**
 * Drops every touch on this element and its children while another app's window covers the screen, and reports it
 * through [onRejected] so the UI can say why nothing happened. For a screen with its own words for it, the lock screen;
 * [ObscuredTouchGuard] brings its own.
 */
fun Modifier.rejectObscuredTouches(onRejected: () -> Unit): Modifier =
    rejectObscuredTouches(platformObscuredTouches(), wholeGesture = true, onAccepted = {}, onRejected)

/**
 * The check runs in the initial pass, before any child sees the event, and consumes it, so `clickable`, a hold and other
 * gesture detectors below treat the gesture as taken. Without [wholeGesture] it takes only the release, which is what a
 * click waits for, and leaves a finger alone whose move a scrolling parent took: that parent has cancelled the click. One
 * obscured event spoils the whole gesture, so one that becomes obscured halfway does not click either. [onAccepted] comes
 * at the end of a gesture without an obscured event, so what it changes moves nothing under the finger. Of two of these
 * around one control only the outer one reports.
 */
internal fun Modifier.rejectObscuredTouches(
    touches: ObscuredTouches,
    wholeGesture: Boolean,
    onAccepted: () -> Unit,
    onRejected: () -> Unit,
): Modifier = this then ObscuredTouchElement(touches, wholeGesture, onAccepted, onRejected)

private data class ObscuredTouchElement(
    val touches: ObscuredTouches,
    val wholeGesture: Boolean,
    val onAccepted: () -> Unit,
    val onRejected: () -> Unit,
) : ModifierNodeElement<ObscuredTouchNode>() {
    override fun create() = ObscuredTouchNode(this)

    override fun update(node: ObscuredTouchNode) {
        node.now = this
    }
}

/** A node and not a `pointerInput` block: it needs all three passes of each event, and never waits for one of them. */
private class ObscuredTouchNode(var now: ObscuredTouchElement) :
    Modifier.Node(),
    PointerInputModifierNode {
    /** Of the gesture so far: an event of it was obscured, and its refusal was reported. */
    private var obscured = false
    private var reported = false

    /** The fingers whose move a parent took, to scroll. */
    private val scrolling = mutableSetOf<PointerId>()

    /** What of the event in hand was taken before the parents saw it: their scrolling is what is taken after that. */
    private var takenInside: Set<PointerId> = emptySet()

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        val changes = pointerEvent.changes
        when (pass) {
            PointerEventPass.Initial -> {
                if (now.touches.isObscured(pointerEvent)) obscured = true
                if (obscured) refuse(changes)
            }
            PointerEventPass.Main -> takenInside = changes.filter { it.isConsumed }.mapTo(mutableSetOf()) { it.id }
            PointerEventPass.Final -> {
                changes.filter { it.pressed && it.isConsumed && it.positionChangedIgnoreConsumed() && it.id !in takenInside }
                    .mapTo(scrolling) { it.id }
                if (changes.none { it.pressed }) end()
            }
        }
    }

    private fun refuse(changes: List<PointerInputChange>) {
        val refused = changes.filter {
            !it.isConsumed && if (now.wholeGesture) it.pressed || it.previousPressed else it.changedToUp() && it.id !in scrolling
        }
        refused.forEach { it.consume() }
        // One report per gesture, not one per event.
        if (refused.isNotEmpty() && !reported) {
            reported = true
            now.onRejected()
        }
    }

    private fun end() {
        if (!obscured) now.onAccepted()
        reset()
    }

    private fun reset() {
        obscured = false
        reported = false
        scrolling.clear()
        takenInside = emptySet()
    }

    override fun onCancelPointerInput() = reset()

    override fun onDetach() = reset()
}
