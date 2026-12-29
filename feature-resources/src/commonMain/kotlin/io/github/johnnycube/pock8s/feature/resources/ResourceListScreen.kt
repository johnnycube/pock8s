package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.apply_not_in_demo
import io.github.johnnycube.pock8s.feature.resources.generated.descriptor_unread
import io.github.johnnycube.pock8s.feature.resources.generated.descriptors_not_loaded
import io.github.johnnycube.pock8s.feature.resources.generated.detail_nothing_to_open_empty
import io.github.johnnycube.pock8s.feature.resources.generated.detail_nothing_to_open_failed
import io.github.johnnycube.pock8s.feature.resources.generated.detail_nothing_to_open_title
import io.github.johnnycube.pock8s.feature.resources.generated.detail_placeholder
import io.github.johnnycube.pock8s.feature.resources.generated.detail_placeholder_title
import io.github.johnnycube.pock8s.feature.resources.generated.dismiss
import io.github.johnnycube.pock8s.feature.resources.generated.drill_failed
import io.github.johnnycube.pock8s.feature.resources.generated.empty
import io.github.johnnycube.pock8s.feature.resources.generated.empty_body
import io.github.johnnycube.pock8s.feature.resources.generated.empty_selector
import io.github.johnnycube.pock8s.feature.resources.generated.empty_selector_body
import io.github.johnnycube.pock8s.feature.resources.generated.failed_title
import io.github.johnnycube.pock8s.feature.resources.generated.filter_clear
import io.github.johnnycube.pock8s.feature.resources.generated.filtered_empty
import io.github.johnnycube.pock8s.feature.resources.generated.filtered_empty_body
import io.github.johnnycube.pock8s.feature.resources.generated.forbidden_counter
import io.github.johnnycube.pock8s.feature.resources.generated.forbidden_title
import io.github.johnnycube.pock8s.feature.resources.generated.header_cpu
import io.github.johnnycube.pock8s.feature.resources.generated.header_memory
import io.github.johnnycube.pock8s.feature.resources.generated.hidden_by_filter
import io.github.johnnycube.pock8s.feature.resources.generated.list_apply_yaml
import io.github.johnnycube.pock8s.feature.resources.generated.list_title_spoken
import io.github.johnnycube.pock8s.feature.resources.generated.name_copied
import io.github.johnnycube.pock8s.feature.resources.generated.polled_note
import io.github.johnnycube.pock8s.feature.resources.generated.polled_refresh
import io.github.johnnycube.pock8s.feature.resources.generated.row_count
import io.github.johnnycube.pock8s.feature.resources.generated.row_count_of
import io.github.johnnycube.pock8s.feature.resources.generated.sort_age
import io.github.johnnycube.pock8s.feature.resources.generated.sort_ascending
import io.github.johnnycube.pock8s.feature.resources.generated.sort_current
import io.github.johnnycube.pock8s.feature.resources.generated.sort_descending
import io.github.johnnycube.pock8s.feature.resources.generated.sort_health
import io.github.johnnycube.pock8s.feature.resources.generated.sort_label
import io.github.johnnycube.pock8s.feature.resources.generated.sort_lost
import io.github.johnnycube.pock8s.feature.resources.generated.sort_name
import io.github.johnnycube.pock8s.feature.resources.generated.unreachable_banner
import io.github.johnnycube.pock8s.feature.resources.generated.unreachable_retry
import io.github.johnnycube.pock8s.feature.resources.generated.unreachable_title
import io.github.johnnycube.pock8s.ui.access.CommandText
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.action.ActionFlowHost
import io.github.johnnycube.pock8s.ui.action.ActionStep
import io.github.johnnycube.pock8s.ui.action.NoticeRoom
import io.github.johnnycube.pock8s.ui.action.endsAbove
import io.github.johnnycube.pock8s.ui.action.takesRoom
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.ButtonProgress
import io.github.johnnycube.pock8s.ui.activity.SkeletonLine
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.activity.rememberRetryHold
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText
import io.github.johnnycube.pock8s.ui.descriptor.DescriptorBadge
import io.github.johnnycube.pock8s.ui.empty.EmptyPane
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureAdvice
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.kubectl
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.LocalPaneTitles
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.ActionBesideOrBelow
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalPaneWish
import io.github.johnnycube.pock8s.ui.layout.PaneSplit
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.layout.typingInLittleHeight
import io.github.johnnycube.pock8s.ui.metrics.usageNoteText
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.overlay.StaysInReach
import io.github.johnnycube.pock8s.ui.overlay.outOfReachUnderSheets
import io.github.johnnycube.pock8s.ui.speech.AnnounceOn
import io.github.johnnycube.pock8s.ui.speech.ConnectionAnnouncer
import io.github.johnnycube.pock8s.ui.speech.spokenAge
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.speech.withoutFullStop
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.EarlierContent
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

internal const val LIST_TAG = "resource-list"
internal const val DETAIL_PANE_TAG = "detail-pane"
internal const val LIST_PANE_TAG = "list-pane"
internal const val RETRY_TAG = "list-retry"
internal const val POLLED_NOTE_TAG = "list-polled-note"
internal const val POLLED_REFRESH_TAG = "list-polled-refresh"
internal const val APPLY_YAML_TAG = "list-apply-yaml"
internal const val NO_APPLY_TAG = "list-no-apply"

/** The pane beside the list while no object is open. */
internal const val DETAIL_PLACEHOLDER_TAG = "detail-placeholder"

/** The empty list: nothing exists, a selector leaves nothing, or the filters hide every row. */
internal const val LIST_EMPTY_TAG = "list-empty"

/** The descriptor at work on the kind, and the row of one that is not used (broken, other versions). */
internal const val DESCRIPTOR_BADGE_TAG = "descriptor-badge"
internal const val DESCRIPTOR_BANNER_TAG = "descriptor-banner"

/** The counter of rows the descriptor could not read. */
internal const val UNREAD_COUNTER_TAG = "descriptor-unread"

/** The notice that the descriptors could not be loaded. */
internal const val DESCRIPTORS_NOT_LOADED_TAG = "descriptors-not-loaded"

/** The notice that the saved sort's column is gone. */
internal const val SORT_LOST_TAG = "sort-lost"

/** The detail shown beside the list on medium and expanded windows. The app fills it with the detail feature. */
typealias DetailPane = @Composable (ref: ObjectRef, onClose: () -> Unit) -> Unit

/**
 * The resource list, stateless: it draws [state] and reports intents.
 *
 * While the list syncs, an activity bar runs on the header's hairline. Without rows the list shows placeholder rows in
 * the real rows' geometry, or [previous]: the rows of the list this one replaced (same cluster and kind, another
 * namespace), dimmed and inert until the first rows of the new scope replace them in place, with the bar over them from
 * the start. The rest appears only after the activity delay, so a fast answer goes straight to rows (spec, "Loading and
 * waiting").
 *
 * Per window size class (spec, "Adaptive layout" and "Tablet requirements"):
 * - compact: two-line rows; the info zone opens the detail full screen through the navigator.
 * - medium: list and detail side by side; two-line rows while the detail is open, a table while it is closed.
 * - expanded: a table with sortable headers and as many of the wide columns as fit; the detail opens beside it.
 *
 * A table stands only where its columns can be read ([TableColumns]); a narrower list has the phone's rows. While no object
 * is open, a list whose table does not fit whole beside the empty pane takes the pane's room, as a table or as rows. Beside
 * an open object an expanded window gives the list the width its table needs, where the detail can spare it ([PaneSplit]);
 * the shell does the same for a detail it shows beside the list, which asks for it with [LocalPaneWish].
 *
 * With a [detailPane] the info zone selects the row and the pane follows the selection; a tap on the body still
 * drills. [selection] and [listState] are hoisted so the caller can save them across rotation and resizing.
 *
 * With a [clock] the ages in the rows run on, a second at a time ([RunningAges]); without one they stay as they came.
 */
@Composable
fun ResourceListScreen(
    state: ResourceListState,
    onIntent: (ListIntent) -> Unit,
    modifier: Modifier = Modifier,
    selection: ObjectRef? = null,
    onSelect: (ObjectRef?) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    detailPane: DetailPane? = null,
    previous: ResourceListState? = null,
    clock: (() -> Instant)? = null,
    keyboard: WindowInsets = WindowInsets.ime,
) = CompositionLocalProvider(LocalListClock provides clock) {
    val layout = LocalLayoutClass.current
    val paneAvailable = detailPane != null && layout != LayoutClass.COMPACT
    val paneOpen = paneAvailable && selection != null
    val order = remember(listState) { ListOrder() }
    val header = rememberSaveable(saver = HeaderPlace.Saver) { HeaderPlace() }
    KeepTop(state, listState, order, header)
    val send = { intent: ListIntent ->
        if (intent is ListIntent.SortBy) order.asked = intent.key
        onIntent(intent)
    }
    val currentIntent by rememberUpdatedState(onIntent)
    val currentSelect by rememberUpdatedState(onSelect)
    val callbacks = remember(paneAvailable) {
        RowCallbacks(
            onBody = { row -> currentIntent(ListIntent.Drill(row.key)) },
            onInfo = { row -> if (paneAvailable) currentSelect(row.ref) else currentIntent(ListIntent.OpenDetail(row.key)) },
            onActions = { row -> currentIntent(ListIntent.ShowActions(row.key)) },
        )
    }
    WishForWidth(state, previous, layout)
    val room = remember { NoticeRoom() }
    Box(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val arrangement = arrange(state, previous, layout, paneAvailable, paneOpen, constraints.maxWidth)
            Row(Modifier.fillMaxSize()) {
                val width = arrangement.listWidth?.let { Modifier.width(it) } ?: Modifier.weight(listShare(layout))
                SheetRegion(width) {
                    ListPane(
                        state = state,
                        onIntent = send,
                        presentation = arrangement.presentation,
                        selection = selection,
                        callbacks = callbacks,
                        listState = listState,
                        headerPlace = header,
                        modifier = Modifier.testTag(LIST_PANE_TAG).endsAbove(room),
                        previous = previous,
                        keyboard = keyboard,
                    )
                }
                if (arrangement.pane) {
                    VerticalDivider(color = Pock8sTheme.colors.line)
                    SheetRegion(Modifier.weight(1f).fillMaxSize().testTag(DETAIL_PANE_TAG)) {
                        if (selection != null) {
                            // The screen here is the list: the focus is not to go to the title of a detail in it.
                            CompositionLocalProvider(LocalPaneTitles provides null) { detailPane?.invoke(selection) { onSelect(null) } }
                        } else {
                            DetailPlaceholder(state.content)
                        }
                    }
                }
            }
        }
        state.message?.let { MessageBar(it, onIntent, Modifier.align(Alignment.BottomCenter).takesRoom(room).outOfReachUnderSheets()) }
        state.sheet?.let { ActionSheet(it, layout, onIntent) }
        ActionFlowHost(state.action, layout, onEvent = { onIntent(ListIntent.Action(it)) }, room = room)
        // Also under a sheet of the detail beside the list.
        StaysInReach(state.action.step is ActionStep.Counting)
    }
}

internal sealed interface Presentation {
    data object TwoLine : Presentation

    data class Table(val fit: TableFit) : Presentation
}

/** [listWidth] is set where the table takes more than its share beside the open object. */
private class ListArrangement(val presentation: Presentation, val pane: Boolean, val listWidth: Dp? = null)

/** The list's part of the width beside the detail pane's one. */
private fun listShare(layout: LayoutClass): Float = if (layout == LayoutClass.EXPANDED) 1.4f else 1f

/** The rows of the replaced list, while the new one has nothing of its own; only when it had rows. */
private fun staleOf(state: ResourceListState, previous: ResourceListState?): ResourceListState? =
    previous?.takeIf { state.content == ListContent.Syncing && it.totalRows > 0 && it.columns.isNotEmpty() }

/** What the table has to show: the columns that are there, or the ones it is taken to have while it syncs. */
private fun tableContent(state: ResourceListState, previous: ResourceListState?): TableContent {
    val shown = staleOf(state, previous) ?: state
    return TableContent(
        columns = shown.columns.ifEmpty { AssumedColumns },
        health = shown.health,
        usage = shown.usage != null,
        drills = shown.drills,
    )
}

/** Rows that are there or on their way: a list without any has its reason to say, and needs no table's width for it. */
private val ResourceListState.hasRows: Boolean get() = content == ListContent.Rows || content == ListContent.Syncing

/** What the body text grows by: less than the setting says for large text on Android 14 and later. */
@Composable
private fun textScale(): Float = 14.dp.scaledLikeText() / 14.dp

/**
 * Tells the shell what the table needs, for the detail it may show beside this list. In a snapshot of its own, which is
 * applied at once: the shell measures the two later in the same frame.
 */
@Composable
private fun WishForWidth(state: ResourceListState, previous: ResourceListState?, layout: LayoutClass) {
    val wish = LocalPaneWish.current ?: return
    val need = if (layout == LayoutClass.EXPANDED && state.hasRows) {
        TableColumns.wholeWidth(tableContent(state, previous), textScale(), wide = false)
    } else {
        null
    }
    SideEffect { Snapshot.withMutableSnapshot { wish.listLeast = need } }
    DisposableEffect(wish) { onDispose { wish.listLeast = null } }
}

/** Table or two-line rows, and whether the pane stands beside them, for a list and its pane that share [width] pixels. */
@Composable
private fun arrange(
    state: ResourceListState,
    previous: ResourceListState?,
    layout: LayoutClass,
    paneAvailable: Boolean,
    paneOpen: Boolean,
    width: Int,
): ListArrangement {
    if (layout == LayoutClass.COMPACT || (layout == LayoutClass.MEDIUM && paneOpen)) {
        return ListArrangement(Presentation.TwoLine, pane = paneAvailable)
    }
    val content = tableContent(state, previous)
    val fontScale = textScale()
    val density = LocalDensity.current
    return remember(content, layout, paneAvailable, paneOpen, width, density, fontScale, state.content) {
        val wide = layout == LayoutClass.EXPANDED && !paneOpen
        val share = listShare(layout).let { it / (it + 1f) }
        val whole = with(density) { width.toDp() }
        val beside = PaneSplit.listWidth(whole, share, need = null)
        val need = TableColumns.wholeWidth(content, fontScale, wide)
        val alone = !paneAvailable || (!paneOpen && state.hasRows && need > beside)
        val more = layout == LayoutClass.EXPANDED && paneOpen && state.hasRows && PaneSplit.listWidth(whole, share, need) > beside
        val widened = if (more) with(density) { PaneSplit.listPixels(this, width, share, need).toDp() } else null
        val fit = TableColumns.fit(content, if (alone) whole else widened ?: beside, fontScale, wide)
        ListArrangement(fit?.let(Presentation::Table) ?: Presentation.TwoLine, pane = paneAvailable && !alone, listWidth = widened)
    }
}

@Composable
private fun ListPane(
    state: ResourceListState,
    onIntent: (ListIntent) -> Unit,
    presentation: Presentation,
    selection: ObjectRef?,
    callbacks: RowCallbacks,
    listState: LazyListState,
    headerPlace: HeaderPlace,
    modifier: Modifier,
    previous: ResourceListState?,
    keyboard: WindowInsets,
) {
    val activity = state.activity
    // Rows of the replaced list are reused only while this one has nothing of its own, and only when it had rows.
    val stale = staleOf(state, previous)
    val shown = rememberActivityShown(activity != null, atOnce = stale != null)
    val description = activityDescription(state, activity)
    val syncingEmpty = state.content == ListContent.Syncing
    // A failure block stays in place while its Retry runs, with the button busy, instead of blinking to blank.
    val content = state.content
    val retryHold = rememberRetryHold<ListContent>(loading = syncingEmpty)
    val retry = {
        retryHold.hold(content)
        onIntent(ListIntent.Retry)
    }
    // The bar over the last known rows stays in place the same way.
    val syncing = state.phase == ListPhase.Syncing
    val barHold = rememberRetryHold<ListPhase.Unreachable>(loading = syncing)
    val heldBar = barHold.heldWhile(syncing)
    val unreachable = (heldBar ?: state.phase as? ListPhase.Unreachable)?.takeIf { state.totalRows > 0 }
    val resolve = { onIntent(ListIntent.Resolve) }
    val held = retryHold.heldWhile(syncingEmpty)
    var inFilter by remember { mutableStateOf(false) }
    val typing = inFilter && typingInLittleHeight(keyboard)
    val header = @Composable {
        Column {
            if (!typing) {
                ListHeader(state, onIntent, showSortMenu = presentation == Presentation.TwoLine, countPending = syncingEmpty, shown = shown)
            }
            FilterBar(state.filter, onIntent, onFocus = { inFilter = it }, fieldOnly = typing)
            if (!typing) DescriptorStrip(state.comfort)
            state.refreshEvery?.let { every -> PolledNote(every, onRefresh = { onIntent(ListIntent.Refresh) }) }
            unreachable?.let { phase ->
                UnreachableBar(phase, state.now, retrying = heldBar != null) {
                    barHold.hold(phase)
                    onIntent(ListIntent.Retry)
                }
            }
        }
    }
    ShowHeaderFor(state.kindLabel, state.scope, headerPlace)
    HeaderOverList(header, headerPlace, modifier.fillMaxSize()) {
        // Not the header, which holds the field that is typed in.
        Column(Modifier.fillMaxSize().aboveKeyboard(keyboard)) {
            // The skeleton or the stale rows carry the description for screen readers, so the bar does not repeat it.
            val describedBelow = syncingEmpty && held == null && (stale != null || shown)
            ActivityBar(activity != null, if (describedBelow) null else description, shown = shown)
            ConnectionAnnouncer(state.clusterId, state.cluster, state.connection)
            ListAnnouncements(state)
            HorizontalDivider(color = Pock8sTheme.colors.line)
            val scope = scopeLabel(state.scope)
            // One branch for a failure and for the same failure while its Retry runs, so the button stays in place and keeps
            // its focus when the retry starts.
            val failure = held ?: content.takeIf { stale == null && (it is ListContent.UnreachableNoData || it is ListContent.Failed) }
            when {
                failure != null -> Failure(state, failure, retry, resolve, retrying = held != null)
                stale != null -> StaleRows(stale, presentation, description.orEmpty())
                else -> when (content) {
                    ListContent.Rows ->
                        Rows(state, onIntent, presentation, selection, callbacks, listState, old = unreachable != null, keyboard = keyboard)
                    ListContent.Syncing -> if (shown) {
                        ListSkeleton(
                            table = presentation is Presentation.Table,
                            description = description.orEmpty(),
                            modifier = Modifier.testTag(LIST_SKELETON_TAG),
                        )
                    } else {
                        Box(Modifier.fillMaxSize())
                    }
                    // Nothing exists yet, or a selector leaves nothing: named apart from the filtered list.
                    ListContent.Empty -> {
                        // Empty because of a selector, the drill's or the user's: the selector is named, not the namespace.
                        val selector = listOfNotNull(state.filter.routeSelector, state.filter.labelFilter?.text)
                            .joinToString(",").ifEmpty { null }
                        EmptyPane(
                            Pock8sIcons.Kind,
                            selector?.let { stringResource(Res.string.empty_selector, state.kindLabel, it) }
                                ?: stringResource(Res.string.empty, state.kindLabel, scope),
                            stringResource(if (selector != null) Res.string.empty_selector_body else Res.string.empty_body),
                            Modifier.testTag(LIST_EMPTY_TAG),
                        )
                    }
                    ListContent.FilteredEmpty -> EmptyPane(
                        Pock8sIcons.Search,
                        stringResource(Res.string.filtered_empty, state.kindLabel),
                        pluralStringResource(Res.plurals.filtered_empty_body, state.hiddenByFilter, state.hiddenByFilter),
                        Modifier.testTag(LIST_EMPTY_TAG),
                    ) {
                        OutlinedButton(onClick = { onIntent(ListIntent.ClearFilters) }) { Text(stringResource(Res.string.filter_clear)) }
                    }
                    is ListContent.Forbidden -> Forbidden(state.kindLabel, content.failure)
                    is ListContent.UnreachableNoData, is ListContent.Failed -> Unit // drawn above
                }
            }
        }
    }
}

/**
 * What a list says that changes below the control in use: how many rows a filter leaves, once the user stopped typing, and
 * that the list may not or could not be read. Not that the cluster went: [ConnectionAnnouncer] says so.
 */
@Composable
private fun ListAnnouncements(state: ResourceListState) {
    val filter = state.filter
    // Another list comes with its own filter, and says its title.
    key(state.cluster, state.kindLabel, state.scope) {
        AnnounceOn(
            change = listOf(filter.text, filter.inverse, filter.labelFilter, filter.quick),
            said = when (state.content) {
                ListContent.Rows, ListContent.FilteredEmpty -> shownCount(state)
                ListContent.Syncing -> null
                else -> ""
            },
            settle = TYPED_AFTER,
        )
    }
    val refused = when (state.content) {
        is ListContent.Forbidden -> stringResource(Res.string.forbidden_title, state.kindLabel)
        is ListContent.Failed -> stringResource(Res.string.failed_title, state.kindLabel)
        else -> ""
    }.let { UntrustedString.of(it).visibleText }
    AnnounceOn(refused, refused)
}

/** Longer than the pause between two letters. */
private val TYPED_AFTER = 900.milliseconds

@Composable
private fun shownCount(state: ResourceListState): String = if (state.hiddenByFilter > 0) {
    stringResource(Res.string.row_count_of, state.rows.size, state.totalRows)
} else {
    stringResource(Res.string.row_count, state.rows.size)
}

/**
 * The two states a Retry can leave: the cluster unreachable with no rows, and a failed list. A failure only the user
 * can resolve offers that instead of a Retry ([FailureAction]).
 */
@Composable
private fun Failure(state: ResourceListState, content: ListContent, retry: () -> Unit, resolve: () -> Unit, retrying: Boolean) {
    val (glyph, title, failure) = when (content) {
        is ListContent.UnreachableNoData -> Triple(HealthState.UNKNOWN, stringResource(Res.string.unreachable_title), content.cause)
        is ListContent.Failed -> Triple(HealthState.FAILED, stringResource(Res.string.failed_title, state.kindLabel), content.failure)
        else -> return
    }
    StateBlock(glyph, title) {
        UntrustedText(
            failureAdvice(failure),
            allowLineBreaks = true,
            maxLength = 1024,
            maxLines = Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
        )
        FailureAction(failure, onRetry = retry, onResolve = resolve, modifier = Modifier.testTag(RETRY_TAG), retrying = retrying)
    }
}

@Composable
private fun ListHeader(
    state: ResourceListState,
    onIntent: (ListIntent) -> Unit,
    showSortMenu: Boolean,
    countPending: Boolean,
    shown: Boolean,
) {
    // The actions go under the title where large text leaves it no room: it broke after every syllable beside them.
    ActionBesideOrBelow(
        action = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showSortMenu) SortMenu(state, onIntent)
                // The list has no menu of its own: one action at the header's end, as small as the sort's.
                val apply = stringResource(Res.string.list_apply_yaml)
                IconAction(
                    Pock8sIcons.Add,
                    if (state.clusterId.isDemo) "$apply. ${stringResource(Res.string.apply_not_in_demo).withoutFullStop()}" else apply,
                    onClick = { onIntent(ListIntent.ApplyYaml) },
                    modifier = Modifier.testTag(APPLY_YAML_TAG),
                    // As dim as a disabled button on the demo cluster, where its description and a tap say why it opens nothing.
                    tint = Pock8sTheme.colors.text.let { if (state.clusterId.isDemo) it.copy(alpha = DISABLED_ALPHA) else it },
                )
            }
        },
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
        gap = 0.dp,
    ) { ListTitle(state, countPending, shown) }
}

@Composable
private fun ListTitle(state: ResourceListState, countPending: Boolean, shown: Boolean) {
    val where = scopeLabel(state.scope)
    // The screen's one title for a screen reader: "pods in shop", in one stop.
    val title = if (state.scope == NamespaceScope.ClusterWide) {
        state.kindLabel
    } else {
        stringResource(Res.string.list_title_spoken, state.kindLabel, where)
    }
    val kind = @Composable {
        UntrustedText(state.kindLabel, Modifier.screenTitle(), style = MaterialTheme.typography.titleLarge, spoken = title)
    }
    val scope = @Composable {
        UntrustedText(
            where,
            Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.bodyMedium,
            color = Pock8sTheme.colors.textMuted,
        )
    }
    Column {
        if (largeFont()) {
            kind()
            scope()
        } else {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kind()
                scope()
            }
        }
        if (state.totalRows > 0) {
            Text(
                shownCount(state),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
        } else if (countPending) {
            // The count's line is kept from the start of the sync, so the header does not grow when rows arrive.
            SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.width(if (shown) 64.dp else 0.dp))
        }
    }
}

@Composable
private fun SortMenu(state: ResourceListState, onIntent: (ListIntent) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val builtIn = if (state.health) BuiltInSortKeys else BuiltInSortKeys - SortKey.Health
    val usage = if (state.usage is UsageState.Ready) listOf(SortKey.Cpu, SortKey.Memory) else emptyList()
    val keys = builtIn + usage + state.columns.filter { it.priority == 0 }.map(::sortKeyOf).filter { it !in BuiltInSortKeys }
    Box {
        TextAction(onClick = { open = true }) {
            SortText(state.sort.key, stringResource(Res.string.sort_label, sortName(state.sort.key, state.columns)))
            SortDirectionIcon(
                state.sort.descending,
                contentDescription = stringResource(if (state.sort.descending) Res.string.sort_descending else Res.string.sort_ascending),
                tint = LocalContentColor.current,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val direction = stringResource(if (state.sort.descending) Res.string.sort_descending else Res.string.sort_ascending)
            val current = stringResource(Res.string.sort_current, direction)
            keys.forEach { key ->
                val sorted = key == state.sort.key
                DropdownMenuItem(
                    text = { SortText(key, sortName(key, state.columns)) },
                    onClick = {
                        open = false
                        onIntent(ListIntent.SortBy(key))
                    },
                    modifier = Modifier.semantics {
                        if (sorted) {
                            selected = true
                            stateDescription = current
                        }
                    },
                    // The arrow of the table's header: this is the order now, and a tap turns it round.
                    trailingIcon = if (sorted) {
                        { SortDirectionIcon(state.sort.descending, contentDescription = null, tint = LocalContentColor.current) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/** A column's name is the cluster's or a descriptor's text, so it goes through [UntrustedText]; our own words do not. */
@Composable
private fun SortText(key: SortKey, text: String) {
    if (key is SortKey.Column) UntrustedText(text, color = LocalContentColor.current) else Text(text)
}

/** A column's sort is named by its header, so a descriptor's column reads as its name, not as its key. */
@Composable
private fun sortName(key: SortKey, columns: List<ColumnModel>): String = when (key) {
    SortKey.Name -> stringResource(Res.string.sort_name)
    SortKey.Age -> stringResource(Res.string.sort_age)
    SortKey.Health -> stringResource(Res.string.sort_health)
    SortKey.Cpu -> stringResource(Res.string.header_cpu)
    SortKey.Memory -> stringResource(Res.string.header_memory)
    is SortKey.Column -> columns.firstOrNull { it.key == key.name }?.name ?: TableColumn.nameOf(key.name)
}

/**
 * The rows of a table are lower than a phone's: when one gives way to the other, the row whose object opened or closed could
 * leave the window. It stays, unless the user had scrolled it away before.
 */
@Composable
private fun KeepOpenedInView(rows: List<RowModel>, selection: ObjectRef?, table: Boolean, listState: LazyListState) {
    val last = remember { arrayOfNulls<ObjectRef>(1) }
    val opened = selection ?: last[0]
    SideEffect { last[0] = selection }
    val index = rows.indexOfFirst { it.ref == opened }
    // Read as the change is composed, when the list still has its old heights.
    val before = remember(table) { Snapshot.withoutReadObservation { listState.layoutInfo.visibleItemsInfo.map { it.key } } }
    LaunchedEffect(table) {
        val key = rows.getOrNull(index)?.key
        if (key == null || key !in before) return@LaunchedEffect
        withFrameNanos { }
        val layout = listState.layoutInfo
        val shown = layout.visibleItemsInfo
        val row = shown.firstOrNull { it.key == key }
        if (row != null && row.offset >= layout.viewportStartOffset &&
            row.offset + row.size <= layout.viewportEndOffset
        ) {
            return@LaunchedEffect
        }
        // Other items may stand above the rows.
        val item = row?.index ?: shown.firstNotNullOfOrNull { other ->
            rows.indexOfFirst { it.key == other.key }.takeIf { it >= 0 }?.let { index + other.index - it }
        } ?: return@LaunchedEffect
        val height = row?.size ?: shown.maxOf { it.size }
        listState.scrollToItem(item, scrollOffset = -(layout.viewportSize.height - height).coerceAtLeast(0))
    }
}

@Composable
internal fun Rows(
    state: ResourceListState,
    onIntent: (ListIntent) -> Unit,
    presentation: Presentation,
    selection: ObjectRef?,
    callbacks: RowCallbacks,
    listState: LazyListState,
    tag: String = LIST_TAG,
    /** The last known rows of a cluster that does not answer: in muted ink as on Home, and as usable as before. */
    old: Boolean = false,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    val currentIntent by rememberUpdatedState(onIntent)
    // Only a table's row draws them. A phone's row that stayed as it was is not composed again when they change.
    val columns = if (presentation is Presentation.Table) state.columns else emptyList()
    KeepOpenedInView(state.rows, selection, presentation is Presentation.Table, listState)
    Column(Modifier.fillMaxSize()) {
        if (presentation is Presentation.Table) {
            TableHeader(
                state.columns,
                presentation.fit,
                state.sort,
                state.drills,
                onSort = { onIntent(ListIntent.SortBy(it)) },
                usageColumn = state.usage != null,
                usageSorts = state.usage is UsageState.Ready,
                health = state.health,
            )
            HorizontalDivider(color = Pock8sTheme.colors.line)
        }
        EarlierContent(old) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(tag)
                    .pointerInput(Unit) {
                        // Reordering waits while a finger rests on the list (spec, "Lists and drill-down").
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            currentIntent(ListIntent.HoldOrder(true))
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                            currentIntent(ListIntent.HoldOrder(false))
                        }
                    },
                contentPadding = PaddingValues(bottom = listEndRoom(keyboard = keyboard)),
            ) {
                state.usage?.takeIf(::hasUsageNote)?.let { usage ->
                    item(key = "usage-note", contentType = "counter") { usageNoteText(usage, state.now)?.let { UsageNote(it) } }
                }
                items(state.rows, key = { it.key }, contentType = { "row" }) { row ->
                    val selected = row.ref == selection
                    ListRow(
                        row,
                        columns,
                        presentation,
                        state.drills,
                        selected,
                        callbacks,
                        // Only a table's row with an age cell of a descriptor follows the clock; the others skip the tick.
                        now = if (presentation is Presentation.Table && row.times.isNotEmpty()) state.now else NoTick,
                        usageColumn = state.usage != null,
                        usage = state.usageOf(row.ref),
                        health = state.health,
                    )
                }
                if (state.unread > 0) {
                    item(key = "unread-counter", contentType = "counter") {
                        // Nothing is hidden silently: rows the descriptor could not read are counted.
                        val unread = pluralStringResource(Res.plurals.descriptor_unread, state.unread, state.unread)
                        Text(
                            unread,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag(UNREAD_COUNTER_TAG)
                                .spokenInRow(unread),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Pock8sTheme.colors.textMuted,
                        )
                    }
                }
                if (state.hiddenByFilter > 0) {
                    item(key = "hidden-counter", contentType = "counter") {
                        // Nothing is hidden silently: filtered rows are counted at the end of the list.
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                pluralStringResource(
                                    Res.plurals.hidden_by_filter,
                                    state.hiddenByFilter,
                                    state.hiddenByFilter,
                                    state.kindLabel,
                                ),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Pock8sTheme.colors.textMuted,
                            )
                            TextAction(onClick = { onIntent(ListIntent.ClearFilters) }) { Text(stringResource(Res.string.filter_clear)) }
                        }
                    }
                }
            }
        }
    }
}

internal fun hasUsageNote(usage: UsageState): Boolean =
    usage !is UsageState.Loading && (usage !is UsageState.Ready || usage.stale != null)

/** Why the usage column is empty or old: metrics unavailable, forbidden, failed, or the last read failed. */
@Composable
private fun UsageNote(note: String) {
    UntrustedText(
        note,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(USAGE_NOTE_TAG)
            .spokenInRow(note, UntrustedString.DEFAULT_MAX_LENGTH),
        style = MaterialTheme.typography.bodySmall,
        color = Pock8sTheme.colors.textMuted,
        allowLineBreaks = true,
        maxLines = Int.MAX_VALUE,
    )
}

internal const val USAGE_NOTE_TAG = "usage-note"

/**
 * The descriptor at work on the kind, named under the filter; for a broken or mismatched one a banner row with its
 * problem and the words that the generic list follows. Whatever the list's state, so the generic list never shows
 * without that row. Nothing for a kind without a descriptor.
 */
@Composable
private fun DescriptorStrip(comfort: KindComfort) {
    when (comfort) {
        KindComfort.None -> Unit
        is KindComfort.Applied -> DescriptorBadge(
            comfort,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(DESCRIPTOR_BADGE_TAG),
        )
        is KindComfort.Broken, is KindComfort.Mismatch -> DescriptorBadge(
            comfort,
            Modifier.fillMaxWidth().background(
                Pock8sTheme.colors.raised,
            ).padding(horizontal = 16.dp, vertical = 8.dp).testTag(DESCRIPTOR_BANNER_TAG),
        )
    }
}

/**
 * A kind the server lists but does not watch: said once, quietly, with the interval and a Refresh. Not a warning, since
 * nothing is wrong, and nothing in it speaks of the connection.
 */
@Composable
private fun PolledNote(every: Duration, onRefresh: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp).testTag(POLLED_NOTE_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(Res.string.polled_note, every.inWholeSeconds),
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRefresh, modifier = Modifier.testTag(POLLED_REFRESH_TAG)) { Text(stringResource(Res.string.polled_refresh)) }
    }
}

/**
 * Over the last known rows while the cluster does not answer: for how long, and a Retry once the watch has given up and
 * nothing happens without the user. That it gave up is said once, by the glyph: the text beside it changes with every
 * tick of its age, and a live region there would be read out each time.
 */
@Composable
private fun UnreachableBar(phase: ListPhase.Unreachable, now: Instant, retrying: Boolean, retry: () -> Unit) {
    val gaveUp = stringResource(Res.string.unreachable_title)
    val text = @Composable {
        Row(
            Modifier.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusGlyph(
                HealthState.UNKNOWN,
                if (phase.reconnecting) {
                    Modifier
                } else {
                    Modifier.semantics {
                        contentDescription = gaveUp
                        liveRegion = LiveRegionMode.Polite
                    }
                },
            )
            Text(
                stringResource(Res.string.unreachable_banner, formatAge(phase.since, now)),
                Modifier.spokenAs(stringResource(Res.string.unreachable_banner, spokenAge(phase.since, now))),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    Box(Modifier.fillMaxWidth().background(Pock8sTheme.colors.raised).padding(start = 16.dp, end = 8.dp)) {
        if (phase.reconnecting) {
            text()
        } else {
            ActionBesideOrBelow(
                action = {
                    TextAction(onClick = { if (!retrying) retry() }, modifier = Modifier.testTag(RETRY_TAG), busy = retrying) {
                        ButtonProgress(retrying) { Text(stringResource(Res.string.unreachable_retry)) }
                    }
                },
                text = text,
            )
        }
    }
}

@Composable
private fun StateBlock(glyph: HealthState, title: String, extra: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StateGlyph(glyph)
        Column(
            Modifier.widthIn(max = 480.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StateText(title)
            extra()
        }
    }
}

/**
 * The pane beside the list while no object is open says what opens there, as poctos's pane beside its member list:
 * while the list syncs or shows rows, the info icon opens an object here; beside a list with no row, or one that could
 * not be read, there is nothing to open, and it says why.
 */
@Composable
private fun DetailPlaceholder(content: ListContent) {
    val body = when (content) {
        ListContent.Rows, ListContent.Syncing -> null
        ListContent.Empty, ListContent.FilteredEmpty -> Res.string.detail_nothing_to_open_empty
        is ListContent.Forbidden, is ListContent.UnreachableNoData, is ListContent.Failed -> Res.string.detail_nothing_to_open_failed
    }
    EmptyPane(
        Pock8sIcons.Info,
        stringResource(if (body == null) Res.string.detail_placeholder_title else Res.string.detail_nothing_to_open_title),
        stringResource(body ?: Res.string.detail_placeholder),
        Modifier.testTag(DETAIL_PLACEHOLDER_TAG),
    )
}

/** The forbidden state is a visible counter row with the missing permission, never an empty list (CONTRIBUTING.md). */
@Composable
private fun Forbidden(kindLabel: String, failure: KubeFailure.Forbidden) {
    val copy = rememberCopyText()
    StateBlock(HealthState.WARNING, stringResource(Res.string.forbidden_title, kindLabel)) {
        // Never cut: this line is what the user sends to an admin.
        WholeUntrustedText(stringResource(Res.string.forbidden_counter, failure.missingPermission()))
        // No command when a word of the cluster is not plain: the permission above is what there is to send.
        failure.kubectl()?.let { command ->
            Surface(color = Pock8sTheme.colors.raised, shape = MaterialTheme.shapes.small) {
                CommandText(command, Modifier.padding(8.dp))
            }
            OutlinedButton(onClick = { copy(command) }) { CopyCheckLabel() }
        }
    }
}

@Composable
private fun MessageBar(message: ListMessage, onIntent: (ListIntent) -> Unit, modifier: Modifier) {
    val announced = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    Surface(
        modifier.padding(16.dp).widthIn(max = 560.dp).fillMaxWidth(),
        color = Pock8sTheme.colors.raised,
        contentColor = Pock8sTheme.colors.text,
        shape = MaterialTheme.shapes.small,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            when (message) {
                is ListMessage.DrillFailed -> UntrustedText(
                    stringResource(Res.string.drill_failed, failureText(message.failure)),
                    modifier = Modifier.weight(1f).padding(vertical = 12.dp).then(announced),
                    allowLineBreaks = true,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                ListMessage.NameCopied -> Text(
                    stringResource(Res.string.name_copied),
                    Modifier.weight(1f).padding(vertical = 12.dp).then(announced),
                )
                ListMessage.NoApplyInDemo -> Text(
                    stringResource(Res.string.apply_not_in_demo),
                    Modifier.weight(1f).padding(vertical = 12.dp).testTag(NO_APPLY_TAG).then(announced),
                )
                ListMessage.DescriptorsNotLoaded -> Text(
                    stringResource(Res.string.descriptors_not_loaded),
                    Modifier.weight(1f).padding(vertical = 12.dp).testTag(DESCRIPTORS_NOT_LOADED_TAG).then(announced),
                )
                is ListMessage.SortLost -> UntrustedText(
                    stringResource(Res.string.sort_lost, message.column),
                    modifier = Modifier.weight(1f).padding(vertical = 12.dp).testTag(SORT_LOST_TAG).then(announced),
                    allowLineBreaks = true,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextAction(onClick = { onIntent(ListIntent.DismissMessage) }) {
                Text(stringResource(Res.string.dismiss))
            }
        }
    }
}

/** Material's ink of a disabled button. */
private const val DISABLED_ALPHA = 0.38f
