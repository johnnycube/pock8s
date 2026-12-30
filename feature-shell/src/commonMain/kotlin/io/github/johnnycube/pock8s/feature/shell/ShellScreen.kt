package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.johnnycube.pock8s.feature.shell.home.HomeScreen
import io.github.johnnycube.pock8s.feature.shell.picker.PickerOverlay
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_opened
import io.github.johnnycube.pock8s.feature.shell.resources.shell_activity
import io.github.johnnycube.pock8s.feature.shell.resources.shell_activity_none
import io.github.johnnycube.pock8s.feature.shell.resources.shell_dismiss
import io.github.johnnycube.pock8s.feature.shell.resources.shell_notice_copy_refused
import io.github.johnnycube.pock8s.feature.shell.resources.shell_notice_no_previous
import io.github.johnnycube.pock8s.feature.shell.resources.shell_notice_switch_failed
import io.github.johnnycube.pock8s.feature.shell.resources.shell_notice_write_window_not_opened
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.action.LeftWritesHost
import io.github.johnnycube.pock8s.ui.activity.LocalPaneHandoff
import io.github.johnnycube.pock8s.ui.activity.PaneHandoff
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.clipboard.LocalCopyRefused
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextBarActions
import io.github.johnnycube.pock8s.ui.context.ContextBreadcrumb
import io.github.johnnycube.pock8s.ui.context.ContextDock
import io.github.johnnycube.pock8s.ui.context.ContextRail
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.LocalLooseKeys
import io.github.johnnycube.pock8s.ui.keys.LocalPaneTitles
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.LooseKeys
import io.github.johnnycube.pock8s.ui.keys.PANE_FIRST
import io.github.johnnycube.pock8s.ui.keys.PaneTitle
import io.github.johnnycube.pock8s.ui.keys.PaneTitles
import io.github.johnnycube.pock8s.ui.keys.QuietFocus
import io.github.johnnycube.pock8s.ui.keys.quietFocus
import io.github.johnnycube.pock8s.ui.keys.readBeforePanes
import io.github.johnnycube.pock8s.ui.keys.rememberFocusRule
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalPaneWish
import io.github.johnnycube.pock8s.ui.layout.PaneSplit
import io.github.johnnycube.pock8s.ui.layout.PaneWish
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.clearOfEdges
import io.github.johnnycube.pock8s.ui.overlay.FocusAfterOverlay
import io.github.johnnycube.pock8s.ui.overlay.LocalFocusAfterOverlay
import io.github.johnnycube.pock8s.ui.overlay.LocalSheetCover
import io.github.johnnycube.pock8s.ui.overlay.SheetCover
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.overlay.outOfReachUnderSheets
import io.github.johnnycube.pock8s.ui.speech.ConnectionSpeech
import io.github.johnnycube.pock8s.ui.speech.LocalConnectionSpeech
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

object ShellTags {
    const val ROOT = "shell-root"
    const val PRIMARY_PANE = "shell-primary-pane"
    const val SECONDARY_PANE = "shell-secondary-pane"
    const val ACTIVITY_PANEL = "shell-activity-panel"
    const val NOTICE = "shell-notice"
    const val DEMO_BAND = "shell-demo-band"
}

/**
 * The adaptive shell, stateless (`XScreen(state, onIntent)`). Compact and medium windows get the context dock at the
 * bottom, medium adds the detail pane beside the list; expanded windows get the rail, the breadcrumb and the bottom
 * panel. The model is the same at every size: three context values, one palette, one drill stack (spec, "Adaptive
 * layout").
 *
 * [routeContent] draws a route. Feature screens plug in here from the composition root; [ShellRouteContent] covers
 * Home and every route whose feature is not built yet. [palette] is the palette feature's overlay, shown while
 * [ShellState.palette] is set. The two features never see each other.
 *
 * [writes] are the confirmed writes whose screen is not on the display. They show below every screen, so a delete that counts
 * down can be cancelled wherever the user went, also while the [keyboard] is open: they then stand on it, and the screen
 * above them does not pad itself for it once more. [keyboard] is the platform's by default; a test hands in its own.
 *
 * Above every screen of the demo cluster a band says that it is the demo ([DemoBand]).
 *
 * The k9s keys work while no text field holds focus and no sheet is open: `:` and Ctrl or Cmd with K open the palette, `/`
 * opens it for a filter, Esc goes back, `0` selects all namespaces. A screen that is typed into, the terminal, has them first
 * while no control has the focus ([LooseKeys]).
 *
 * A sheet of a screen closes off the other pane, the dock, the rail and the breadcrumb, a sheet of the shell every pane too
 * ([SheetCover]). Beside a sheet of a screen touch and a screen reader still reach the bars above the dock, so a countdown can
 * be cancelled; Tab stays in the sheet. A sheet of the shell lies over the whole window and has to be closed first.
 */
@Composable
fun ShellScreen(
    state: ShellState,
    onIntent: (ShellIntent) -> Unit,
    modifier: Modifier = Modifier,
    writes: List<LeftWrites> = emptyList(),
    keyboard: WindowInsets = WindowInsets.ime,
    palette: @Composable () -> Unit = {},
    routeContent: @Composable (Route) -> Unit = { ShellRouteContent(it, state, onIntent) },
) {
    val layoutClass = LocalLayoutClass.current
    val focus = remember { RinglessFocus() }
    val inputMode = LocalInputModeManager.current
    // Every sheet, a screen's own and the shell's below, gives the keyboard back to the control that opened it.
    val reader = LocalReaderPlace.current
    val scope = rememberCoroutineScope()
    val titles = remember { PaneTitles() }
    val start = remember { QuietFocus() }
    val looseKeys = remember { LooseKeys() }
    val focusAfter =
        remember(scope, reader) { FocusAfterOverlay(scope, reader, toTitle = { titles.request(reader) }, toShell = focus::take) }
    val cover = LocalSheetCover.current ?: remember { SheetCover() }
    var focusInside by remember { mutableStateOf(false) }
    val actions = remember(onIntent) { actionsOf(onIntent) }
    // Where the breadcrumb ends, in pixels: a picker opens under it. Only expanded windows have one.
    var breadcrumb by remember { mutableIntStateOf(0) }
    // With the bar of the writes on top of the keyboard, the keyboard covers nothing of the screen above the bar.
    val aboveWrites = if (writes.isEmpty()) Modifier else Modifier.consumeWindowInsets(keyboard)
    val demoBand = showsDemoBand(state.stack.top)
    // Another app's request is taken only while the shell is on the screen: not behind the QR scanner, a login's browser
    // tab or another app.
    val currentOnIntent by rememberUpdatedState(onIntent)
    LifecycleStartEffect(Unit) {
        currentOnIntent(ShellIntent.ShellOnScreen(true))
        onStopOrDispose { currentOnIntent(ShellIntent.ShellOnScreen(false)) }
    }
    val connections = remember { ConnectionSpeech() }
    val copyRefused = remember { { currentOnIntent(ShellIntent.CopyRefused) } }
    CompositionLocalProvider(
        LocalFocusAfterOverlay provides focusAfter,
        LocalSheetCover provides cover,
        LocalConnectionSpeech provides connections,
        LocalLooseKeys provides looseKeys,
        LocalCopyRefused provides copyRefused,
    ) {
        Box(
            modifier
                .fillMaxSize()
                .background(Pock8sTheme.colors.canvas)
                .testTag(ShellTags.ROOT)
                .onFocusChanged {
                    focusInside = it.hasFocus
                    if (it.hasFocus) focus.begun = true
                }
                // Without a keyboard the system may give it the focus too, as after another activity: the keys then work at once.
                // With one, only the first time: when the phone is turned, Android gives the focus of the new activity away
                // before the shell asks, and else to the control that lies where it was, such as a list's filter.
                .ringlessFocus(focus) { !focus.begun || inputMode.inputMode != InputMode.Keyboard }
                .focusable()
                // While a sheet is open no key opens anything behind it. Esc closes a sheet of the shell; one of a screen takes
                // it itself, and where that did not happen the screen behind it stays all the same. A question in the screen
                // itself, as the terminal's, closes nothing off but these keys: only Esc works, for the question or to leave the screen.
                .onKeyEvent { event ->
                    val onNoControl = focus.open || titles.active || start.active
                    val open = !state.hasOverlay && !cover.any && !cover.asks
                    if (onNoControl && open && looseKeys.offer(event)) return@onKeyEvent true
                    val intent = KeyPress.of(event)?.let(ShellKeys::intentFor)
                    val free = when {
                        state.hasOverlay -> intent == ShellIntent.Back
                        cover.any -> false
                        else -> intent == ShellIntent.Back || !cover.asks
                    }
                    if (intent != null && free) onIntent(intent)
                    intent != null && free
                },
        ) {
            if (layoutClass == LayoutClass.EXPANDED) {
                Row(Modifier.fillMaxSize().clearOfEdges(WindowInsetsSides.Horizontal)) {
                    ContextRail(state.bar, state.rail, actions, Modifier.outOfReachUnderSheets())
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        ContextBreadcrumb(
                            state.bar,
                            actions,
                            Modifier.onSizeChanged { breadcrumb = it.height }.clearOfEdges(WindowInsetsSides.Top).outOfReachUnderSheets(),
                        )
                        if (demoBand) DemoBand()
                        NoticeBar(state.notice, onIntent, Modifier.readBeforePanes())
                        OpenedByRequestBar(state.openedByRequest, onIntent, Modifier.readBeforePanes())
                        PaneArea(state, layoutClass, titles, start, { focusInside }, routeContent, Modifier.weight(1f).then(aboveWrites))
                        LeftWritesBar(writes, state.holdsInput, keyboard, onIntent)
                        ActivityPanel(state.bar.activityCount, onIntent)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    // On a phone held sideways the camera lies over the left or the right edge. The dock keeps clear of it by
                    // itself, so that its ground and the environment's band reach the edge.
                    val beside = Modifier.clearOfEdges(WindowInsetsSides.Horizontal)
                    // The upper edge is the band's where there is one: its ground goes up to it, behind the clock.
                    val top = Modifier.clearOfEdges(WindowInsetsSides.Top)
                    if (demoBand) DemoBand(beside.then(top))
                    PaneArea(
                        state,
                        layoutClass,
                        titles,
                        start,
                        { focusInside },
                        routeContent,
                        Modifier.weight(1f).then(beside).then(if (demoBand) Modifier else top).then(aboveWrites),
                    )
                    // Empty, it lies over the dock's edge: a screen reader hears nothing from what something else covers.
                    Column(if (writes.isEmpty()) beside.zIndex(1f) else beside) {
                        LeftWritesBar(writes, state.holdsInput, keyboard, onIntent)
                        NoticeBar(state.notice, onIntent)
                        OpenedByRequestBar(state.openedByRequest, onIntent)
                    }
                    ContextDock(state.bar, actions, Modifier.outOfReachUnderSheets(), demoSaid = demoBand)
                }
            }
            state.picker?.let { PickerOverlay(it, layoutClass, onIntent, with(LocalDensity.current) { breadcrumb.toDp() }, keyboard) }
            if (state.palette != null) palette()
            state.openCluster?.let { OpenClusterOverlay(it, layoutClass, onIntent) }
        }
    }
    // Keys reach the shell only through a focused node. Take focus back whenever no overlay holds it and nothing else has it.
    val overlayOpen = state.hasOverlay
    LaunchedEffect(overlayOpen) { if (!overlayOpen && !focusInside) focus.take() }
}

/**
 * The focus of the shell's root, which is no control and draws no ring. Only the shell puts the focus there. Tab and
 * Shift+Tab pass it by, because a stop there would show nothing.
 */
private class RinglessFocus {
    val requester = FocusRequester()

    /** No state of Compose: it is read when the focus is asked for, and its change must not take the focus away. */
    var open = false

    /** The focus was here or in the shell once, or was asked for. */
    var begun = false

    fun take() {
        begun = true
        open = true
        open = requester.requestFocus(FocusDirection.Enter)
    }
}

/** Before the focus target of the place. [alsoWhen] opens it to others than the shell. */
private fun Modifier.ringlessFocus(focus: RinglessFocus, alsoWhen: () -> Boolean = { false }): Modifier = this
    .onFocusChanged { focus.open = it.isFocused }
    .focusRequester(focus.requester)
    .focusProperties { canFocus = focus.open || alsoWhen() }

private fun actionsOf(onIntent: (ShellIntent) -> Unit) = ContextBarActions(
    onHome = { onIntent(ShellIntent.GoHome) },
    onPick = { onIntent(ShellIntent.OpenPicker(it)) },
    onPrevious = { onIntent(ShellIntent.Previous(it)) },
    onActivity = { onIntent(ShellIntent.Navigate(Route.Activity)) },
    onCommand = { onIntent(ShellIntent.OpenPalette()) },
    onCrumb = { onIntent(ShellIntent.PopTo(it)) },
    onCluster = { onIntent(ShellIntent.SelectCluster(it)) },
    onKind = { onIntent(ShellIntent.SelectKind(it)) },
    onSettings = { onIntent(ShellIntent.Navigate(Route.Settings)) },
)

/**
 * One or two panes from the drill stack. Each route keeps its saveable state (scroll position, filters) while it is
 * off screen, so popping back or resizing restores it. A route that left the stack for good (`DrillStack.kept`) loses
 * it: opened again, it starts afresh.
 *
 * Each pane slot has its own [PaneHandoff]: a namespace or kind switch replaces the route in a slot, and the new
 * content can keep what the old one showed on screen until its own data arrives (spec, "Loading and waiting").
 *
 * Each pane has one title, the screen's own or one the shell adds for a screen reader ([PaneTitle]). A screen that opens
 * gets the focus on it, for a keyboard and a screen reader, so both go on at the top of it; Back gives it to the control
 * the screen was left by. By touch alone the focus waits at the start of the pane, where the shell's keys work. A field of
 * the new screen that took the focus keeps it, and a list that stays beside its detail keeps it on its row.
 *
 * On an expanded window the list's table may ask for more than its share of the width ([PaneSplit]).
 */
@Composable
private fun PaneArea(
    state: ShellState,
    layoutClass: LayoutClass,
    titles: PaneTitles,
    start: QuietFocus,
    focusInShell: () -> Boolean,
    routeContent: @Composable (Route) -> Unit,
    modifier: Modifier,
) {
    val panes = PaneLayout.panesFor(state.stack, layoutClass)
    val holder = rememberSaveableStateHolder()
    // Saved with the activity: after rotation or process death the holder still has the state of every route shown
    // before, and a route that left the stack meanwhile must lose it too.
    val shown = rememberSaveable(saver = ShownKeysSaver) { mutableSetOf<String>() }
    val kept = state.stack.kept
    val focusAfter = LocalFocusAfterOverlay.current
    val wayBack = remember { WayBack() }
    // While the screen that goes is still composed: its controls are gone after this.
    remember(state.stack.top) { wayBack.goesTo(state.stack.top) { focusAfter?.leftBy() } }
    // After the frame that stopped composing them; the holder drops a key that is still composed only when it leaves.
    SideEffect {
        shown += listOfNotNull(panes.primary, panes.secondary).map { it.toString() }
        val keys = kept.mapTo(HashSet()) { it.toString() }
        shown.filter { it !in keys }.forEach { key ->
            holder.removeState(key)
            shown -= key
        }
        wayBack.keep(kept)
    }
    val primaryHandoff = remember { PaneHandoff() }
    val secondaryHandoff = remember { PaneHandoff() }
    val secondaryTitles = remember { PaneTitles() }
    val wish = remember { PaneWish() }
    var focusInPane by remember { mutableStateOf(false) }
    FocusOnArrival(panes, state.stack.top, wayBack, start, titles, secondaryTitles, focusInPane = { focusInPane }, focusInShell)
    val pane: @Composable (Route, PaneHandoff, PaneTitles, Int, Modifier) -> Unit = { route, handoff, paneTitles, rank, place ->
        val title = spokenRouteTitle(route, state.bar)
        SheetRegion(
            place.semantics {
                isTraversalGroup = true
                traversalIndex = PANE_FIRST + rank
            },
        ) {
            if (rank == 0) Box(Modifier.outOfReachUnderSheets().quietFocus(start))
            // A new one for each screen: of a node that keeps the focus a screen reader says nothing.
            key(route) { PaneTitle(title, paneTitles) }
            CompositionLocalProvider(
                LocalPaneHandoff provides handoff,
                LocalPaneTitles provides paneTitles,
                LocalPaneWish provides wish.takeIf { rank == 0 },
            ) {
                holder.SaveableStateProvider(route.toString()) { routeContent(route) }
            }
        }
    }
    val primary = Modifier.testTag(ShellTags.PRIMARY_PANE).onFocusChanged { focusInPane = it.hasFocus }
    val secondary = panes.secondary
    // The list keeps the narrower share; the detail has the long values. One layout for one pane and for two, so a list
    // that gets a detail beside it is not built again and keeps the focus on its row.
    val expanded = layoutClass == LayoutClass.EXPANDED
    Layout(
        content = {
            pane(panes.primary, primaryHandoff, titles, 0, primary)
            if (secondary != null) {
                VerticalDivider(color = Pock8sTheme.colors.line)
                pane(secondary, secondaryHandoff, secondaryTitles, 1, Modifier.testTag(ShellTags.SECONDARY_PANE))
            }
        },
        modifier = modifier.fillMaxWidth(),
    ) { parts, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        fun part(index: Int, width: Int) = parts[index].measure(Constraints.fixed(width.coerceAtLeast(0), height))
        if (parts.size == 1) {
            val whole = part(0, width)
            return@Layout layout(width, height) { whole.placeRelative(0, 0) }
        }
        // The list writes its wish as its composition is applied, before this is measured: the first frame has it.
        val need = wish.listLeast.takeIf { expanded }
        val line = PaneSplit.Divider.roundToPx()
        val list = PaneSplit.listPixels(this, width, if (expanded) LIST_SHARE_EXPANDED else LIST_SHARE_MEDIUM, need)
        val placed = listOf(part(0, list), part(1, line), part(2, width - list - line))
        layout(width, height) {
            var x = 0
            placed.forEach {
                it.placeRelative(x, 0)
                x += it.width
            }
        }
    }
}

private const val LIST_SHARE_MEDIUM = 0.45f
private const val LIST_SHARE_EXPANDED = 0.4f

/** The control each screen of the stack was left by, for Back. */
private class WayBack {
    private var top: Route? = null
    private val leftBy = HashMap<String, String>()

    fun goesTo(route: Route, control: () -> String?) {
        val from = top
        top = route
        if (from != null && from != route) {
            // Read once, as the screen goes: the pane must not follow the reader from control to control.
            Snapshot.withoutReadObservation(control)?.let { leftBy[from.toString()] = it }
        }
    }

    fun keep(routes: Set<Route>) {
        leftBy.keys.retainAll(routes.mapTo(HashSet()) { it.toString() })
    }

    fun take(route: Route): String? = leftBy.remove(route.toString())
}

/** Puts the focus where a screen that came on the display begins; said at [PaneArea]. */
@Composable
private fun FocusOnArrival(
    panes: Panes,
    top: Route,
    wayBack: WayBack,
    start: QuietFocus,
    titles: PaneTitles,
    secondaryTitles: PaneTitles,
    focusInPane: () -> Boolean,
    focusInShell: () -> Boolean,
) {
    val rule by rememberUpdatedState(rememberFocusRule())
    val reader by rememberUpdatedState(LocalReaderPlace.current)
    val cover = LocalSheetCover.current
    val focusAfter = LocalFocusAfterOverlay.current
    // The first screen leaves the focus at the shell's root, where the shell itself puts it.
    var arrived by remember { mutableStateOf(panes) }
    LaunchedEffect(panes) {
        val before = arrived
        if (before == panes) return@LaunchedEffect
        val opened = before.primary != panes.primary
        // Not over the way back of a sheet that closed on a list which stays.
        if (opened) focusAfter?.screenChanged()
        suspend fun settled() {
            withFrameNanos { }
            // The sheet over it has the focus; the screen gets it when the sheet has closed.
            if (cover?.any == true) {
                snapshotFlow { cover.any }.first { !it }
                withFrameNanos { }
            }
        }
        settled()
        rule.waitUntilKnown()
        settled()
        arrived = panes
        // A detail that opens beside its list is what the reader came for: it goes there, and Back brings it to the row again. The
        // keyboard's focus stays on the row, so that the arrows go on through the list. A list that is left alone keeps both,
        // unless their control went with the detail.
        val shows = rule.reader && panes.secondary != null && before.secondary != panes.secondary
        val stays = !shows && if (rule.reader) reader.mark() != null else focusInShell()
        if (!opened && stays) return@LaunchedEffect
        // The way back of a sheet that closed after the screen under it had changed.
        focusAfter?.screenChanged()
        // A field that asks for the focus as it appears keeps it.
        if (opened && focusInPane() && !start.active && !titles.active) return@LaunchedEffect
        val title = if (panes.secondary != null && (!opened || (shows && panes.secondary == top))) secondaryTitles else titles
        if (rule.moves) {
            val control = wayBack.take(top)
            if (control != null && focusAfter?.returnTo(control, rule) == true) return@LaunchedEffect
            if (title.request(reader)) return@LaunchedEffect
        }
        start.request()
    }
}

private val ShownKeysSaver: Saver<MutableSet<String>, ArrayList<String>> = Saver(
    save = { ArrayList(it) },
    restore = { it.toMutableSet() },
)

/**
 * The writes of screens that are not on the display, below the one that is and over none of it. They take at most a share of
 * the height above the [keyboard], but room for a countdown; more of them scroll, the countdowns first.
 */
@Composable
private fun LeftWritesBar(writes: List<LeftWrites>, holdsInput: Boolean, keyboard: WindowInsets, onIntent: (ShellIntent) -> Unit) {
    // Without writes it is there and takes no room: it still says that the last countdown was stopped, over the edge of what
    // stands below it, as a screen reader hears nothing from what something else covers.
    Box(
        Modifier.fillMaxWidth().then(if (writes.isEmpty()) Modifier.zIndex(1f) else Modifier.aboveKeyboard(keyboard)).layout {
                measurable,
                constraints,
            ->
            val share = (constraints.maxHeight * LEFT_WRITES_SHARE).toInt().coerceAtLeast(LEFT_WRITES_LEAST.roundToPx())
            val most = minOf(LEFT_WRITES_HEIGHT.roundToPx(), share, constraints.maxHeight)
            val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = most))
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        },
        contentAlignment = Alignment.Center,
    ) {
        LeftWritesHost(
            writes,
            onEvent = { onIntent(ShellIntent.Write(it)) },
            // Check opens the object above Home and would close an edit or a terminal: offered again once that is done.
            onOpen = if (holdsInput) null else ({ cluster, ref -> onIntent(ShellIntent.OpenObject(cluster, ref)) }),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

private val LEFT_WRITES_HEIGHT = 360.dp

/** What a countdown with its Cancel takes, on a phone held sideways too. */
private val LEFT_WRITES_LEAST = 120.dp
private const val LEFT_WRITES_SHARE = 0.45f

/** On an expanded window it stands above the panes and is read before them, elsewhere below them and after them. */
@Composable
private fun NoticeBar(notice: ShellNotice?, onIntent: (ShellIntent) -> Unit, modifier: Modifier = Modifier) {
    notice ?: return
    val text = when (notice) {
        ShellNotice.NO_PREVIOUS -> Res.string.shell_notice_no_previous
        ShellNotice.SWITCH_FAILED -> Res.string.shell_notice_switch_failed
        ShellNotice.WRITE_WINDOW_NOT_OPENED -> Res.string.shell_notice_write_window_not_opened
        ShellNotice.COPY_REFUSED -> Res.string.shell_notice_copy_refused
    }
    Surface(
        color = Pock8sTheme.colors.raised,
        modifier = modifier.fillMaxWidth().testTag(ShellTags.NOTICE).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val words = stringResource(text)
            Text(words, Modifier.weight(1f).padding(vertical = 8.dp).spokenInRow(words), style = MaterialTheme.typography.bodyMedium)
            TextAction(onClick = { onIntent(ShellIntent.DismissNotice) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.shell_dismiss))
            }
        }
    }
}

/**
 * Says that another app's request opened a cluster without a question: it brought a locked pock8s to the front, the
 * user unlocked, and the cluster opened. The code and name are the user's registration, drawn as untrusted text.
 * Dismiss ends it, as a lock or the next request does. It stands and is read where the [NoticeBar] is.
 */
@Composable
private fun OpenedByRequestBar(cluster: ClusterBadge?, onIntent: (ShellIntent) -> Unit, modifier: Modifier = Modifier) {
    cluster ?: return
    Surface(
        color = Pock8sTheme.colors.raised,
        modifier = modifier.fillMaxWidth().testTag(OpenClusterTags.OPENED).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // A group, so a screen reader hears which cluster it is before Dismiss, which stands beside both lines.
            Column(Modifier.weight(1f).semantics { isTraversalGroup = true }.padding(vertical = 8.dp)) {
                val words = stringResource(Res.string.open_cluster_opened)
                Text(words, Modifier.spokenInRow(words), style = MaterialTheme.typography.bodyMedium)
                // Whole, wrapped: the name is how the user tells which registration opened.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UntrustedText(cluster.code, style = Pock8sTheme.type.code)
                    UntrustedText(
                        cluster.name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = Int.MAX_VALUE,
                    )
                }
            }
            TextAction(onClick = { onIntent(ShellIntent.DismissNotice) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.shell_dismiss))
            }
        }
    }
}

/** The bottom panel of expanded windows, which opens the activity tray. It says so when no port-forward runs; nothing else is counted. */
@Composable
private fun ActivityPanel(count: Int, onIntent: (ShellIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    Column(Modifier.outOfReachUnderSheets()) {
        HorizontalDivider(color = colors.line)
        Row(
            Modifier
                .fillMaxWidth()
                .background(colors.raised)
                .clickable(role = Role.Button) {
                    onIntent(ShellIntent.Navigate(Route.Activity))
                }
                // Inside the ground and the area to tap, as at the dock: the system's gesture handle was drawn through the words.
                .clearOfEdges(WindowInsetsSides.Bottom)
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp)
                .testTag(ShellTags.ACTIVITY_PANEL),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Pock8sIcons.Activity, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
            Text(stringResource(Res.string.shell_activity), style = MaterialTheme.typography.labelLarge)
            if (count == 0) {
                val nothing = stringResource(Res.string.shell_activity_none)
                Text(
                    nothing,
                    Modifier.spokenInRow(nothing),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}

/** Home for [Route.Home], a placeholder for routes whose feature module plugs in later. */
@Composable
fun ShellRouteContent(route: Route, state: ShellState, onIntent: (ShellIntent) -> Unit) {
    when (route) {
        Route.Home -> HomeScreen(state.clusters, state.ready, onIntent)
        else -> PendingScreen(route, state.bar)
    }
}
