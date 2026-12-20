package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_hold_hint
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.WHOLE_MAX_LENGTH
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Hold to confirm (spec, "Production guard rails"): the button fills while it is held and confirms after [holdFor];
 * letting go earlier empties it and confirms nothing. A tap never confirms, so a stray touch on a production sheet does
 * nothing.
 *
 * The hold is timed with `delay`, never with the fill: an animation runs at the device's animator duration scale, and
 * with animations off it ends at once, which turned the first press into a confirmation (review H1). The fill only
 * shows the time.
 *
 * A screen reader cannot hold. Its long press (TalkBack: double tap and hold) is the same deliberate gesture and
 * confirms through the semantics action; a plain double tap does not. A keyboard holds Enter or Space for the same
 * time. [label] names the outcome, for example "Scale deployment". It may carry a name of the cluster, so it is drawn
 * and spoken as untrusted text: a right-to-left override or an invisible character shows as its code point.
 */
@Composable
fun HoldToConfirmButton(
    label: String,
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = true,
    holdFor: Duration = HOLD_TO_CONFIRM,
) {
    val colors = Pock8sTheme.colors
    val fill = if (destructive) MaterialTheme.colorScheme.error else colors.accent
    val onFill = if (destructive) MaterialTheme.colorScheme.onError else colors.onAccent
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val confirm = rememberUpdatedState(onConfirmed)
    val hold = remember { HoldState() }
    val timeout = rememberUpdatedState(holdFor)

    fun press() {
        if (hold.job?.isActive == true) return
        hold.job = scope.launch {
            progress.snapTo(0f)
            val fill = launch { progress.animateTo(1f, tween(timeout.value.inWholeMilliseconds.toInt(), easing = LinearEasing)) }
            delay(timeout.value)
            fill.cancel()
            confirm.value()
        }
    }

    fun release() {
        val run = hold.job ?: return
        hold.job = null
        if (run.isActive) {
            run.cancel()
            scope.launch { progress.animateTo(0f, tween(RELEASE_MILLIS)) }
        } else {
            scope.launch { progress.snapTo(0f) }
        }
    }

    val hint = stringResource(Res.string.guard_hold_hint)
    val spoken = remember(label) { UntrustedString.of(label, WHOLE_MAX_LENGTH).visibleText }
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier
            .defaultMinSize(minHeight = 48.dp, minWidth = 120.dp)
            .clip(shape)
            .background(fill.copy(alpha = 0.25f))
            .semantics {
                role = Role.Button
                contentDescription = spoken
                stateDescription = hint
                onLongClick(spoken) {
                    confirm.value()
                    true
                }
            }
            .onKeyEvent { event ->
                if (event.key !in HOLD_KEYS) return@onKeyEvent false
                when (event.type) {
                    // A held key repeats its key down; press() ignores the repeats while the hold runs.
                    KeyEventType.KeyDown -> press()
                    KeyEventType.KeyUp -> release()
                }
                true
            }
            // Focus that moves on mid-hold takes the key up with it; the hold must not run on and confirm by itself.
            .onFocusChanged { if (!it.isFocused) release() }
            .focusable()
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        press()
                        tryAwaitRelease()
                        release()
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.matchParentSize()) { Box(Modifier.fillMaxHeight().fillMaxWidth(progress.value).background(fill)) }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            WholeUntrustedText(
                label,
                style = MaterialTheme.typography.labelLarge.copy(textAlign = TextAlign.Center),
                color = if (progress.value > 0.5f) onFill else colors.text,
            )
            Text(
                hint,
                style = MaterialTheme.typography.labelSmall,
                color = if (progress.value >
                    0.5f
                ) {
                    onFill
                } else {
                    colors.textMuted
                },
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** One second, as the spec asks: long enough that it is never an accident, short enough to not be a nuisance. */
val HOLD_TO_CONFIRM: Duration = 1.seconds

/** The running hold, shared by the touch and the key path. Not state: nothing draws from it. */
private class HoldState {
    var job: Job? = null
}

private val HOLD_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

private const val RELEASE_MILLIS = 150
