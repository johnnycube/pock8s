package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.chips.shapedIndication
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_hold_hint
import io.github.johnnycube.pock8s.ui.resources.guard_hold_ready
import io.github.johnnycube.pock8s.ui.resources.guard_hold_running
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.WHOLE_MAX_LENGTH
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.OnSlab
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Hold to confirm (spec, "Production guard rails"): the button fills while it is held for [holdFor], then says "Let go to
 * confirm", and the release confirms. A tap never does, and letting go earlier empties the button and confirms nothing.
 *
 * Only the release confirms, and only by the times the platform stamped on the press and on the release: the release must
 * be stamped [holdFor] or more after the press. A busy phone hands a release over late, and a timer that confirmed would be
 * ahead of it (seen in poctos 0.6.0: Enter let go after 0.922 s sent a reboot). The timer here fills the button and
 * changes its words, nothing else. It runs on `delay`, never on the fill, which ends at once with the device's animations
 * off. Without a time on either event, or with the release before the press, nothing is confirmed.
 *
 * Every other end confirms nothing, after the second too: a release the platform canceled, a finger that left the button
 * or began a scroll, a second finger on the button, another key, another mouse button, a key and a finger at once, a lost
 * focus of the button (for a key) or of the window (the background, a system prompt, the screen going off), another
 * [label], and a button that is gone (a lock removes the screen). The press has to start over then. A touch may begin a
 * hold in a window without the focus, as the touch that brings the focus to a window in split screen reaches it first;
 * the button gets ready and its release confirms only with the window focused. A key down that repeats a held key begins
 * nothing when its press began before the button and the window had the focus: on another control or in another window.
 * One that began after does begin a hold, from the repeat on, since Android may take the first key down after a touch to
 * leave touch mode. A new press of the key that holds means its release was lost, and it ends the hold. A key held on
 * after its hold ended begins nothing with its repeats: the press that a hold here already met has to start over too.
 *
 * Each step of a hold is said in a polite live region; at rest the button is none, or it would be read before the title of the
 * question it belongs to as soon as it is there. A screen reader cannot hold. Its long press (TalkBack: double tap and hold)
 * is the same deliberate gesture and confirms once through the semantics action; it ends a hold by touch that came with
 * it, so one gesture confirms once. A plain double tap does not confirm. A keyboard holds Enter, Space or the D-pad centre,
 * judged by its key times ([KeyStamps]). [label] names the outcome, for example "Scale deployment". It may carry a name of
 * the cluster, so it is drawn and spoken as untrusted text: a right-to-left override or an invisible character shows as
 * its code point. A touch while another app's window covers the screen begins and confirms nothing ([ObscuredTouchGuard]).
 */
@Composable
fun HoldToConfirmButton(
    label: String,
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = true,
    holdFor: Duration = HOLD_TO_CONFIRM,
) = ObscuredTouchGuard(wholeGesture = true) { HoldButton(label, onConfirmed, modifier, destructive, holdFor) }

@Composable
private fun HoldButton(label: String, onConfirmed: () -> Unit, modifier: Modifier, destructive: Boolean, holdFor: Duration) {
    val colors = Pock8sTheme.colors
    val fill = if (destructive) MaterialTheme.colorScheme.error else colors.accent
    val onFill = if (destructive) MaterialTheme.colorScheme.onError else colors.onAccent
    val scope = rememberCoroutineScope()
    val stamps = LocalKeyStamps.current
    val window = LocalWindowInfo.current
    val surroundings = rememberUpdatedState(Surroundings(label, holdFor, window, stamps, onConfirmed))
    val hold = remember { Hold(scope) { surroundings.value } }
    // What ended a hold elsewhere also empties the button; the release does not wait for this, see Hold.release.
    LaunchedEffect(label, window.isWindowFocused) { hold.endIfDisturbed() }
    // Seen a frame late at most: a press counts as begun here only after that, never earlier.
    LaunchedEffect(window.isWindowFocused) { hold.windowFocusedSince = if (window.isWindowFocused) stamps.now() else null }

    val hint = stringResource(Res.string.guard_hold_hint)
    val running = stringResource(Res.string.guard_hold_running)
    val ready = stringResource(Res.string.guard_hold_ready)
    val words = when (hold.phase) {
        HoldPhase.IDLE -> hint
        HoldPhase.RUNNING -> running
        HoldPhase.READY -> ready
    }
    val spoken = remember(label) { UntrustedString.of(label, WHOLE_MAX_LENGTH).visibleText }
    val shape = RoundedCornerShape(20.dp)
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .defaultMinSize(minHeight = 48.dp, minWidth = 120.dp)
            .clip(shape)
            .background(colors.holdGround(fill))
            // Above the fill, so the focus stays visible while the button is held.
            .indication(interactions, shapedIndication(shape))
            // One stop: the words drawn in it are the description and the state.
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = spoken
                stateDescription = words
                if (hold.phase != HoldPhase.IDLE) liveRegion = LiveRegionMode.Polite
                onLongClick(spoken) {
                    hold.end()
                    surroundings.value.confirm()
                    true
                }
            }
            .onKeyEvent { hold.onKey(it, stamps) }
            // Focus that moves on mid-hold takes the key up with it; a finger does not depend on the focus.
            .onFocusChanged {
                hold.buttonFocusedSince = if (it.isFocused) stamps.now() else null
                if (!it.isFocused) hold.endKeyPress()
            }
            .focusable(interactionSource = interactions)
            .pointerInput(hold) { holdByTouch(hold) },
        contentAlignment = Alignment.CenterStart,
    ) {
        val steps = listOf(hint, running, ready)
        Box(Modifier.clearAndSetSemantics {}) { HoldWords(label, steps, words) }
        // The fill's edge runs through the middle of the words, and no ink is readable on both sides of it. So the same
        // words stand on the fill once more in its own ink, and both are cut off where the fill ends.
        Box(
            Modifier.matchParentSize().clearAndSetSemantics {}.drawWithContent {
                val filled = size.width * hold.progress.value
                val start = if (layoutDirection == LayoutDirection.Rtl) size.width - filled else 0f
                clipRect(left = start, right = start + filled) {
                    drawRect(fill)
                    this@drawWithContent.drawContent()
                }
            },
            contentAlignment = Alignment.CenterStart,
        ) { OnSlab(onFill) { HoldWords(label, steps, words) } }
    }
}

/** The outcome, and under it in small letters the one of [steps] that is due now, [words]. Both are ink, as on every tint. */
@Composable
private fun HoldWords(label: String, steps: List<String>, words: String) {
    val ink = Pock8sTheme.colors.text
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        WholeUntrustedText(label, style = MaterialTheme.typography.labelLarge.copy(textAlign = TextAlign.Center), color = ink)
        // Room for every step's words from the start: the button must not change its size under the finger that holds it.
        Box(contentAlignment = Alignment.Center) {
            steps.forEach { step ->
                Text(
                    step,
                    if (step == words) Modifier else Modifier.alpha(0f),
                    style = MaterialTheme.typography.labelSmall,
                    color = ink,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** One second, as the spec asks: long enough that it is never an accident, short enough to not be a nuisance. */
val HOLD_TO_CONFIRM: Duration = 1.seconds

private enum class HoldPhase { IDLE, RUNNING, READY }

/**
 * What a hold is measured against, as it is now. The window's focus is read live: a release that comes before the next
 * frame after the window lost it must not confirm.
 */
private class Surroundings(
    val label: String,
    val holdFor: Duration,
    private val window: WindowInfo,
    val stamps: KeyStamps,
    val confirm: () -> Unit,
) {
    val windowFocused: Boolean get() = window.isWindowFocused
}

/** One press at a time, by a key or by a finger. Remembered, so a recomposition mid-hold keeps it. */
private class Hold(private val scope: CoroutineScope, private val now: () -> Surroundings) {
    /** [by] is the key or the finger, [at] the platform's time of its press, [label] the question it began with. */
    private class Press(val by: Any, val at: Long?, val label: String)

    private var press: Press? = null
    private var timer: Job? = null

    /** Since when the button and the window have the focus, on the clock of the key stamps; null without it or a clock. */
    var buttonFocusedSince: Long? = null
    var windowFocusedSince: Long? = null

    /** When the last hold ended, on the clock of the key stamps: a press that began before met this button already. */
    private var lastEndedAt: Long? = null
    val progress = Animatable(0f)
    var phase by mutableStateOf(HoldPhase.IDLE)
        private set

    fun begin(by: Any, at: Long?) {
        // A finger on a button held by a key, or the other way round: neither is a clear act.
        if (press != null) return end()
        val around = now()
        // A key comes only to the focused window. A touch may come first and bring the focus; the release asks for it.
        if (by is Key && !around.windowFocused) return
        press = Press(by, at, around.label)
        phase = HoldPhase.RUNNING
        timer?.cancel()
        timer = scope.launch {
            progress.snapTo(0f)
            val filling = launch { progress.animateTo(1f, tween(around.holdFor.inWholeMilliseconds.toInt(), easing = LinearEasing)) }
            // Not the fill: with the device's animations off it ends at once. It only changes the words, never confirms.
            delay(around.holdFor)
            filling.cancel()
            // A touch in a window that never got the focus: its release would confirm nothing, so the button does not say so.
            if (!now().windowFocused) return@launch end()
            progress.snapTo(1f)
            phase = HoldPhase.READY
        }
    }

    /** The plain release of [by], stamped [at]: the only thing that confirms. */
    fun release(by: Any, at: Long?) {
        val begun = press?.takeIf { it.by == by } ?: return
        val around = now()
        val whole = begun.at != null && at != null && at - begun.at >= around.holdFor.inWholeMilliseconds
        val confirms = whole && begun.label == around.label && around.windowFocused
        end()
        if (confirms) around.confirm()
    }

    /** Ends the hold, if [by] holds it, without confirming. */
    fun end(by: Any? = press?.by) {
        if (press == null || press?.by != by) return
        press = null
        lastEndedAt = now().stamps.now()
        timer?.cancel()
        phase = HoldPhase.IDLE
        timer = scope.launch { progress.animateTo(0f, tween(RELEASE_MILLIS)) }
    }

    fun endKeyPress() {
        if (press?.by is Key) end()
    }

    fun endIfDisturbed() {
        val around = now()
        if (press?.label != around.label || !around.windowFocused) end()
    }

    fun onKey(event: KeyEvent, stamps: KeyStamps): Boolean {
        val down = event.type == KeyEventType.KeyDown
        if (event.key !in HOLD_KEYS) {
            if (down) end()
            return false
        }
        val stamp = stamps.of(event)
        when (event.type) {
            KeyEventType.KeyDown -> when {
                // The repeats of this hold.
                stamp.repeat && press != null -> Unit
                // A press whose first key down never came here; it counts from this repeat on.
                stamp.repeat && begunHere(stamp) -> begin(event.key, stamp.time)
                // The repeats of a press that began on another control or in another window.
                stamp.repeat -> Unit
                // A new press while one runs: a second key, a key beside a finger, or a release that was lost.
                press != null -> end()
                else -> begin(event.key, stamp.time)
            }
            KeyEventType.KeyUp -> if (stamp.canceled) end(event.key) else release(event.key, stamp.time)
        }
        return true
    }

    /**
     * The key went down after the button and the window got the focus. Android may take the first key down after a touch
     * to leave touch mode (ViewRootImpl's navigation keys: Enter, Space, the D-pad centre), and then only the repeats come.
     * It also went down after the last hold here ended: a press that a hold already met starts over, its repeats begin
     * nothing, whatever ended that hold.
     */
    private fun begunHere(stamp: KeyStamp): Boolean {
        val pressed = stamp.pressed ?: return false
        val button = buttonFocusedSince ?: return false
        val window = windowFocusedSince ?: return false
        val ended = lastEndedAt
        return pressed > button && pressed > window && (ended == null || pressed > ended)
    }
}

private suspend fun PointerInputScope.holdByTouch(hold: Hold) = awaitEachGesture {
    val down = awaitFirstDown()
    if (otherMouseButton(down)) return@awaitEachGesture
    down.consume()
    hold.begin(down.id, down.uptimeMillis)
    try {
        val up = awaitPlainUp(down.id) ?: return@awaitEachGesture
        up.consume()
        hold.release(down.id, up.uptimeMillis)
    } finally {
        // Ends the hold also when the button goes away mid-touch. A canceled touch does not stop this coroutine: Compose
        // hands it over as a release that is already consumed, stamped with the time of the last move, which may be a
        // second after the press. awaitPlainUp turns that down; it must keep asking `changedToUp`, which sees the consumption.
        hold.end(down.id)
    }
}

/** The finger lifted from the button it never left, alone, or null when anything else ended the touch. */
private suspend fun AwaitPointerEventScope.awaitPlainUp(finger: PointerId): PointerInputChange? {
    while (true) {
        val changes = awaitPointerEvent().changes
        val change = changes.firstOrNull { it.id == finger }
        val another = changes.any { it.id != finger && (it.pressed || it.previousPressed) }
        if (change == null || another || leftTheButton(change) || otherMouseButton(change)) return null
        // Not changedToUpIgnoreConsumed: a canceled touch comes as a consumed release (AndroidHoldTouchTest).
        if (change.changedToUp()) return change
        // Consumed: a scroll took it, or the platform canceled it, which Compose reports as a consumed release.
        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) return null
    }
}

/** A mouse holds with its primary button alone; a finger and a stylus have none. */
private fun AwaitPointerEventScope.otherMouseButton(change: PointerInputChange): Boolean =
    change.type == PointerType.Mouse && change.pressed &&
        currentEvent.buttons.run { !isPrimaryPressed || isSecondaryPressed || isTertiaryPressed }

/** A busy phone hands several moves over as one, so the places between count too. */
private fun AwaitPointerEventScope.leftTheButton(change: PointerInputChange): Boolean {
    val padding = extendedTouchPadding
    return change.isOutOfBounds(size, padding) || change.historical.any { between ->
        val place = between.position
        place.x < -padding.width || place.x > size.width + padding.width || place.y < -padding.height ||
            place.y > size.height + padding.height
    }
}

private val HOLD_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

private const val RELEASE_MILLIS = 150
