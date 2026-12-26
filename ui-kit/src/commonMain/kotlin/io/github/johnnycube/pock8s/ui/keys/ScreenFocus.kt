package io.github.johnnycube.pock8s.ui.keys

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.johnnycube.pock8s.ui.overlay.outOfReachUnderSheets
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** Whether a focus that moves is seen or heard by anyone: with a keyboard or a screen reader. */
@Stable
class FocusRule internal constructor(private val modes: InputModeManager, val reader: Boolean) {
    val moves: Boolean get() = reader || !inTouch
    val inTouch: Boolean get() = modes.inputMode != InputMode.Keyboard

    /**
     * Android tells a screen reader of a focus only when a control it already knew gets it; it looks for new ones every
     * 100 ms. A keyboard needs no wait.
     */
    suspend fun waitUntilKnown() {
        if (reader) delay(READER_KNOWS)
    }
}

@Composable
fun rememberFocusRule(): FocusRule {
    val modes = LocalInputModeManager.current
    val reader = LocalScreenReader.current
    return remember(modes, reader) { FocusRule(modes, reader) }
}

/**
 * The title of the screen in one pane, where the focus goes when the screen opens. It is the screen's own ([screenTitle]),
 * or for a screen that shows none the one the shell adds ([PaneTitle]); never both, or it would be read twice.
 */
@Stable
class PaneTitles {
    internal var added: TitleFocus? = null
    internal val own = mutableStateListOf<TitleFocus>()

    /** What the steps of a screen that shows one after the other begin with, beside its title. */
    internal val steps = mutableStateListOf<TitleFocus>()

    /** The screen went on from the step it opened with: what the user comes to is the step and no longer the screen. */
    internal var stepped = false

    private val title: TitleFocus? get() = steps.lastOrNull().takeIf { stepped } ?: own.lastOrNull() ?: added

    /** One of the titles has the focus. */
    val active: Boolean get() = (own + steps + listOfNotNull(added)).any { it.focus.active }

    /**
     * Gives the title the focus, and brings the [reader] to it. False where it cannot have it, as under a sheet. The reader is
     * brought there by itself: TalkBack follows a focus, but drops one that comes within a second of a window or a pane that
     * went, as the keyboard and the palette do, and then stays where it was or takes the first button.
     */
    fun request(reader: ReaderPlace? = null): Boolean {
        val title = title ?: return false
        return title.focus.request().also { if (it) reader?.bring?.invoke(title.mark) }
    }
}

/** A title that takes the focus only when the app gives it, and by whose [mark] a screen reader is brought to it. */
internal class TitleFocus {
    val focus = AskedFocus(only = true)
    val mark = ReaderMark()

    /** Before `focusable()`. */
    val modifier: Modifier = Modifier.readerMark(mark).then(focus.modifier())
}

/** The pane a screen is in. Null outside the shell, where a title is only a heading. */
val LocalPaneTitles = staticCompositionLocalOf<PaneTitles?> { null }

/**
 * On the title a screen shows: a heading, and where the focus goes when the screen opens, quietly: no stop for Tab and no
 * ring. Only where the title says where the user is: as the shell would name the screen, or by what it begins with, as Home's
 * **Needs attention** does.
 */
@Composable
fun Modifier.screenTitle(): Modifier = semantics { heading() }.titleIn(LocalPaneTitles.current?.own)

/** On what is shown as one of the [titles] of a pane or a sheet; nothing without them. */
@Composable
internal fun Modifier.titleIn(titles: MutableList<TitleFocus>?): Modifier {
    if (titles == null) return this
    val title = remember(titles) { TitleFocus() }
    DisposableEffect(titles, title) {
        titles += title
        onDispose { titles -= title }
    }
    return then(title.modifier).focusable()
}

/**
 * The title of a screen that shows none of its own: a heading for a screen reader that draws nothing. It lies over the
 * pane's upper edge and is one dp high, as a screen reader passes by what has no size and what something else covers. In the
 * box of the pane before the screen, so that the next Tab goes to the screen's first control.
 */
@Composable
fun BoxScope.PaneTitle(title: String, titles: PaneTitles) {
    if (titles.own.isNotEmpty()) return
    val focus = remember(titles) { TitleFocus() }
    DisposableEffect(titles, focus) {
        titles.added = focus
        onDispose { if (titles.added === focus) titles.added = null }
    }
    Box(
        Modifier
            .align(Alignment.TopStart)
            .zIndex(1f)
            .outOfReachUnderSheets()
            .fillMaxWidth()
            .height(1.dp)
            .semantics {
                contentDescription = title
                heading()
                traversalIndex = -1f
            }
            .then(focus.modifier)
            .focusable(),
    )
}

/** For a screen reader, of the first pane: it goes through the panes in their order and then to the dock or the rail, 0. */
const val PANE_FIRST: Float = -10f

/**
 * For what stands above the panes and is no part of one, as a notice of the shell on an expanded window: a screen reader comes to it
 * before the first pane, as the eye does. A group, as Compose sorts only those and what is a stop itself.
 */
fun Modifier.readBeforePanes(): Modifier = semantics {
    isTraversalGroup = true
    traversalIndex = PANE_FIRST - 1
}

private val READER_KNOWS = 300.milliseconds
