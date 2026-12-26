package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.github.johnnycube.pock8s.ui.keys.LocalPaneTitles
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.PaneTitles
import io.github.johnnycube.pock8s.ui.keys.rememberFocusRule
import io.github.johnnycube.pock8s.ui.keys.titleIn
import io.github.johnnycube.pock8s.ui.speech.AnnouncerHost
import io.github.johnnycube.pock8s.ui.speech.rememberAnnouncer
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/**
 * Where one screen or one sheet shows its steps one after the other, as a form, its review and its result: when the [step]
 * changes, the control that was pressed is gone, so the keyboard's focus and a screen reader go to the title of the new step.
 * That is the one shown last with [stepTitle], or else the title of the screen or the sheet; a title that stays the same over
 * two steps needs a `key` for each, as a screen reader says nothing of a node it is on already.
 *
 * The first step moves nothing: the screen or the sheet that opened does that. Null is no step but the time between two, while
 * something is asked or sent: nothing moves then, and the step after it counts as new also where it is the one before.
 *
 * [said] is said once the reader is there, or as soon as it is known: a result that the title does not say. An empty one
 * ends the wait for it.
 *
 * [fromField]: the user came to this [step] by typing in a field that it shows, as when a letter ends the check of a text. The
 * focus and the reader are in that field already, so nothing moves and nothing is said.
 */
@Composable
fun FocusOnStep(step: Any?, said: String? = null, fromField: Boolean = false) {
    val titles = titlesHere() ?: return
    val rule by rememberUpdatedState(rememberFocusRule())
    val reader by rememberUpdatedState(LocalReaderPlace.current)
    val window by rememberUpdatedState(LocalWindowInfo.current)
    val steppedBack by rememberUpdatedState(rememberSteppedBack())
    val focusAfter = LocalFocusAfterOverlay.current
    val result by rememberUpdatedState(said)
    val announcer = rememberAnnouncer()
    val steps = remember(titles) { Steps() }
    if (LocalOverlayFocus.current == null) DisposableEffect(titles) { onDispose { titles.stepped = false } }
    LaunchedEffect(titles, step) {
        if (!steps.isNew(step) || fromField) return@LaunchedEffect
        titles.stepped = true
        if (!rule.moves) return@LaunchedEffect
        withFrameNanos { }
        // At once, or a reader whose control went takes the nearest one, as the button that deletes. Again below, where it
        // did not know the title yet or something was in front of it.
        if (rule.reader && !steppedBack()) titles.request(reader)
        window.untilFocused()
        snapshotFlow { steppedBack() }.first { !it }
        rule.waitUntilKnown()
        // The way back to the control that opened a sheet: that was of the step before.
        focusAfter?.screenChanged()
        titles.request(reader)
        if (rule.reader) snapshotFlow { result }.filterNotNull().first().takeIf { it.isNotEmpty() }?.let(announcer::say)
    }
    AnnouncerHost(announcer)
}

/** On what a step of a screen or a sheet begins with ([FocusOnStep]); a [heading], unless it is a sentence. */
@Composable
fun Modifier.stepTitle(heading: Boolean = true): Modifier =
    (if (heading) semantics { heading() } else this).titleIn(titlesHere()?.steps)

/** Of the sheet this is in, or else of the pane. */
@Composable
private fun titlesHere(): PaneTitles? = LocalOverlayFocus.current?.titles ?: LocalPaneTitles.current

private class Steps {
    private var last: Any? = null
    private var between = false

    fun isNew(step: Any?): Boolean {
        if (step == null) {
            between = last != null
            return false
        }
        return (last != null && (between || last != step)).also {
            last = step
            between = false
        }
    }
}

/** A prompt of the system, as for the PIN, or a menu is a window of its own in front of this one. */
internal suspend fun WindowInfo.untilFocused() {
    snapshotFlow { isWindowFocused }.first { it }
}
