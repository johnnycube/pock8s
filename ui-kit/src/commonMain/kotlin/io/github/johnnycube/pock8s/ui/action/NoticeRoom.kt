package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import io.github.johnnycube.pock8s.ui.overlay.LocalSheetCover

/**
 * The room that the notices of one screen take at its bottom. They are drawn over the screen, so what scrolls under them ends
 * above them ([endsAbove]): its last row can always be brought into view.
 */
@Stable
class NoticeRoom {
    private val heights = mutableStateMapOf<Any, Int>()

    /** Only the tallest counts: notices of two sources stand over each other, not one above the other. */
    internal val height: Int get() = heights.values.maxOrNull() ?: 0

    internal fun taken(by: Any, height: Int) {
        if (height > 0) heights[by] = height else heights -= by
    }
}

/** On a notice, outside its margins: it takes its height of [room] while it is drawn. */
@Composable
fun Modifier.takesRoom(room: NoticeRoom?): Modifier {
    if (room == null) return this
    val source = remember { Any() }
    DisposableEffect(room) { onDispose { room.taken(source, 0) } }
    return onSizeChanged { room.taken(source, it.height) }
}

/** What stands under the notices of [room]: it ends above them, and keeps half of its height at least, as in a low window. */
fun Modifier.endsAbove(room: NoticeRoom): Modifier = layout { measurable, constraints ->
    val cut = if (constraints.hasBoundedHeight) room.height.coerceAtMost(constraints.maxHeight / 2) else 0
    val shorter = constraints.copy(
        minHeight = (constraints.minHeight - cut).coerceAtLeast(0),
        maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight - cut else constraints.maxHeight,
    )
    val content = measurable.measure(shorter)
    layout(content.width, content.height + cut) { content.placeRelative(0, 0) }
}

/** The margin around the notices, and none while there is nothing to say, so that an empty place takes no room. */
internal fun Modifier.noticeMargin(): Modifier = layout { measurable, constraints ->
    val margin = 12.dp.roundToPx()
    val notices = measurable.measure(constraints.offset(-2 * margin, -2 * margin))
    if (notices.height == 0) {
        layout(notices.width, 0) {}
    } else {
        layout(notices.width + 2 * margin, notices.height + 2 * margin) { notices.placeRelative(margin, margin) }
    }
}

/** A sheet is open somewhere in the window. A notice then waits: over the sheet it would hide the buttons at its bottom. */
@Composable
internal fun sheetIsOpen(): Boolean = LocalSheetCover.current?.any == true
