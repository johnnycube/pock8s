package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.logs.generated.Res
import io.github.johnnycube.pock8s.feature.logs.generated.follow
import io.github.johnnycube.pock8s.feature.logs.generated.follow_description
import io.github.johnnycube.pock8s.feature.logs.generated.marker_connection_lost
import io.github.johnnycube.pock8s.feature.logs.generated.marker_pod_added
import io.github.johnnycube.pock8s.feature.logs.generated.marker_pod_removed
import io.github.johnnycube.pock8s.feature.logs.generated.marker_reconnected
import io.github.johnnycube.pock8s.feature.logs.generated.marker_restarted
import io.github.johnnycube.pock8s.feature.logs.generated.marker_resumed
import io.github.johnnycube.pock8s.feature.logs.generated.marker_stream_ended
import io.github.johnnycube.pock8s.feature.logs.generated.new_lines
import io.github.johnnycube.pock8s.feature.logs.generated.open_line
import io.github.johnnycube.pock8s.feature.logs.generated.reason_connection_lost
import io.github.johnnycube.pock8s.feature.logs.generated.reason_forbidden
import io.github.johnnycube.pock8s.feature.logs.generated.reason_no_previous
import io.github.johnnycube.pock8s.feature.logs.generated.reason_not_found
import io.github.johnnycube.pock8s.feature.logs.generated.reason_not_retrievable
import io.github.johnnycube.pock8s.feature.logs.generated.reason_previous_not_yet
import io.github.johnnycube.pock8s.feature.logs.generated.reason_waiting
import io.github.johnnycube.pock8s.feature.logs.generated.source_complete
import io.github.johnnycube.pock8s.feature.logs.generated.source_connecting
import io.github.johnnycube.pock8s.feature.logs.generated.source_failed
import io.github.johnnycube.pock8s.feature.logs.generated.source_hidden
import io.github.johnnycube.pock8s.feature.logs.generated.source_no_previous
import io.github.johnnycube.pock8s.feature.logs.generated.source_not_yet
import io.github.johnnycube.pock8s.feature.logs.generated.source_over_cap
import io.github.johnnycube.pock8s.feature.logs.generated.source_reconnecting
import io.github.johnnycube.pock8s.feature.logs.generated.source_removed
import io.github.johnnycube.pock8s.feature.logs.generated.source_streaming
import io.github.johnnycube.pock8s.feature.logs.generated.source_waiting
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.QuietFocus
import io.github.johnnycube.pock8s.ui.keys.quietFocus
import io.github.johnnycube.pock8s.ui.keys.requestFocusIfThere
import io.github.johnnycube.pock8s.ui.layout.denseRow
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

const val LOG_LIST_TAG = "log-list"
const val FOLLOW_PILL_TAG = "log-follow"
const val FOLLOW_CHIP_TAG = "logs-follow"

private const val ROW_TAG = "log:"

internal fun logRowTag(key: Long): String = "$ROW_TAG$key"

/** Longest part of a line one row draws. The sheet shows all of it; a 16K line must not be laid out on every frame. */
internal const val ROW_LENGTH: Int = 2_000

/** Key of the spacer after the last row: following scrolls to it, so a tall wrapped last line shows its end. */
private const val END_KEY = "end"

/** The two kinds of rows, for the list. */
private const val LINE = 0
private const val MARKER = 1

/** What Page up and Page down scroll by, of the height in view: a little of it stays, so no line is passed over. */
private const val PAGE = 0.9f

/** Room for `HH:mm:ss.SSSZ` when a line has no timestamp, so the text column stays aligned. */
private val NO_TIME = " ".repeat(13)

/**
 * The log, oldest line first and the newest at the bottom. While following, every new batch scrolls to the end. Scrolling
 * towards older lines by hand pauses follow; the pill counts what arrived since and jumps back, and so does scrolling to
 * the very end. Only user input pauses: the list's own scrolling never reaches the nested scroll connection.
 *
 * With wrap off, the whole list scrolls sideways as one, so the columns of tags and times stay aligned.
 *
 * For a keyboard the log is one stop, as poctos's: Tab enters it at the first line on the screen and leaves it from any line,
 * or a log of 5,000 lines would stand between the toolbar and everything after it. Inside, the arrow keys go from line to
 * line, Page up and Page down by what is in view, and Home and End to the ends. A line that has the focus pauses follow,
 * as scrolling back does, or the next batch would carry it out of view; so does a line that a screen reader is on. A full
 * buffer lets go of its oldest lines all the same: the one line that is being read stays, above the others, for as long as
 * the focus or the reader is on it and the log does not follow. The log goes to that line only if it was in sight: who
 * scrolled on from it stays where they are.
 */
@Composable
internal fun LogList(
    state: LogsScreenState,
    onIntent: (LogsIntent) -> Unit,
    wrap: Boolean,
    listState: LazyListState,
    horizontal: Dp,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    // Set at once on the user's scroll, before the ViewModel's state comes back, so a batch in between does not pull
    // the list back to the end under the user's finger.
    var pausedHere by remember { mutableStateOf(false) }
    // The line the keyboard or the screen reader is on, or was last. A new filter begins without one, and so does following.
    var held by remember(state.filter) { mutableStateOf<LogRow.Line?>(null) }
    // The line with the focus, also while its own sheet has it, which gives it back.
    var focused by remember { mutableStateOf<Long?>(null) }
    // Follow from the toolbar or the restored state ends a pause made here.
    LaunchedEffect(state.following) {
        if (!state.following) return@LaunchedEffect
        pausedHere = false
        held = null
    }
    val following = state.following && !pausedHere
    val currentIntent by rememberUpdatedState(onIntent)
    val currentFollowing by rememberUpdatedState(following)
    val connection = remember(listState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f && currentFollowing) {
                    pausedHere = true
                    currentIntent(LogsIntent.Pause)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val towardsEnd = consumed.y + available.y < 0f
                if (source == NestedScrollSource.UserInput && towardsEnd && !currentFollowing && !listState.canScrollForward) {
                    pausedHere = false
                    currentIntent(LogsIntent.Follow)
                }
                return Offset.Zero
            }
        }
    }
    val reader = LocalReaderPlace.current
    val oldest = state.rows.firstOrNull()?.key
    val kept = held?.takeIf { line ->
        !following && oldest != null && line.key < oldest &&
            (focused == line.key || state.selected?.key == line.key || reader.tag == logRowTag(line.key))
    }
    // All in one block of the list: a line that moves into another one is a new control, which the reader is not on.
    val rows = remember(state.rows, kept) { if (kept == null) state.rows else listOf(kept) + state.rows }
    val end = rows.size
    DisposableEffect(kept?.key) {
        // Before the new rows are laid out: what is at the top now went, and the line would go with it.
        if (kept != null && listState.shows(kept.key)) listState.requestScrollToItem(0)
        onDispose {}
    }
    val room = listEndRoom(least = 8.dp, keyboard)
    LaunchedEffect(following, state.rows.lastOrNull()?.key, end, room) {
        if (!following) return@LaunchedEffect
        // Again when the height changes: a list keeps its first line then, and the keyboard would cover the newest ones. And when
        // the room does: it comes back only once the keyboard is gone, and by then the height has stopped changing.
        snapshotFlow { listState.layoutInfo.viewportSize.height }.collect { listState.scrollToItem(end) }
    }
    val highlight = remember(state.filter) {
        state.filter.trim().takeIf { it.isNotEmpty() }?.let { Regex(Regex.escape(it), RegexOption.IGNORE_CASE) }
    }
    val scope = rememberCoroutineScope()
    val modes = LocalInputModeManager.current
    val pause = {
        if (currentFollowing) {
            pausedHere = true
            currentIntent(LogsIntent.Pause)
        }
    }
    val currentRows by rememberUpdatedState(rows)
    LaunchedEffect(reader.tag) {
        val key = reader.tag?.takeIf { it.startsWith(ROW_TAG) }?.removePrefix(ROW_TAG)?.toLongOrNull() ?: return@LaunchedEffect
        val row = currentRows.firstOrNull { it.key == key } ?: return@LaunchedEffect
        if (row is LogRow.Line) held = row
        pause()
    }
    val lineFocused: (LogRow.Line) -> Unit = { row ->
        held = row
        focused = row.key
        // A finger that opens a line gives it no focus; only keys go from line to line.
        if (modes.inputMode == InputMode.Keyboard) pause()
    }
    val currentSelected by rememberUpdatedState(state.selected?.key)
    val lineLeft: (LogRow.Line) -> Unit = { row ->
        // Not for the line's own sheet, which gives the focus back.
        if (focused == row.key && currentSelected != row.key) focused = null
    }
    // A screen reader opened the line: the sheet gives it the focus when it closes.
    LaunchedEffect(state.selected?.key) { state.selected?.let { if (held?.key == it.key) focused = it.key } }
    val before = remember { QuietFocus() }
    val after = remember { QuietFocus() }
    val focus = LocalFocusManager.current
    // The line that takes the focus next: a key can go to one that was far out of view and is laid out only then.
    var landing by remember { mutableStateOf<Long?>(null) }
    val jump: (suspend (List<LogRow>) -> Long?) -> Unit = { to -> scope.launch { landing = to(currentRows) } }
    val lineKeys: (KeyEvent) -> Boolean = keys@{ event ->
        val far: (suspend (List<LogRow>) -> Long?)? = when (event.key) {
            Key.MoveHome -> listState::toFirstLine
            Key.MoveEnd -> listState::toLastLine
            Key.PageUp -> listState::pageUp
            Key.PageDown -> listState::pageDown
            else -> null
        }
        if (far != null) {
            if (event.type == KeyEventType.KeyDown) jump(far)
            return@keys true
        }
        val back = when (event.key) {
            Key.Tab -> event.isShiftPressed
            Key.DirectionUp -> true
            Key.DirectionDown -> false
            else -> return@keys false
        }
        if (event.type == KeyEventType.KeyDown) {
            if (event.key == Key.Tab) (if (back) before else after).request()
            focus.moveFocus(if (back) FocusDirection.Previous else FocusDirection.Next)
        }
        true
    }
    val firstLine = remember(rows) { rows.firstOrNull { it is LogRow.Line }?.key }
    val lastLine = remember(rows) { rows.lastOrNull { it is LogRow.Line }?.key }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.quietFocus(before))
        BoxWithConstraints(Modifier.fillMaxSize().nestedScroll(connection)) {
            val viewport = maxWidth
            val sideways = if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState())
            Box(Modifier.fillMaxSize().then(sideways)) {
                LazyColumn(Modifier.fillMaxHeight().widthIn(min = viewport).testTag(LOG_LIST_TAG), state = listState) {
                    items(rows, key = { it.key }, contentType = { if (it is LogRow.Line) LINE else MARKER }) { row ->
                        val rowModifier = Modifier.widthIn(min = viewport).fillMaxWidth()
                        when (row) {
                            is LogRow.Line -> {
                                val keys = Modifier.onPreviewKeyEvent { event ->
                                    // An arrow at an end of the log is taken and does nothing.
                                    val atEnd = (event.key == Key.DirectionUp && row.key == firstLine) ||
                                        (event.key == Key.DirectionDown && row.key == lastLine)
                                    atEnd || lineKeys(event)
                                }
                                val line = remember { FocusRequester() }
                                if (row.key == landing) {
                                    LaunchedEffect(Unit) {
                                        line.requestFocusIfThere()
                                        landing = null
                                    }
                                }
                                val watched = Modifier.onFocusChanged { if (it.isFocused) lineFocused(row) else lineLeft(row) }
                                LineRow(
                                    row,
                                    state,
                                    wrap,
                                    highlight,
                                    horizontal,
                                    onIntent,
                                    rowModifier.then(keys).then(watched).focusRequester(line),
                                )
                            }
                            is LogRow.Marker -> MarkerRow(row, state, wrap, horizontal, rowModifier)
                        }
                    }
                    item(key = END_KEY) { Spacer(Modifier.height(room)) }
                }
            }
        }
        Box(Modifier.quietFocus(after))
        if (!following) {
            FollowPill(
                state.newLines,
                onClick = {
                    pausedHere = false
                    // The pill goes: the next Tab goes on from where it was.
                    if (modes.inputMode == InputMode.Keyboard) after.request()
                    onIntent(LogsIntent.Follow)
                    scope.launch { listState.scrollToItem(end) }
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            )
        }
    }
}

/** Brings the first line into view; the key of the line that gets the focus, here and below. */
private suspend fun LazyListState.toFirstLine(rows: List<LogRow>): Long? = toLine(rows, rows.indexOfFirst { it is LogRow.Line })

private suspend fun LazyListState.toLastLine(rows: List<LogRow>): Long? = toLine(rows, rows.indexOfLast { it is LogRow.Line })

private suspend fun LazyListState.toLine(rows: List<LogRow>, index: Int): Long? {
    val row = rows.getOrNull(index) ?: return null
    scrollToItem(index)
    return row.key
}

private suspend fun LazyListState.pageUp(rows: List<LogRow>): Long? =
    if (scrollPage(-PAGE)) firstLineInView() else toFirstLine(rows)

private suspend fun LazyListState.pageDown(rows: List<LogRow>): Long? =
    if (scrollPage(PAGE)) firstLineInView() else toLastLine(rows)

/** False when the log ended before the page did: then its last line is the one to go to, or its first. */
private suspend fun LazyListState.scrollPage(pages: Float): Boolean {
    val page = layoutInfo.viewportSize.height * pages
    return abs(scrollBy(page)) >= abs(page) - 1f
}

/** The first line that is whole in view, or the one that fills it. */
private fun LazyListState.firstLineInView(): Long? = layoutInfo.run {
    val lines = visibleItemsInfo.filter {
        it.contentType == LINE && it.offset < viewportEndOffset && it.offset + it.size > viewportStartOffset
    }
    val whole = lines.firstOrNull { it.offset >= viewportStartOffset && it.offset + it.size <= viewportEndOffset }
    (whole ?: lines.firstOrNull())?.key as Long?
}

/** Whether the row [key] was in sight in the last layout; the one with the focus is laid out also where nobody sees it. */
private fun LazyListState.shows(key: Long): Boolean = layoutInfo.run {
    visibleItemsInfo.any { it.key == key && it.offset < viewportEndOffset && it.offset + it.size > viewportStartOffset }
}

/** At least 24 dp high at the normal font size, so two lines are two targets; 48 dp when the user chose large rows. */
@Composable
private fun LineRow(
    row: LogRow.Line,
    state: LogsScreenState,
    wrap: Boolean,
    highlight: Regex?,
    horizontal: Dp,
    onIntent: (LogsIntent) -> Unit,
    modifier: Modifier,
) {
    val open = stringResource(Res.string.open_line)
    Row(
        modifier
            .focusReturnsHere()
            .clickable(onClickLabel = open) { onIntent(LogsIntent.OpenLine(row)) }
            .testTag(logRowTag(row.key))
            .denseRow(3.dp, compact = 24.dp)
            .padding(horizontal = horizontal),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.multiSource) row.style?.let { SourceTagBox(it) }
        if (state.timestamps) {
            Text(
                row.line.timestamp?.let(LogFormat::clock) ?: NO_TIME,
                style = Pock8sTheme.type.monoSmall,
                color = Pock8sTheme.colors.textMuted,
                maxLines = 1,
            )
        }
        UntrustedText(
            row.line.text,
            if (wrap) Modifier.weight(1f) else Modifier,
            style = Pock8sTheme.type.monoSmall,
            maxLength = ROW_LENGTH,
            maxLines = if (wrap) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Clip,
            highlight = highlight,
        )
    }
}

@Composable
private fun MarkerRow(row: LogRow.Marker, state: LogsScreenState, wrap: Boolean, horizontal: Dp, modifier: Modifier) {
    val muted = Pock8sTheme.colors.textMuted
    Row(
        modifier.padding(horizontal = horizontal, vertical = 4.dp).testTag(logRowTag(row.key)),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.multiSource) {
            val style = row.style
            if (style != null) SourceTagBox(style) else Spacer(Modifier.size(TagWidth, 1.dp))
        }
        if (state.timestamps) Text(LogFormat.clock(row.at), style = Pock8sTheme.type.monoSmall, color = muted, maxLines = 1)
        Icon(Pock8sIcons.Info, contentDescription = null, tint = muted, modifier = Modifier.size(14.dp.scaledLikeText()))
        UntrustedText(
            markerText(row),
            if (wrap) Modifier.weight(1f) else Modifier,
            style = Pock8sTheme.type.monoSmall,
            color = muted,
            maxLines = if (wrap) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun markerText(row: LogRow.Marker): String {
    val label = row.source?.label ?: row.pod.orEmpty()
    return when (val marker = row.marker) {
        LogMarker.StreamEnded -> stringResource(Res.string.marker_stream_ended, label)
        LogMarker.ConnectionLost -> stringResource(Res.string.marker_connection_lost, label)
        is LogMarker.ContainerRestarted -> stringResource(Res.string.marker_restarted, label, marker.restarts)
        LogMarker.PodAdded -> stringResource(Res.string.marker_pod_added, row.pod.orEmpty())
        LogMarker.PodRemoved -> stringResource(Res.string.marker_pod_removed, row.pod.orEmpty())
        LogMarker.Resumed -> stringResource(Res.string.marker_resumed)
        LogMarker.Reconnected -> stringResource(Res.string.marker_reconnected)
    }
}

@Composable
private fun FollowPill(newLines: Int, onClick: () -> Unit, modifier: Modifier) {
    val colors = Pock8sTheme.colors
    val shape = RoundedCornerShape(24.dp)
    val description = stringResource(Res.string.follow_description)
    Surface(
        shape = shape,
        color = colors.accent,
        contentColor = colors.onAccent,
        shadowElevation = 6.dp,
        modifier = modifier.testTag(FOLLOW_PILL_TAG),
    ) {
        Row(
            Modifier
                .clip(shape)
                .clickable(onClickLabel = description, role = Role.Button, onClick = onClick)
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Pock8sIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(18.dp.scaledLikeText()))
            Text(
                if (newLines > 0) pluralStringResource(Res.plurals.new_lines, newLines, newLines) else stringResource(Res.string.follow),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

private val TagWidth = 24.dp
private val TagBar = 3.dp

/**
 * The two-character tag of a source, in ink, on a tint of its colour with a bar of it at the edge. The characters carry
 * the identity; the colour only speeds it up, and as text it was too faint on a selected chip in light.
 */
@Composable
internal fun SourceTagBox(style: SourceStyle, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    val mark = colors.source(style.colour)
    Box(
        modifier
            .widthIn(min = TagWidth)
            .clip(RoundedCornerShape(4.dp))
            .background(colors.sourceTint(style.colour))
            .drawBehind { drawRect(mark, size = Size(TagBar.toPx(), size.height)) }
            .padding(start = TagBar + 3.dp, end = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(style.tag, style = Pock8sTheme.type.monoSmall.copy(fontWeight = FontWeight.SemiBold), color = colors.text, maxLines = 1)
    }
}

/** Why a source stopped or waits, in a few words. Includes server text: draw it with `UntrustedText`. */
@Composable
internal fun reasonText(failure: LogFailure): String = when (failure) {
    is LogFailure.Forbidden -> stringResource(Res.string.reason_forbidden, failure.failure.missingPermission())
    LogFailure.NoPreviousContainer -> stringResource(Res.string.reason_no_previous)
    LogFailure.PreviousNotAvailableYet -> stringResource(Res.string.reason_previous_not_yet)
    LogFailure.NotRetrievable -> stringResource(Res.string.reason_not_retrievable)
    LogFailure.NotFound -> stringResource(Res.string.reason_not_found)
    is LogFailure.ConnectionLost -> stringResource(Res.string.reason_connection_lost)
    is LogFailure.WaitingToStart -> failure.reason ?: stringResource(Res.string.reason_waiting)
    is LogFailure.Other -> failureText(failure.failure)
}

internal fun SourceCondition.health(): HealthState = when (this) {
    SourceCondition.STREAMING -> HealthState.HEALTHY
    SourceCondition.CONNECTING, SourceCondition.RECONNECTING, SourceCondition.WAITING, SourceCondition.NOT_YET -> HealthState.PROGRESSING
    SourceCondition.COMPLETE, SourceCondition.HIDDEN, SourceCondition.OVER_CAP -> HealthState.SUSPENDED
    SourceCondition.REMOVED, SourceCondition.NO_PREVIOUS -> HealthState.UNKNOWN
    SourceCondition.FAILED -> HealthState.FAILED
}

@Composable
internal fun SourceCondition.word(): String = stringResource(
    when (this) {
        SourceCondition.STREAMING -> Res.string.source_streaming
        SourceCondition.CONNECTING -> Res.string.source_connecting
        SourceCondition.RECONNECTING -> Res.string.source_reconnecting
        SourceCondition.WAITING -> Res.string.source_waiting
        SourceCondition.NOT_YET -> Res.string.source_not_yet
        SourceCondition.NO_PREVIOUS -> Res.string.source_no_previous
        SourceCondition.COMPLETE -> Res.string.source_complete
        SourceCondition.REMOVED -> Res.string.source_removed
        SourceCondition.FAILED -> Res.string.source_failed
        SourceCondition.HIDDEN -> Res.string.source_hidden
        SourceCondition.OVER_CAP -> Res.string.source_over_cap
    },
)
