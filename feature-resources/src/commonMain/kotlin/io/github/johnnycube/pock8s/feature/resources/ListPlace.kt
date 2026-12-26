package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.Constraints
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import kotlin.math.roundToInt

/** The key the user has asked to sort by, while the rows do not have that order yet, and the rows shown last. */
internal class ListOrder {
    var asked: SortKey? = null
    var rows: List<RowModel>? = null
    var sort: SortOrder? = null
    var note: Boolean = false
}

/**
 * Keeps a list at its top when its order changes. A lazy list holds on to the row it shows first, by its key, and goes
 * where that row goes: after a new sort the largest user stood above the window, and so it did when a list sorted by usage
 * was drawn before its first values, by name, and those came a moment later.
 *
 * A list at its top therefore stays there, whatever comes in above its first row, and a sort the user asked for shows the
 * top from anywhere, with its header. A list scrolled away from the top keeps its place, and a scroll that runs is not
 * disturbed.
 */
@Composable
internal fun KeepTop(state: ResourceListState, listState: LazyListState, order: ListOrder, header: HeaderPlace) {
    // After the composition with the new rows and before they are measured, so no frame shows the old place.
    SideEffect {
        if (state.content != ListContent.Rows) return@SideEffect
        val note = state.usage?.let(::hasUsageNote) ?: false
        val first = order.rows == null
        val changed = order.rows !== state.rows || order.note != note
        val newSort = !first && order.sort != state.sort
        // Only the order asked for: another one, such as by name for a column that is gone, is not the user's.
        val sorted = newSort && order.asked == state.sort.key
        val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 && !listState.isScrollInProgress
        if (sorted || (changed && !first && atTop)) listState.requestScrollToItem(0)
        if (sorted) header.show()
        if (newSort) order.asked = null
        order.rows = state.rows
        order.sort = state.sort
        order.note = note
    }
}

/** How far a header that scrolls away ([HeaderOverList]) has left, in pixels. */
@Stable
internal class HeaderPlace(hidden: Float = 0f) {
    var hidden by mutableFloatStateOf(hidden)

    fun show() {
        hidden = 0f
    }

    companion object {
        val Saver: Saver<HeaderPlace, Float> = Saver(save = { it.hidden }, restore = { HeaderPlace(it) })
    }
}

/**
 * Brings the header back when it names another list. What appears in it below, the bar of an unreachable cluster or the
 * polled note, is seen without that: only as much has left as the header was high before.
 */
@Composable
internal fun ShowHeaderFor(kind: String, scope: NamespaceScope, header: HeaderPlace) {
    val seen = remember { arrayOf<Any>(kind, scope) }
    SideEffect {
        if (seen[0] != kind || seen[1] != scope) header.show()
        seen[0] = kind
        seen[1] = scope
    }
}

/**
 * [header] over [content]. Where the header takes more than [MOST_HEADER] of the height, as on a phone held sideways or in
 * large text there, it scrolls away with the content and comes back when the content is at its top again; a drag on the
 * header or on a content that does not scroll moves it too. Elsewhere it stays.
 *
 * While it can leave, the whole is a scrolling container to a screen reader, whose range says that a part is above.
 */
@Composable
internal fun HeaderOverList(
    header: @Composable () -> Unit,
    place: HeaderPlace,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var headerHeight by remember { mutableIntStateOf(0) }
    var scrolls by remember { mutableStateOf(false) }
    // Positive takes the header away.
    val scroll = rememberScrollableState { delta ->
        val before = if (scrolls) place.hidden.coerceAtMost(headerHeight.toFloat()) else 0f
        val after = if (scrolls) (before + delta).coerceIn(0f, headerHeight.toFloat()) else 0f
        if (scrolls) place.hidden = after
        after - before
    }
    val connection = remember(scroll) {
        object : NestedScrollConnection {
            // Away before the content moves. Back only with what the content leaves over, which the scrollable below takes.
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (available.y < 0f) Offset(0f, -scroll.dispatchRawDelta(-available.y)) else Offset.Zero
        }
    }
    Layout(
        contents = listOf(header, content),
        modifier = modifier
            .clipToBounds()
            .then(
                if (!scrolls) {
                    Modifier
                } else {
                    Modifier.semantics {
                        verticalScrollAxisRange = ScrollAxisRange(
                            value = { place.hidden.coerceAtMost(headerHeight.toFloat()) },
                            maxValue = { headerHeight.toFloat() },
                        )
                        scrollBy { _, y -> scroll.dispatchRawDelta(y) != 0f }
                    }
                },
            )
            .scrollable(scroll, Orientation.Vertical, enabled = scrolls, reverseDirection = true)
            .nestedScroll(connection),
    ) { (headerPart, contentPart), constraints ->
        val head = headerPart.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
        val height = head.sumOf { it.height }
        headerHeight = height
        scrolls = height > constraints.maxHeight * MOST_HEADER
        val away = if (scrolls) place.hidden.roundToInt().coerceIn(0, height) else 0
        val shown = minOf(height - away, constraints.maxHeight)
        val body = contentPart.map { it.measure(Constraints.fixed(constraints.maxWidth, constraints.maxHeight - shown)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            var y = -away
            head.forEach {
                // In front, so that a row half under it takes nothing of its buttons' reach (keepsReach).
                it.placeRelative(0, y, zIndex = 1f)
                y += it.height
            }
            body.forEach { it.placeRelative(0, shown) }
        }
    }
}

/** The share of the height a header may take and stay: more than an upright phone's does at twice the font size. */
private const val MOST_HEADER = 0.42f
