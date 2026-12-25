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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.johnnycube.pock8s.feature.shell.home.HomeScreen
import io.github.johnnycube.pock8s.feature.shell.picker.PickerOverlay
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_opened
import io.github.johnnycube.pock8s.feature.shell.resources.shell_activity
import io.github.johnnycube.pock8s.feature.shell.resources.shell_activity_none
import io.github.johnnycube.pock8s.feature.shell.resources.shell_dismiss
import io.github.johnnycube.pock8s.feature.shell.resources.shell_notice_no_previous
import io.github.johnnycube.pock8s.feature.shell.resources.shell_notice_switch_failed
import io.github.johnnycube.pock8s.feature.shell.resources.shell_notice_write_window_not_opened
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.action.LeftWritesHost
import io.github.johnnycube.pock8s.ui.activity.LocalPaneHandoff
import io.github.johnnycube.pock8s.ui.activity.PaneHandoff
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextBarActions
import io.github.johnnycube.pock8s.ui.context.ContextBreadcrumb
import io.github.johnnycube.pock8s.ui.context.ContextDock
import io.github.johnnycube.pock8s.ui.context.ContextRail
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.clearOfEdges
import io.github.johnnycube.pock8s.ui.overlay.LocalFocusAfterOverlay
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

object ShellTags {
    const val ROOT = "shell-root"
    const val PRIMARY_PANE = "shell-primary-pane"
    const val SECONDARY_PANE = "shell-secondary-pane"
    const val ACTIVITY_PANEL = "shell-activity-panel"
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
 * The k9s keys work while no text field holds focus: `:` and Ctrl or Cmd with K open the palette, `/` opens it for a
 * filter, Esc goes back, `0` selects all namespaces.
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
    val focus = remember { FocusRequester() }
    val actions = remember(onIntent) { actionsOf(onIntent) }
    // A screen's own sheet hands the keyboard back to the shell when it closes, as the shell's overlays do below.
    val screens: @Composable (Route) -> Unit = { route ->
        CompositionLocalProvider(LocalFocusAfterOverlay provides focus) { routeContent(route) }
    }
    // With the bar of the writes on top of the keyboard, the keyboard covers nothing of the screen above the bar.
    val aboveWrites = if (writes.isEmpty()) Modifier else Modifier.consumeWindowInsets(keyboard)
    // Another app's request is taken only while the shell is on the screen: not behind the QR scanner, a login's browser
    // tab or another app.
    val currentOnIntent by rememberUpdatedState(onIntent)
    LifecycleStartEffect(Unit) {
        currentOnIntent(ShellIntent.ShellOnScreen(true))
        onStopOrDispose { currentOnIntent(ShellIntent.ShellOnScreen(false)) }
    }
    Box(
        modifier
            .fillMaxSize()
            .background(Pock8sTheme.colors.canvas)
            .testTag(ShellTags.ROOT)
            .focusRequester(focus)
            .focusable()
            // While another app's request asks, only Back and Esc act, so no key opens anything behind the question.
            .onKeyEvent { event ->
                val intent = KeyPress.of(event)?.let(ShellKeys::intentFor)
                val acts = intent != null && (state.openCluster == null || intent == ShellIntent.Back)
                if (acts && intent != null) onIntent(intent)
                acts
            },
    ) {
        if (layoutClass == LayoutClass.EXPANDED) {
            Row(Modifier.fillMaxSize().clearOfEdges(WindowInsetsSides.Horizontal)) {
                ContextRail(state.bar, state.rail, actions)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    ContextBreadcrumb(state.bar, actions, Modifier.clearOfEdges(WindowInsetsSides.Top))
                    NoticeBar(state.notice, onIntent)
                    OpenedByRequestBar(state.openedByRequest, onIntent)
                    PaneArea(state, layoutClass, screens, Modifier.weight(1f).then(aboveWrites))
                    LeftWritesBar(writes, state.holdsInput, keyboard, onIntent)
                    ActivityPanel(state.bar.activityCount, onIntent)
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                // On a phone held sideways the camera lies over the left or the right edge. The dock keeps clear of it by
                // itself, so that its ground and the environment's band reach the edge.
                val beside = Modifier.clearOfEdges(WindowInsetsSides.Horizontal)
                PaneArea(
                    state,
                    layoutClass,
                    screens,
                    Modifier.weight(1f).then(beside).clearOfEdges(WindowInsetsSides.Top).then(aboveWrites),
                )
                Column(beside) {
                    LeftWritesBar(writes, state.holdsInput, keyboard, onIntent)
                    NoticeBar(state.notice, onIntent)
                    OpenedByRequestBar(state.openedByRequest, onIntent)
                }
                ContextDock(state.bar, actions)
            }
        }
        state.picker?.let { PickerOverlay(it, layoutClass, onIntent) }
        if (state.palette != null) palette()
        state.openCluster?.let { OpenClusterOverlay(it, layoutClass, onIntent) }
    }
    // Keys reach the shell only through a focused node. Take focus back whenever no overlay holds it.
    val overlayOpen = state.hasOverlay
    LaunchedEffect(overlayOpen) { if (!overlayOpen) focus.requestFocus() }
}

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
 */
@Composable
private fun PaneArea(state: ShellState, layoutClass: LayoutClass, routeContent: @Composable (Route) -> Unit, modifier: Modifier) {
    val panes = PaneLayout.panesFor(state.stack, layoutClass)
    val holder = rememberSaveableStateHolder()
    // Saved with the activity: after rotation or process death the holder still has the state of every route shown
    // before, and a route that left the stack meanwhile must lose it too.
    val shown = rememberSaveable(saver = ShownKeysSaver) { mutableSetOf<String>() }
    val kept = state.stack.kept
    // After the frame that stopped composing them; the holder drops a key that is still composed only when it leaves.
    SideEffect {
        shown += listOfNotNull(panes.primary, panes.secondary).map { it.toString() }
        val keys = kept.mapTo(HashSet()) { it.toString() }
        shown.filter { it !in keys }.forEach { key ->
            holder.removeState(key)
            shown -= key
        }
    }
    val primaryHandoff = remember { PaneHandoff() }
    val secondaryHandoff = remember { PaneHandoff() }
    val pane: @Composable (Route, PaneHandoff) -> Unit = { route, handoff ->
        CompositionLocalProvider(LocalPaneHandoff provides handoff) {
            holder.SaveableStateProvider(route.toString()) { routeContent(route) }
        }
    }
    val secondary = panes.secondary
    if (secondary == null) {
        Box(modifier.fillMaxWidth().testTag(ShellTags.PRIMARY_PANE)) { pane(panes.primary, primaryHandoff) }
    } else {
        // The list keeps the narrower share; the detail has the long values.
        val listShare = if (layoutClass == LayoutClass.MEDIUM) 0.45f else 0.4f
        Row(modifier.fillMaxWidth()) {
            Box(Modifier.weight(listShare).fillMaxHeight().testTag(ShellTags.PRIMARY_PANE)) { pane(panes.primary, primaryHandoff) }
            VerticalDivider(color = Pock8sTheme.colors.line)
            Box(Modifier.weight(1f - listShare).fillMaxHeight().testTag(ShellTags.SECONDARY_PANE)) { pane(secondary, secondaryHandoff) }
        }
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
    if (writes.isEmpty()) return
    Box(
        Modifier.fillMaxWidth().aboveKeyboard(keyboard).layout { measurable, constraints ->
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

@Composable
private fun NoticeBar(notice: ShellNotice?, onIntent: (ShellIntent) -> Unit) {
    notice ?: return
    val text = when (notice) {
        ShellNotice.NO_PREVIOUS -> Res.string.shell_notice_no_previous
        ShellNotice.SWITCH_FAILED -> Res.string.shell_notice_switch_failed
        ShellNotice.WRITE_WINDOW_NOT_OPENED -> Res.string.shell_notice_write_window_not_opened
    }
    Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            TextAction(onClick = { onIntent(ShellIntent.DismissNotice) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.shell_dismiss))
            }
        }
    }
}

/**
 * Says that another app's request opened a cluster without a question: it brought a locked pock8s to the front, the
 * user unlocked, and the cluster opened. The code and name are the user's registration, drawn as untrusted text.
 * Dismiss ends it, as a lock or the next request does.
 */
@Composable
private fun OpenedByRequestBar(cluster: ClusterBadge?, onIntent: (ShellIntent) -> Unit) {
    cluster ?: return
    Surface(
        color = Pock8sTheme.colors.raised,
        modifier = Modifier.fillMaxWidth().testTag(OpenClusterTags.OPENED).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(stringResource(Res.string.open_cluster_opened), style = MaterialTheme.typography.bodyMedium)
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

/** The bottom panel of expanded windows: the count of running port-forwards, which opens the activity tray. */
@Composable
private fun ActivityPanel(count: Int, onIntent: (ShellIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    Column {
        HorizontalDivider(color = colors.line)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .background(colors.raised)
                .clickable(role = Role.Button, onClickLabel = stringResource(Res.string.shell_activity)) {
                    onIntent(ShellIntent.Navigate(Route.Activity))
                }
                .padding(horizontal = 16.dp)
                .testTag(ShellTags.ACTIVITY_PANEL),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Pock8sIcons.Activity, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
            Text(stringResource(Res.string.shell_activity), style = MaterialTheme.typography.labelLarge)
            if (count == 0) {
                Text(
                    stringResource(Res.string.shell_activity_none),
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
