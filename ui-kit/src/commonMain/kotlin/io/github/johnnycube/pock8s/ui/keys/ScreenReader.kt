package io.github.johnnycube.pock8s.ui.keys

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics

/** A screen reader that moves by touch is on (TalkBack). The root of the app provides it. */
val LocalScreenReader = staticCompositionLocalOf { false }

/**
 * Where the screen reader is. It gives a control a focus of its own, which Compose does not show: the app hears of it and
 * tells it here ([at], [left]), and sets the two hooks [mark] and [bring]; a screen only reads and calls. Without an app,
 * as in a test, the reader is nowhere and nothing is brought back.
 *
 * It knows the app's own window only. A menu or a dialog is a window of its own: while the reader is in one, [tag] says
 * nothing of it and [mark] finds no control there, so take the mark before one opens. The app's sheets are in its window.
 */
@Stable
class ReaderPlace {
    /** The test tag of the control the reader is on; null on a control without one, or where the reader is nowhere. */
    var tag: String? by mutableStateOf(null)
        private set

    /** The reader came to the control [tag]. */
    fun at(tag: String?) {
        this.tag = tag
    }

    /** The reader let go of its control, and is on nothing until it comes to the next. */
    fun left() {
        tag = null
    }

    /**
     * A mark of the control the reader is on now, with a tag or not, to [bring] it back to; null where it is on none. It
     * holds as long as that control is composed: a screen that was left and is composed again has new controls.
     */
    var mark: () -> Any? = { null }

    /**
     * Puts the reader on the control of a [mark], one [mark] gave or the [ReaderMark] of a title. False where that control is
     * gone or out of the reader's reach.
     */
    var bring: (mark: Any) -> Boolean = { false }
}

/** Names one place on the screen, a title, for [ReaderPlace.bring]. The node carries it as [ReaderMarked]. */
class ReaderMark internal constructor()

val ReaderMarked = SemanticsPropertyKey<ReaderMark>("ReaderMarked")

private var SemanticsPropertyReceiver.marked: ReaderMark by ReaderMarked

internal fun Modifier.readerMark(mark: ReaderMark): Modifier = semantics { marked = mark }

/** The root of the app provides it; without an app, as in a test, one where the reader is nowhere. */
val LocalReaderPlace = staticCompositionLocalOf { ReaderPlace() }
