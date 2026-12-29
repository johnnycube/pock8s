package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.action_checking
import io.github.johnnycube.pock8s.feature.detail.generated.action_containers
import io.github.johnnycube.pock8s.feature.detail.generated.action_copy_name
import io.github.johnnycube.pock8s.feature.detail.generated.action_edit
import io.github.johnnycube.pock8s.feature.detail.generated.action_jobs
import io.github.johnnycube.pock8s.feature.detail.generated.action_logs
import io.github.johnnycube.pock8s.feature.detail.generated.action_missing_permission
import io.github.johnnycube.pock8s.feature.detail.generated.action_namespace
import io.github.johnnycube.pock8s.feature.detail.generated.action_not_checked
import io.github.johnnycube.pock8s.feature.detail.generated.action_pods
import io.github.johnnycube.pock8s.feature.detail.generated.action_port_forward
import io.github.johnnycube.pock8s.feature.detail.generated.action_shell
import io.github.johnnycube.pock8s.feature.detail.generated.action_unavailable
import io.github.johnnycube.pock8s.feature.detail.generated.back
import io.github.johnnycube.pock8s.feature.detail.generated.branch_list
import io.github.johnnycube.pock8s.feature.detail.generated.branch_map
import io.github.johnnycube.pock8s.feature.detail.generated.close
import io.github.johnnycube.pock8s.feature.detail.generated.collapse
import io.github.johnnycube.pock8s.feature.detail.generated.container_ephemeral
import io.github.johnnycube.pock8s.feature.detail.generated.container_init
import io.github.johnnycube.pock8s.feature.detail.generated.container_logs
import io.github.johnnycube.pock8s.feature.detail.generated.container_not_ready
import io.github.johnnycube.pock8s.feature.detail.generated.container_ready
import io.github.johnnycube.pock8s.feature.detail.generated.container_restarts
import io.github.johnnycube.pock8s.feature.detail.generated.container_shell
import io.github.johnnycube.pock8s.feature.detail.generated.copied
import io.github.johnnycube.pock8s.feature.detail.generated.copied_sensitive
import io.github.johnnycube.pock8s.feature.detail.generated.copied_value
import io.github.johnnycube.pock8s.feature.detail.generated.deleted
import io.github.johnnycube.pock8s.feature.detail.generated.deleted_banner
import io.github.johnnycube.pock8s.feature.detail.generated.deleted_gone
import io.github.johnnycube.pock8s.feature.detail.generated.dismiss
import io.github.johnnycube.pock8s.feature.detail.generated.drill_failed
import io.github.johnnycube.pock8s.feature.detail.generated.event_count
import io.github.johnnycube.pock8s.feature.detail.generated.event_last_seen
import io.github.johnnycube.pock8s.feature.detail.generated.event_normal
import io.github.johnnycube.pock8s.feature.detail.generated.event_warning
import io.github.johnnycube.pock8s.feature.detail.generated.events_empty
import io.github.johnnycube.pock8s.feature.detail.generated.events_forbidden
import io.github.johnnycube.pock8s.feature.detail.generated.events_unreachable
import io.github.johnnycube.pock8s.feature.detail.generated.expand
import io.github.johnnycube.pock8s.feature.detail.generated.failed_title
import io.github.johnnycube.pock8s.feature.detail.generated.field_describe
import io.github.johnnycube.pock8s.feature.detail.generated.forbidden_counter
import io.github.johnnycube.pock8s.feature.detail.generated.forbidden_title
import io.github.johnnycube.pock8s.feature.detail.generated.hidden_value
import io.github.johnnycube.pock8s.feature.detail.generated.hidden_value_length
import io.github.johnnycube.pock8s.feature.detail.generated.hint_not_allowed
import io.github.johnnycube.pock8s.feature.detail.generated.hint_not_checked
import io.github.johnnycube.pock8s.feature.detail.generated.hint_not_checked_body
import io.github.johnnycube.pock8s.feature.detail.generated.hint_pack_action
import io.github.johnnycube.pock8s.feature.detail.generated.label_filter
import io.github.johnnycube.pock8s.feature.detail.generated.logs_missing_permission
import io.github.johnnycube.pock8s.feature.detail.generated.message_of
import io.github.johnnycube.pock8s.feature.detail.generated.meta_age
import io.github.johnnycube.pock8s.feature.detail.generated.meta_created
import io.github.johnnycube.pock8s.feature.detail.generated.meta_deletion
import io.github.johnnycube.pock8s.feature.detail.generated.meta_generation
import io.github.johnnycube.pock8s.feature.detail.generated.meta_namespace
import io.github.johnnycube.pock8s.feature.detail.generated.meta_resource_version
import io.github.johnnycube.pock8s.feature.detail.generated.meta_uid
import io.github.johnnycube.pock8s.feature.detail.generated.no_conditions
import io.github.johnnycube.pock8s.feature.detail.generated.no_containers
import io.github.johnnycube.pock8s.feature.detail.generated.pack_actions_from
import io.github.johnnycube.pock8s.feature.detail.generated.pack_actions_note
import io.github.johnnycube.pock8s.feature.detail.generated.prometheus_warning_hidden
import io.github.johnnycube.pock8s.feature.detail.generated.prometheus_warning_not_hidden
import io.github.johnnycube.pock8s.feature.detail.generated.retry
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_shown_spoken
import io.github.johnnycube.pock8s.feature.detail.generated.section_annotations
import io.github.johnnycube.pock8s.feature.detail.generated.section_conditions
import io.github.johnnycube.pock8s.feature.detail.generated.section_data
import io.github.johnnycube.pock8s.feature.detail.generated.section_finalizers
import io.github.johnnycube.pock8s.feature.detail.generated.section_labels
import io.github.johnnycube.pock8s.feature.detail.generated.section_metadata
import io.github.johnnycube.pock8s.feature.detail.generated.section_owners
import io.github.johnnycube.pock8s.feature.detail.generated.section_prometheus
import io.github.johnnycube.pock8s.feature.detail.generated.section_spec
import io.github.johnnycube.pock8s.feature.detail.generated.section_status
import io.github.johnnycube.pock8s.feature.detail.generated.section_usage
import io.github.johnnycube.pock8s.feature.detail.generated.shown_value
import io.github.johnnycube.pock8s.feature.detail.generated.tab_containers
import io.github.johnnycube.pock8s.feature.detail.generated.tab_events
import io.github.johnnycube.pock8s.feature.detail.generated.tab_overview
import io.github.johnnycube.pock8s.feature.detail.generated.tab_yaml
import io.github.johnnycube.pock8s.feature.detail.generated.unreachable_banner
import io.github.johnnycube.pock8s.feature.detail.generated.unreachable_nothing_loaded
import io.github.johnnycube.pock8s.feature.detail.generated.value_not_copied
import io.github.johnnycube.pock8s.feature.detail.generated.value_of
import io.github.johnnycube.pock8s.feature.detail.generated.writes_note
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_failed
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealBar
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealModel
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealPhase
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealToggle
import io.github.johnnycube.pock8s.feature.detail.reveal.ShownValueBlock
import io.github.johnnycube.pock8s.feature.detail.reveal.ValueProblemText
import io.github.johnnycube.pock8s.feature.detail.reveal.hiddenSpoken
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlViewer
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlViewerState
import io.github.johnnycube.pock8s.feature.detail.yaml.rememberYamlViewerState
import io.github.johnnycube.pock8s.ui.access.CommandText
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.access.missingPermissionText
import io.github.johnnycube.pock8s.ui.access.permissionText
import io.github.johnnycube.pock8s.ui.action.ActionFlowHost
import io.github.johnnycube.pock8s.ui.action.ActionStep
import io.github.johnnycube.pock8s.ui.action.NoticeRoom
import io.github.johnnycube.pock8s.ui.action.PackActionHost
import io.github.johnnycube.pock8s.ui.action.PackEvent
import io.github.johnnycube.pock8s.ui.action.PackStep
import io.github.johnnycube.pock8s.ui.action.endsAbove
import io.github.johnnycube.pock8s.ui.action.standardActionTitle
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.ButtonProgress
import io.github.johnnycube.pock8s.ui.activity.RetryHold
import io.github.johnnycube.pock8s.ui.activity.keptWhileBusy
import io.github.johnnycube.pock8s.ui.activity.outlineKeptWhileBusy
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.activity.rememberRetryHold
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.clipboard.WhenSensitiveCopyGone
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureAdvice
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.kubectl
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.onSecondaryClick
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.denseRow
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.layout.lowWindow
import io.github.johnnycube.pock8s.ui.layout.typingInLittleHeight
import io.github.johnnycube.pock8s.ui.list.lazyKeys
import io.github.johnnycube.pock8s.ui.metrics.PrometheusSection
import io.github.johnnycube.pock8s.ui.metrics.UsageSection
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.overlay.StaysInReach
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.speech.ConnectionAnnouncer
import io.github.johnnycube.pock8s.ui.speech.keptWhileRead
import io.github.johnnycube.pock8s.ui.speech.sentences
import io.github.johnnycube.pock8s.ui.speech.spokenAge
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.speech.spokenTimes
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.status.stateBeside
import io.github.johnnycube.pock8s.ui.status.statusWord
import io.github.johnnycube.pock8s.ui.text.ExpandableUntrustedText
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

const val DETAIL_TAG = "detail"
internal const val OVERVIEW_TAG = "detail-overview"

/** Cap for messages and condition texts: long enough for a real controller message, short enough for one row. */
internal const val MESSAGE_LENGTH: Int = 4096

/** The field trees' column, when the overview is wide enough to have two. */
internal const val TREES_TAG = "detail-trees"
internal const val WRITE_ACTIONS_TAG = "detail-writes"

/** The pack's actions of the detail. */
internal const val PACK_ACTIONS_TAG = "detail-pack-actions"
internal const val ACTION_HINT_TAG = "detail-action-hint"
internal const val ACTION_HINT_CLOSE_TAG = "detail-action-hint-close"

internal fun packActionTag(id: String) = "detail-pack-action-$id"
internal const val MISSING_PERMISSION_TAG = "detail-missing-permission"
internal const val YAML_EDIT_ROW_TAG = "detail-yaml-edit-row"
internal const val YAML_EDIT_TAG = "detail-yaml-edit"

internal fun treeLineTag(id: String): String = "tree:$id"

internal fun containerTag(name: String): String = "container:$name"

internal const val DELETED_TAG = "detail-deleted"
internal const val LOGS_ACTION_TAG = "detail-logs"
internal const val SHELL_ACTION_TAG = "detail-shell"
internal const val PORT_FORWARD_ACTION_TAG = "detail-port-forward"

internal fun containerShellTag(name: String) = "detail-container-shell-$name"

/** View state of the detail that is not in the ViewModel: folds, sections and scroll positions, all saved. */
class DetailViewState(
    val overview: LazyListState,
    /** The field trees' own column when the overview is split in two. */
    val trees: LazyListState,
    val yaml: YamlViewerState,
)

@Composable
fun rememberDetailViewState(): DetailViewState {
    val overview = rememberLazyListState()
    val trees = rememberLazyListState()
    val yaml = rememberYamlViewerState()
    return remember(overview, trees, yaml) { DetailViewState(overview, trees, yaml) }
}

/**
 * The detail of any object. Stateless: [state] in, [onIntent] out. [onClose] is the pane's close button on medium and
 * expanded windows; [onBack] the full-screen back on compact windows. Exactly one is set by the shell, and neither when
 * a screenshot shows the content alone.
 */
@Composable
fun DetailScreen(
    state: DetailState,
    onIntent: (DetailIntent) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Boolean = { false },
    onBack: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    view: DetailViewState = rememberDetailViewState(),
    onCopySensitive: (String) -> Boolean = { false },
    /** A Secret's value, copied exactly or not at all; false when nothing was copied. */
    onCopySecret: (String) -> Boolean = { false },
    keyboard: WindowInsets = WindowInsets.ime,
) {
    // Esc closes an open description before the shell takes it for Back. Keys arrive here while the focus is inside the
    // detail, which it is after a row was described; the platform's back gesture is the app's to route. Esc also hides
    // a Secret's values, and no key shows one: Show always asks for the verification first.
    val revealing = state.reveal.phase != RevealPhase.Closed
    val closesField = Modifier.onPreviewKeyEvent { event ->
        ((state.field != null || revealing) && event.key == Key.Escape).also { closes ->
            if (closes && event.type == KeyEventType.KeyDown) {
                if (revealing) onIntent(DetailIntent.HideValues)
                if (state.field != null) onIntent(DetailIntent.CloseField)
            }
        }
    }
    val open = state.field != null
    // The row a description was opened from has the focus again when it closes, so the keyboard goes on from there.
    val origin = remember { FieldOrigin() }
    LaunchedEffect(open) { if (!open) origin.restore() }
    val room = remember { NoticeRoom() }
    Box(modifier.fillMaxSize().testTag(DETAIL_TAG).then(closesField)) {
        SheetRegion(Modifier.endsAbove(room)) {
            CompositionLocalProvider(LocalFieldOrigin provides origin) {
                DetailContent(state, onIntent, onCopy, onCopySensitive, onCopySecret, onBack, onClose, view, keyboard)
            }
        }
        state.field?.let { FieldDescriptionSheet(it, state.ref, onIntent) }
        ActionFlowHost(state.action, LocalLayoutClass.current, onEvent = { onIntent(DetailIntent.Action(it)) }, room = room)
        PackActionHost(state.packAction, LocalLayoutClass.current, onEvent = { onIntent(DetailIntent.Pack(it)) }, room = room)
        // Also under a sheet of the list beside the detail.
        StaysInReach(state.action.step is ActionStep.Counting || state.packAction.step is PackStep.Counting)
    }
}

/** Remembers which row opened the description, to give it the focus back. */
private class FieldOrigin {
    private var row: FocusRequester? = null

    fun opened(from: FocusRequester) {
        row = from
    }

    fun restore() {
        val from = row ?: return
        row = null
        // A row scrolled away or gone with an update has no node to focus; the focus then stays where it is.
        try {
            from.requestFocus()
        } catch (_: IllegalStateException) {
        }
    }
}

private val LocalFieldOrigin = staticCompositionLocalOf<FieldOrigin?> { null }

@Composable
private fun DetailContent(
    state: DetailState,
    onIntent: (DetailIntent) -> Unit,
    onCopy: (String) -> Boolean,
    onCopySensitive: (String) -> Boolean,
    onCopySecret: (String) -> Boolean,
    onBack: (() -> Unit)?,
    onClose: (() -> Unit)?,
    view: DetailViewState,
    keyboard: WindowInsets,
) {
    val layout = LocalLayoutClass.current
    val activity = state.activity
    val shown = rememberActivityShown(activity != null)
    val description = activityDescription(state, activity)
    // A failure keeps its place while its Retry runs, instead of blinking through the loading state.
    val retryHold = rememberRetryHold<DetailPhase>(loading = state.phase == DetailPhase.Loading)
    val held = retryHold.heldWhile(state.phase == DetailPhase.Loading)
    val retry: () -> Unit = {
        retryHold.hold(state.phase)
        onIntent(DetailIntent.Retry)
    }
    val resolve: () -> Unit = { onIntent(DetailIntent.Resolve) }
    // The YAML's failure stays in the same way. Held here, as the bar above the tab has to know that no skeleton says the loading.
    val yamlLoading = state.yaml == YamlTabState.NotLoaded || state.yaml == YamlTabState.Loading
    val yamlHold = rememberRetryHold<YamlTabState.Failed>(yamlLoading)
    val skeletonShown = shown && when (activity) {
        DetailActivity.LOADING -> state.overview == null && held == null
        DetailActivity.LOADING_EVENTS -> state.overview != null
        DetailActivity.LOADING_YAML -> state.overview != null && yamlHold.heldWhile(yamlLoading) == null
        else -> false
    }
    // The search of the YAML has little height above the keyboard of a phone held sideways: the name and the tabs come back after.
    val searching = state.tab == DetailTab.YAML && view.yaml.searching && typingInLittleHeight(keyboard)
    // Beside a list the keyboard that its filter opens lies over this pane too.
    Column(Modifier.fillMaxSize().aboveKeyboard(keyboard)) {
        if (!searching) Header(state, onBack, onClose)
        if (state.tabs.size > 1 && !searching) {
            PrimaryScrollableTabRow(
                selectedTabIndex = state.tabs.indexOf(state.tab).coerceAtLeast(0),
                modifier = Modifier.keepsReach(),
                edgePadding = 8.dp,
                divider = { HorizontalDivider(color = Pock8sTheme.colors.line) },
            ) {
                state.tabs.forEach { tab ->
                    Tab(
                        selected = tab == state.tab,
                        onClick = { onIntent(DetailIntent.SelectTab(tab)) },
                        text = { Text(stringResource(tab.title())) },
                        // The mark under the tab is the accent; the words are ink.
                        selectedContentColor = Pock8sTheme.colors.text,
                        unselectedContentColor = Pock8sTheme.colors.textMuted,
                    )
                }
            }
        }
        // On the edge under the tabs; it takes no height, so nothing below moves when it comes or goes. A skeleton
        // that is shown carries the description itself.
        ActivityBar(activity != null, if (skeletonShown) null else description, shown = shown)
        ConnectionAnnouncer(state.clusterId, state.cluster, state.connection)
        PhaseBanner(state, held ?: state.phase, retry, retrying = held != null)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val overview = state.overview
            when {
                // One branch with or without a retry running, so Retry keeps its place and its focus.
                overview == null && (held != null || state.phase != DetailPhase.Loading) ->
                    Unavailable(state, held ?: state.phase, onCopy, retry, resolve, retrying = held != null)
                overview == null -> if (shown) OverviewSkeleton(layout, description.orEmpty())
                state.tab == DetailTab.OVERVIEW -> Overview(state, overview, layout, onIntent, onCopy, onCopySecret, view, keyboard)
                state.tab == DetailTab.CONTAINERS ->
                    ContainersTab(state.containers, state.actions.logs, state.actions.shell, onIntent, keyboard)
                state.tab == DetailTab.EVENTS -> EventsTab(state.events, state.now, shown, description.orEmpty(), keyboard)
                state.tab == DetailTab.YAML -> YamlTab(
                    state.yaml,
                    yamlHold,
                    onIntent,
                    onCopySensitive,
                    view.yaml,
                    shown,
                    description.orEmpty(),
                    // The overview's own model of Edit YAML, absent where the kind offers no update.
                    edit = state.actions.writes.firstOrNull { it.action == null },
                    keyboard = keyboard,
                )
            }
        }
        state.message?.let { MessageBar(it, onIntent) }
    }
}

private fun DetailTab.title(): StringResource = when (this) {
    DetailTab.OVERVIEW -> Res.string.tab_overview
    DetailTab.CONTAINERS -> Res.string.tab_containers
    DetailTab.EVENTS -> Res.string.tab_events
    DetailTab.YAML -> Res.string.tab_yaml
}

@Composable
private fun Header(state: DetailState, onBack: (() -> Unit)?, onClose: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().keepsReach().padding(start = 4.dp, end = 8.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconAction(Pock8sIcons.Back, stringResource(Res.string.back), onBack) else Spacer(Modifier.width(12.dp))
        // With large text the status moves beside the namespace, under the name, which gets the width and two lines:
        // beside the badge, a Secret's or a Deployment's name showed as "secret…" at twice the font size on a narrow
        // phone. The header keeps its two lines, so the YAML tab's first line stays in view on a small phone.
        val stacked = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
        val badge: @Composable () -> Unit = {
            // The last known health of an object that is gone would read as the one it has. Without a last known state it may
            // never have been there, and the page says that it does not exist.
            if (state.phase == DetailPhase.Deleted && state.overview != null) {
                DeletedBadge()
            } else {
                state.overview?.let { overview ->
                    overview.health?.let { StatusBadge(it, reason = overview.reason, style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
        Column(Modifier.weight(1f)) {
            UntrustedText(
                state.ref.label,
                style = MaterialTheme.typography.titleMedium,
                maxLines = if (stacked) 2 else 1,
                modifier = Modifier.screenTitle(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UntrustedText(
                    listOfNotNull(state.ref.namespace, state.cluster).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (stacked) badge()
            }
        }
        if (!stacked) badge()
        if (onClose != null) IconAction(Pock8sIcons.Close, stringResource(Res.string.close), onClose, tint = Pock8sTheme.colors.textMuted)
    }
}

/** In place of the health of an object that is gone; the glyph is that of the line under the header. */
@Composable
private fun DeletedBadge() {
    Row(
        Modifier.testTag(DELETED_TAG),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusGlyph(HealthState.SUSPENDED)
        Text(stringResource(Res.string.deleted), style = MaterialTheme.typography.labelLarge, color = Pock8sTheme.colors.text)
    }
}

/** From this font scale on, the detail's status stands under the object's name and a field's value under its key. */
private const val STACKED_FONT_SCALE = 1.5f

@Composable
private fun PhaseBanner(state: DetailState, phase: DetailPhase, retry: () -> Unit, retrying: Boolean) {
    val spoken = (phase as? DetailPhase.Unreachable)?.let {
        stringResource(Res.string.unreachable_banner, spokenAge(it.since, state.now))
    }
    val text = when {
        phase is DetailPhase.Deleted && state.overview != null -> stringResource(Res.string.deleted_banner)
        phase is DetailPhase.Unreachable && state.overview != null -> stringResource(
            Res.string.unreachable_banner,
            formatAge(phase.since, state.now),
        )
        else -> null
    } ?: return
    Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusGlyph(if (phase is DetailPhase.Deleted) HealthState.SUSPENDED else HealthState.UNKNOWN, size = 16.dp)
            Text(text, Modifier.weight(1f).padding(start = 8.dp).spokenAs(spoken), style = MaterialTheme.typography.bodySmall)
            if (phase is DetailPhase.Unreachable) {
                TextAction(
                    // Enabled while it retries, so a focus on it is kept; a tap then does nothing.
                    onClick = { if (!retrying) retry() },
                    busy = retrying,
                ) { ButtonProgress(retrying) { Text(stringResource(Res.string.retry)) } }
            }
        }
    }
}

/** No object to show: gone, forbidden, unreachable without data, or failed. Each says what happened. */
@Composable
private fun Unavailable(
    state: DetailState,
    phase: DetailPhase,
    onCopy: (String) -> Boolean,
    retry: () -> Unit,
    resolve: () -> Unit,
    retrying: Boolean,
) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (phase) {
            // Loading shows the skeleton instead (DetailScreen); Ready always has an overview.
            DetailPhase.Loading, DetailPhase.Ready -> Unit
            DetailPhase.Deleted -> Text(stringResource(Res.string.deleted_gone), style = MaterialTheme.typography.titleMedium)
            is DetailPhase.Forbidden -> {
                Headline(HealthState.SUSPENDED, stringResource(Res.string.forbidden_title))
                // The namespace is the cluster's text.
                WholeUntrustedText(stringResource(Res.string.forbidden_counter, phase.failure.missingPermission()))
                // No command when a word of the cluster is not plain: the permission above is what there is to send.
                phase.failure.kubectl()?.takeUnless { state.clusterId.isDemo }?.let { command ->
                    CommandText(command)
                    OutlinedButton(onClick = { onCopy(command) }) { CopyCheckLabel() }
                }
            }
            is DetailPhase.Unreachable -> FailureBlock(
                // Not the banner's words: there is no last known state on this screen.
                stringResource(Res.string.unreachable_nothing_loaded, formatAge(phase.since, state.now)),
                phase.cause,
                retry,
                resolve,
                retrying,
                HealthState.UNKNOWN,
                spokenTitle = stringResource(Res.string.unreachable_nothing_loaded, spokenAge(phase.since, state.now)),
            )
            is DetailPhase.Failed -> FailureBlock(stringResource(Res.string.failed_title), phase.failure, retry, resolve, retrying)
        }
    }
}

@Composable
private fun FailureBlock(
    title: String,
    failure: KubeFailure,
    retry: () -> Unit,
    resolve: () -> Unit,
    retrying: Boolean,
    health: HealthState = HealthState.FAILED,
    spokenTitle: String? = null,
) {
    Headline(health, title, spokenTitle)
    UntrustedText(
        failureAdvice(failure),
        allowLineBreaks = true,
        maxLength = MESSAGE_LENGTH,
        maxLines = Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
    )
    FailureAction(failure, onRetry = retry, onResolve = resolve, retrying = retrying)
}

/** Retry that shows its progress inside, at its own size, while the retry runs (spec, "Loading and waiting"). */
@Composable
internal fun RetryButton(retrying: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        // Enabled while it retries, so a focus on it is kept; a tap then does nothing.
        onClick = { if (!retrying) onClick() },
        colors = ButtonDefaults.outlinedButtonColors().keptWhileBusy(retrying),
        border = outlineKeptWhileBusy(enabled = true, busy = retrying),
    ) { ButtonProgress(retrying) { Text(stringResource(Res.string.retry)) } }
}

@Composable
private fun Overview(
    state: DetailState,
    overview: OverviewModel,
    layout: LayoutClass,
    onIntent: (DetailIntent) -> Unit,
    onCopy: (String) -> Boolean,
    onCopySecret: (String) -> Boolean,
    view: DetailViewState,
    keyboard: WindowInsets,
) {
    var labelsOpen by rememberSaveable { mutableStateOf(true) }
    var annotationsOpen by rememberSaveable { mutableStateOf(false) }
    // The reveal's bar stands above the values the last Show was tapped among: a Secret's annotations or its data.
    var askedAnnotation by rememberSaveable { mutableStateOf(false) }
    val barAtAnnotations = askedAnnotation && annotationsOpen
    fun reveals(annotations: Boolean) = RevealRows(
        state.reveal,
        state.ref.name,
        onIntent = {
            if (it is DetailIntent.ShowValue) askedAnnotation = annotations
            onIntent(it)
        },
    ) { copied -> onIntent(if (onCopySecret(copied)) DetailIntent.ValueCopied else DetailIntent.ValueNotCopied) }
    // Branches below the first level start closed; this holds the ones the user toggled, so updates keep the folds.
    var toggled by rememberSaveable { mutableStateOf(listOf<String>()) }
    val toggledSet = toggled.toSet()
    fun collapsed(lines: List<TreeLine>): Set<String> =
        lines.filter { it.value is TreeValue.Branch && ((it.depth >= 1) != (it.id in toggledSet)) }.mapTo(HashSet()) { it.id }
    val toggle: (String) -> Unit = { id -> toggled = if (id in toggledSet) toggled - id else toggled + id }
    val describe: (FieldPath) -> Unit = { onIntent(DetailIntent.DescribeField(it)) }
    val horizontal = if (layout == LayoutClass.COMPACT) 16.dp else 24.dp
    val summary: LazyListScope.() -> Unit = {
        item(key = "actions") { ActionsBlock(state, onIntent, onCopy) }
        descriptorItems(state.described, layout, state::check, onIntent) { onCopy(it) }
        state.usage?.let { usage ->
            section("usage", Res.string.section_usage)
            item(key = "usage-body") { UsageSection(usage.state, usage.capacity, state.now, onCopy = { onCopy(it) }) }
        }
        state.prometheus?.takeIf { it != PrometheusState.Hidden }?.let { prometheus ->
            section("prometheus", Res.string.section_prometheus)
            item(key = "prometheus-body") {
                PrometheusSection(
                    prometheus,
                    onOpenSettings = { onIntent(DetailIntent.OpenPrometheusSettings) },
                    onDismiss = { onIntent(DetailIntent.DismissPrometheusWarning(it)) },
                    onCopy = { onCopy(it) },
                )
            }
        }
        if (overview.owners.isNotEmpty()) {
            section("owners", Res.string.section_owners)
            item(key = "owners-chain") { OwnerChain(overview.owners, state.ref, onIntent) }
        }
        section("metadata", Res.string.section_metadata)
        item(key = "metadata-body") { Metadata(state, overview, describe) }
        section("conditions", Res.string.section_conditions)
        if (overview.conditions.isEmpty()) {
            item(key = "conditions-none") { Muted(stringResource(Res.string.no_conditions)) }
        } else {
            val keys = lazyKeys("condition", overview.conditions.map { it.type })
            itemsIndexed(overview.conditions, key = { index, _ -> keys[index] }) { _, condition ->
                ConditionRow(condition) { describe(CONDITION) }
            }
        }
        item(key = "labels") {
            Toggle(stringResource(Res.string.section_labels, overview.labels.size), labelsOpen) { labelsOpen = !labelsOpen }
        }
        if (labelsOpen) {
            items(overview.labels, key = { "label:" + it.first }) { (key, value) ->
                // A label's tap filters, as everywhere; its description is a long press, `d` or the named action away.
                val filter = stringResource(Res.string.label_filter, "$key=$value") to { onIntent(DetailIntent.FilterByLabel(key, value)) }
                KeyValue(key, value, { describe(FieldPath("metadata", "labels", key)) }, filter)
            }
        }
        item(key = "annotations") {
            Toggle(stringResource(Res.string.section_annotations, overview.annotations.size), annotationsOpen) {
                annotationsOpen = !annotationsOpen
            }
        }
        if (annotationsOpen) {
            val reveals = reveals(annotations = true)
            if (barAtAnnotations && overview.revealableAnnotations.isNotEmpty()) revealBar("annotations", reveals)
            items(overview.annotations, key = { "annotation:" + it.first }) { (key, value) ->
                val onDescribe = { describe(FieldPath("metadata", "annotations", key)) }
                when (val line = overview.revealableAnnotations[key]) {
                    null -> KeyValue(key, value, onDescribe)
                    else -> TreeRow(line, collapsed = false, toggle = {}, Modifier, reveals, onDescribe)
                }
            }
        }
        if (overview.finalizers.isNotEmpty()) {
            section("finalizers", Res.string.section_finalizers)
            val keys = lazyKeys("finalizer", overview.finalizers)
            itemsIndexed(overview.finalizers, key = { index, _ -> keys[index] }) { _, finalizer ->
                UntrustedText(
                    finalizer,
                    Modifier.fillMaxWidth().describes(finalizer) { describe(FINALIZER) }.denseRow(DENSE_ROW_PADDING),
                    style = Pock8sTheme.type.monoSmall,
                )
            }
        }
    }
    val trees: LazyListScope.() -> Unit = {
        tree("spec", Res.string.section_spec, overview.spec, collapsed(overview.spec), toggle, FieldPath("spec"), describe)
        tree("status", Res.string.section_status, overview.status, collapsed(overview.status), toggle, FieldPath("status"), describe)
        val reveals = reveals(annotations = false)
        tree(
            "other",
            Res.string.section_data,
            overview.other,
            collapsed(overview.other),
            toggle,
            FieldPath(),
            describe,
            reveals,
            withBar = !barAtAnnotations,
        )
    }
    val padding = PaddingValues(start = horizontal, top = 12.dp, end = horizontal, bottom = listEndRoom(least = 12.dp, keyboard))

    // Wide containers (a full-screen detail on an expanded window) put the field trees beside the summary instead of
    // stretching one phone-width column across the screen. A phone held sideways is as wide, but too low for two of them.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (LocalLayoutClass.current != LayoutClass.COMPACT && maxWidth >= TWO_COLUMNS) {
            Row(Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.weight(0.45f).fillMaxSize().testTag(OVERVIEW_TAG),
                    view.overview,
                    padding,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = summary,
                )
                VerticalDivider(color = Pock8sTheme.colors.line)
                LazyColumn(
                    Modifier.weight(0.55f).fillMaxSize().testTag(TREES_TAG),
                    view.trees,
                    padding,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = trees,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().testTag(OVERVIEW_TAG),
                view.overview,
                padding,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                summary()
                trees()
            }
        }
    }
}

private val TWO_COLUMNS = 840.dp

/** Any finalizer and any condition: a schema describes the items of a list alike. */
private val FINALIZER = FieldPath(listOf(FieldStep.Key("metadata"), FieldStep.Key("finalizers"), FieldStep.Item))
private val CONDITION = FieldPath(listOf(FieldStep.Key("status"), FieldStep.Key("conditions"), FieldStep.Item))

/**
 * Makes a row lead to the description of the field it shows. A row with nothing else to do opens it on a tap. A row
 * with a tap of its own ([tap]: a branch folds, a label filters) keeps it and opens the description on a long press or
 * a right click. Either way `d` opens it for the focused row, as k9s describes, and screen readers get it as a named
 * action, so no way in is a gesture only.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.describes(name: String, tap: Pair<String, () -> Unit>? = null, describe: () -> Unit): Modifier {
    val label = stringResource(Res.string.field_describe, name)
    val origin = LocalFieldOrigin.current
    val row = remember { FocusRequester() }
    val onDescribe = {
        origin?.opened(row)
        describe()
    }
    return this
        .focusRequester(row)
        .combinedClickable(
            role = Role.Button,
            onClickLabel = tap?.first ?: label,
            onLongClickLabel = label.takeIf { tap != null },
            onLongClick = onDescribe.takeIf { tap != null },
            onClick = tap?.second ?: onDescribe,
        )
        .onSecondaryClick(onDescribe)
        .onKeyEvent { event ->
            val plain = !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed
            (plain && event.key == Key.D).also { if (it && event.type == KeyEventType.KeyDown) onDescribe() }
        }
        .semantics {
            if (tap != null) {
                customActions = listOf(
                    CustomAccessibilityAction(label) {
                        onDescribe()
                        true
                    },
                )
            }
        }
}

/**
 * Tree, metadata and finalizer rows are dense data rows of 18 sp lines: with the space between them, 24 dp or more from one
 * to the next (WCAG 2.2 AA, target size minimum), and 48 dp high when the user chose large rows ([denseRow]).
 */
private val DENSE_ROW_PADDING = 3.dp

private fun LazyListScope.section(key: String, title: StringResource) {
    item(key = key) { SectionTitle(stringResource(title)) }
}

private fun LazyListScope.tree(
    key: String,
    title: StringResource,
    lines: List<TreeLine>,
    collapsed: Set<String>,
    toggle: (String) -> Unit,
    /** Where [lines] hang in the object: `spec`, `status`, or the object itself. */
    root: FieldPath,
    describe: (FieldPath) -> Unit,
    /** A Secret's values that can be shown after a verification; only in the object's own section. */
    reveals: RevealRows? = null,
    /** Whether the reveal's bar stands here; it stands in one place. */
    withBar: Boolean = true,
) {
    if (lines.isEmpty()) return
    section(key, title)
    if (reveals != null && withBar && lines.any { (it.value as? TreeValue.Hidden)?.reveal != null }) revealBar(key, reveals)
    items(FieldTree.visible(lines, collapsed), key = { "$key:" + it.id }, contentType = { "tree" }) { line ->
        TreeRow(line, line.id in collapsed, toggle, Modifier.testTag(treeLineTag("$key.${line.id}")), reveals) {
            // The path is read off the lines when it is asked for; no row computes one to be drawn.
            describe(root + FieldTree.path(lines, line))
        }
    }
}

/** The reveal's bar, while the reveal has something to say. */
private fun LazyListScope.revealBar(key: String, reveals: RevealRows) {
    if (reveals.model.phase == RevealPhase.Closed && reveals.model.notice == null) return
    item(key = "$key-reveal") { RevealBar(reveals.model, reveals.secretName, onHide = { reveals.onIntent(DetailIntent.HideValues) }) }
}

/** What the rows of a Secret's values need to show and hide them. */
private class RevealRows(
    val model: RevealModel,
    val secretName: String,
    val onIntent: (DetailIntent) -> Unit,
    /** The exact, sensitive copy of a whole value. */
    val onCopy: (String) -> Unit,
)

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = Pock8sTheme.colors.text,
    )
}

@Composable
internal fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
}

@Composable
private fun Toggle(text: String, open: Boolean, onToggle: () -> Unit) {
    val description = stringResource(if (open) Res.string.collapse else Res.string.expand, text)
    Row(
        Modifier
            .fillMaxWidth()
            .keepsReach()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onToggle)
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (open) Pock8sIcons.ChevronDown else Pock8sIcons.ChevronRight,
            contentDescription = null,
            tint = Pock8sTheme.colors.textMuted,
            modifier = Modifier.padding(end = 6.dp).size(18.dp),
        )
        Text(text, style = MaterialTheme.typography.titleSmall, color = Pock8sTheme.colors.text)
    }
}

@Composable
private fun KeyValue(
    key: String,
    value: String,
    onDescribe: () -> Unit,
    tap: Pair<String, () -> Unit>? = null,
    spoken: String? = null,
) {
    val row = Modifier.fillMaxWidth().describes(key, tap, onDescribe).denseRow(DENSE_ROW_PADDING)
    // With large text the value goes under its key: in its column beside it, "Namespace" broke inside the word.
    if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE) {
        Column(row) { KeyAndValue(key, value, Modifier, Modifier.spokenAs(spoken)) }
    } else {
        Row(row, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyAndValue(key, value, Modifier.weight(0.45f), Modifier.weight(0.55f).spokenAs(spoken))
        }
    }
}

@Composable
private fun KeyAndValue(key: String, value: String, keyModifier: Modifier, valueModifier: Modifier) {
    UntrustedText(
        key,
        keyModifier,
        style = MaterialTheme.typography.bodySmall,
        color = Pock8sTheme.colors.textMuted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (value == SecretMasking.MASK) {
        HiddenValue(null, valueModifier)
    } else {
        ExpandableUntrustedText(
            value,
            collapsedLines = 4,
            of = stringResource(Res.string.value_of, key),
            modifier = valueModifier,
            style = MaterialTheme.typography.bodySmall,
            maxLength = MESSAGE_LENGTH,
        )
    }
}

@Composable
private fun HiddenValue(length: Int?, modifier: Modifier = Modifier) {
    val spoken = hiddenSpoken(length)
    Text(
        "•••• " + if (length == null) {
            stringResource(Res.string.hidden_value)
        } else {
            pluralStringResource(Res.plurals.hidden_value_length, length, length)
        },
        modifier = modifier.semantics { contentDescription = spoken },
        style = MaterialTheme.typography.bodySmall,
        color = Pock8sTheme.colors.textMuted,
    )
}

/** In place of [HiddenValue] while the value stands below its line. */
@Composable
private fun ShownMark() {
    val spoken = stringResource(Res.string.reveal_shown_spoken)
    Text(
        stringResource(Res.string.shown_value),
        modifier = Modifier.semantics { contentDescription = spoken },
        style = MaterialTheme.typography.bodySmall,
        color = Pock8sTheme.colors.textMuted,
    )
}

@Composable
private fun Metadata(state: DetailState, overview: OverviewModel, describe: (FieldPath) -> Unit) {
    fun field(name: String): () -> Unit = { describe(FieldPath("metadata", name)) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        state.ref.namespace?.let { KeyValue(stringResource(Res.string.meta_namespace), it, field("namespace")) }
        overview.createdAt?.let {
            KeyValue(
                stringResource(Res.string.meta_created),
                stringResource(Res.string.meta_age, formatAge(it, state.now)) + "  ($it)",
                field("creationTimestamp"),
                spoken = stringResource(Res.string.meta_age, spokenAge(it, state.now)) + ", $it",
            )
        }
        overview.deletionRequestedAt?.let { KeyValue(stringResource(Res.string.meta_deletion), it.toString(), field("deletionTimestamp")) }
        KeyValue(stringResource(Res.string.meta_uid), overview.uid, field("uid"))
        overview.resourceVersion?.let { KeyValue(stringResource(Res.string.meta_resource_version), it, field("resourceVersion")) }
        overview.generation?.let { KeyValue(stringResource(Res.string.meta_generation), it.toString(), field("generation")) }
    }
}

@Composable
private fun OwnerChain(owners: List<ObjectRef>, self: ObjectRef, onIntent: (DetailIntent) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.Center) {
        owners.forEach { owner ->
            TextAction(onClick = { onIntent(DetailIntent.OpenOwner(owner)) }) { UntrustedText(owner.label) }
            Text("›", Modifier.align(Alignment.CenterVertically).clearAndSetSemantics {}, color = Pock8sTheme.colors.textMuted)
        }
        UntrustedText(self.label, Modifier.align(Alignment.CenterVertically), color = Pock8sTheme.colors.textMuted)
    }
}

@Composable
private fun ConditionRow(condition: ConditionModel, onDescribe: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().describes(condition.type, describe = onDescribe).denseRow(4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatusGlyph(condition.health, size = 16.dp)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UntrustedText(condition.type, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                UntrustedText(
                    condition.status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Pock8sTheme.colors.textMuted,
                )
                condition.reason?.let { UntrustedText(it, style = MaterialTheme.typography.bodyMedium) }
            }
            condition.message?.takeIf { it.isNotBlank() }?.let {
                ExpandableUntrustedText(
                    it,
                    collapsedLines = 4,
                    of = stringResource(Res.string.message_of, condition.type),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                    maxLength = MESSAGE_LENGTH,
                )
            }
        }
    }
}

/**
 * A branch folds on a tap, as before; a value has no other tap, so its tap describes the field. So does an empty
 * branch (`resources: {}`): there is nothing to fold and no field below it to step up from.
 */
@Composable
private fun TreeRow(
    line: TreeLine,
    collapsed: Boolean,
    toggle: (String) -> Unit,
    modifier: Modifier,
    reveals: RevealRows? = null,
    onDescribe: () -> Unit,
) {
    val path = (line.value as? TreeValue.Hidden)?.reveal
    if (reveals == null || path == null) {
        TreeLineRow(line, collapsed, toggle, modifier, onDescribe)
        return
    }
    // A value that can be shown: Show at the end of its line, and the value itself inline below it, in this window.
    val model = reveals.model
    val mono = Pock8sTheme.type.monoSmall
    Column(Modifier.fillMaxWidth().keepsReach()) {
        // Wraps instead of squeezing: at twice the font size on a phone the mask and Show go to the next line, whole.
        FlowRow(
            modifier
                .fillMaxWidth()
                .describes(line.key, describe = onDescribe)
                .denseRow(DENSE_ROW_PADDING)
                .padding(start = (line.depth * 16).dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            FoldMarker(null, mono, Pock8sTheme.colors.textMuted)
            UntrustedText(line.key, style = mono.copy(fontWeight = FontWeight.SemiBold))
            if (path in model.shown) ShownMark() else HiddenValue((line.value as TreeValue.Hidden).length)
            RevealToggle(
                path,
                line.key,
                model,
                onShow = { reveals.onIntent(DetailIntent.ShowValue(path)) },
                onHide = { reveals.onIntent(DetailIntent.HideValues) },
            )
        }
        val indent = Modifier.padding(start = (line.depth * 16 + 20).dp, bottom = 4.dp)
        model.shown[path]?.let { shown ->
            ShownValueBlock(path, line.key, shown, reveals.onCopy, onToggleBase64 = {
                reveals.onIntent(DetailIntent.ToggleBase64(path))
            }, indent)
        }
        model.problems[path]?.let { problem -> Box(indent) { ValueProblemText(path, problem) } }
    }
}

@Composable
private fun TreeLineRow(
    line: TreeLine,
    collapsed: Boolean,
    toggle: (String) -> Unit,
    modifier: Modifier,
    onDescribe: () -> Unit,
) {
    val mono = Pock8sTheme.type.monoSmall
    val branch = line.value as? TreeValue.Branch
    val fold = branch?.takeIf { it.size > 0 }?.let {
        stringResource(if (collapsed) Res.string.expand else Res.string.collapse, line.key) to { toggle(line.id) }
    }
    Row(
        modifier
            .fillMaxWidth()
            .describes(line.key, fold, onDescribe)
            .denseRow(DENSE_ROW_PADDING)
            .padding(start = (line.depth * 16).dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FoldMarker(if (branch == null) null else collapsed, mono, Pock8sTheme.colors.textMuted)
        UntrustedText(line.key, style = mono.copy(fontWeight = FontWeight.SemiBold))
        when (val value = line.value) {
            is TreeValue.Branch -> Text(
                pluralStringResource(if (value.list) Res.plurals.branch_list else Res.plurals.branch_map, value.size, value.size),
                style = mono,
                color = Pock8sTheme.colors.textMuted,
            )
            is TreeValue.Hidden -> HiddenValue(value.length)
            is TreeValue.Scalar -> ExpandableUntrustedText(
                value.text,
                collapsedLines = 6,
                of = stringResource(Res.string.value_of, line.key),
                modifier = Modifier.weight(1f),
                // As the YAML tab draws them: told by weight and style. Red would read as failed.
                style = when (value.kind) {
                    ScalarKind.BOOLEAN -> mono.copy(fontWeight = FontWeight.SemiBold)
                    ScalarKind.NULL -> mono.copy(fontStyle = FontStyle.Italic)
                    ScalarKind.TEXT, ScalarKind.NUMBER -> mono
                },
                color = if (value.kind == ScalarKind.NUMBER) Pock8sTheme.colors.textMuted else Pock8sTheme.colors.text,
                maxLength = MESSAGE_LENGTH,
            )
        }
    }
}

/** The command an admin could run for [missing]; none on the demo cluster, which has no admin to ask and nothing kubectl could reach. */
private fun DetailState.check(missing: MissingPermission): String? = missing.kubectl().takeUnless { clusterId.isDemo }

/**
 * The detail's actions: the same read and write actions as the list's sheet. An action the cluster denies stays visible,
 * locked with the reason (product rule); a tap on it opens the hint that says why, and starts nothing.
 */
@Composable
private fun ActionsBlock(state: DetailState, onIntent: (DetailIntent) -> Unit, onCopy: (String) -> Boolean) {
    val check = state::check
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.actions.drill?.let { drill ->
                OutlinedButton(onClick = { onIntent(DetailIntent.Drill) }) { Text(stringResource(drill.title())) }
            }
            state.actions.logs?.let { logs ->
                ActionButton(
                    stringResource(Res.string.action_logs),
                    blocked = logs.missing?.let { ActionBlock(it) },
                    onClick = { onIntent(DetailIntent.OpenLogs()) },
                    onExplain = { onIntent(DetailIntent.Explain(HintedAction.Logs)) },
                    modifier = Modifier.focusReturnsHere(LOGS_ACTION_TAG).testTag(LOGS_ACTION_TAG),
                )
            }
            state.actions.shell?.let { shell ->
                // Off production the shell opens with this tap, without a sheet after it.
                ObscuredTouchGuard {
                    ActionButton(
                        stringResource(Res.string.action_shell),
                        blocked = shell.missing?.let { ActionBlock(it) },
                        onClick = { onIntent(DetailIntent.OpenShell()) },
                        onExplain = { onIntent(DetailIntent.Explain(HintedAction.Shell)) },
                        modifier = Modifier.focusReturnsHere(SHELL_ACTION_TAG).testTag(SHELL_ACTION_TAG),
                    )
                }
            }
            state.actions.forwarding?.let { forward ->
                ActionButton(
                    stringResource(Res.string.action_port_forward),
                    blocked = forward.missing?.let { ActionBlock(it) },
                    onClick = { onIntent(DetailIntent.OpenPortForward) },
                    onExplain = { onIntent(DetailIntent.Explain(HintedAction.PortForward)) },
                    modifier = Modifier.focusReturnsHere(PORT_FORWARD_ACTION_TAG).testTag(PORT_FORWARD_ACTION_TAG),
                )
            }
            OutlinedButton(onClick = {
                if (onCopy(state.ref.name)) onIntent(DetailIntent.Copied)
            }) { Text(stringResource(Res.string.action_copy_name)) }
        }
        state.actions.logs?.missing?.let { missing ->
            MissingPermission(
                actions = stringResource(Res.string.action_logs),
                missing = stringResource(Res.string.logs_missing_permission, missingPermissionText(missing)),
                command = check(missing),
                onCopy = onCopy,
            )
        }
        state.actions.shell?.missing?.let { missing ->
            MissingPermission(
                actions = stringResource(Res.string.action_shell),
                missing = stringResource(Res.string.logs_missing_permission, missingPermissionText(missing)),
                command = check(missing),
                onCopy = onCopy,
            )
        }
        state.actions.forwarding?.missing?.let { missing ->
            MissingPermission(
                actions = stringResource(Res.string.action_port_forward),
                missing = stringResource(Res.string.logs_missing_permission, missingPermissionText(missing)),
                command = check(missing),
                onCopy = onCopy,
            )
        }
        if (state.actions.writes.isNotEmpty()) {
            val (deletes, others) = state.actions.writes.partition { it.action == StandardAction.DELETE }
            // Off production a reversible action goes out with its tap, without a sheet after it.
            ObscuredTouchGuard {
                Column(Modifier.testTag(WRITE_ACTIONS_TAG)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        others.forEach { write -> WriteButton(write, onIntent) }
                    }
                    // Delete stands apart from the others and from Edit YAML, in the colour of failure.
                    deletes.forEach { write -> WriteButton(write, onIntent, Modifier.padding(top = 8.dp), destructive = true) }
                }
            }
            Muted(stringResource(Res.string.writes_note))
            // Every denied action names its permission (spec, "RBAC-aware UI"); actions that lack the same one share a
            // line, so a viewer's deployment shows three lines, not four.
            state.actions.writes.filter { it.missing != null }.groupBy { it.missing }.forEach { (missing, writes) ->
                if (missing != null) {
                    MissingPermission(
                        actions = writes.map { writeTitle(it.action) }.joinToString(", "),
                        missing = stringResource(Res.string.action_missing_permission, missingPermissionText(missing)),
                        command = check(missing),
                        onCopy = onCopy,
                    )
                }
            }
        }
        PackActions(state.packActions, onIntent)
        state.hint?.let { hint -> Hint(hint, state.packActions.pack, check(hint.block.permission), onIntent, onCopy) }
        HorizontalDivider(Modifier.padding(top = 8.dp), color = Pock8sTheme.colors.line)
    }
}

/**
 * A built-in pack's actions, after the standard ones, under "From the Flux pack". An allowed one opens the confirmation
 * with its exact call, and nothing runs before the dry run. One the cluster denies, or whose permission could not be
 * checked, is locked: a tap opens the hint, never the confirmation.
 */
@Composable
private fun PackActions(model: PackActionsModel, onIntent: (DetailIntent) -> Unit) {
    val pack = model.pack ?: return
    if (model.actions.isEmpty()) return
    Column(Modifier.padding(top = 8.dp).testTag(PACK_ACTIONS_TAG), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(Res.string.pack_actions_from, pack.replaceFirstChar { it.uppercaseChar() }),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            model.actions.forEach { action ->
                ActionButton(
                    action.label,
                    blocked = action.blocked,
                    onClick = { onIntent(DetailIntent.Pack(PackEvent.Start(action.id, action.label))) },
                    onExplain = { onIntent(DetailIntent.Explain(HintedAction.Pack(action.id, action.label))) },
                    modifier = Modifier.testTag(packActionTag(action.id)),
                )
            }
        }
        Muted(stringResource(Res.string.pack_actions_note))
    }
}

/**
 * A write of the detail. One the cluster denies stays visible with a lock, with the reason as its spoken state, and a
 * tap opens the hint; one still being checked is disabled until the cluster answered.
 */
@Composable
private fun WriteButton(
    write: WriteActionModel,
    onIntent: (DetailIntent) -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
) {
    val standard = write.action
    ActionButton(
        writeTitle(standard),
        blocked = write.missing?.let { ActionBlock(it) },
        onClick = { onIntent(standard?.let { DetailIntent.Act(it) } ?: DetailIntent.Edit) },
        onExplain = { onIntent(DetailIntent.Explain(HintedAction.Write(standard))) },
        modifier = modifier,
        checking = !write.checked,
        destructive = destructive,
    )
}

/**
 * An action button of the detail. A [blocked] one has a lock before its name, as a restricted kind has in the picker. It is
 * not faint as a disabled one, since a tap still reaches it and opens the hint ([onExplain]), which says that it needs
 * permissions, instead of running it. A screen reader hears its name, "Not available" and the reason, and a double tap
 * opens the hint too: it is not marked disabled, since Android offers no click on a disabled node. One still [checking] is
 * disabled and does nothing.
 */
@Composable
private fun ActionButton(
    label: String,
    blocked: ActionBlock?,
    onClick: () -> Unit,
    onExplain: () -> Unit,
    modifier: Modifier = Modifier,
    checking: Boolean = false,
    destructive: Boolean = false,
) {
    val locked = blocked != null && !checking
    // After the name, which says what it is about: the state of a button would be said before it. Without a full stop at the
    // end, as the reader makes a pause of its own before the role.
    val words = listOfNotNull(
        label,
        if (checking) stringResource(Res.string.action_checking) else null,
        if (locked) stringResource(Res.string.action_unavailable) else null,
        blocked?.let { blockText(it) },
    ).let(::sentences).removeSuffix(".")
    val failure = Pock8sTheme.colors.status(HealthState.FAILED)
    val red = destructive && blocked == null && !checking
    OutlinedButton(
        onClick = { if (blocked != null) onExplain() else onClick() },
        // Disabled only while checking; a blocked one stays tappable, also for a screen reader, for its hint.
        enabled = !checking,
        modifier = modifier.focusBackAfter(checking).focusReturnsHere(),
        colors = if (red) ButtonDefaults.outlinedButtonColors(contentColor = failure) else ButtonDefaults.outlinedButtonColors(),
        border = if (red) BorderStroke(1.dp, failure) else ButtonDefaults.outlinedButtonBorder(!checking),
    ) {
        if (locked) {
            Icon(Pock8sIcons.Lock, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(16.dp.scaledLikeText()))
        }
        Text(label, Modifier.spokenAs(words.takeIf { locked || checking }))
    }
}

/** "No permission: needs patch on …", or, when the cluster could not say, that the permission could not be checked. */
@Composable
private fun blockText(block: ActionBlock): String = if (block.checked) {
    stringResource(Res.string.action_missing_permission, missingPermissionText(block.permission))
} else {
    stringResource(Res.string.action_not_checked, permissionText(block.permission.query, block.permission.namespace))
}

/**
 * The hint a tap on a locked action opens, below the actions: the action, the permission it needs in the words of
 * every screen (verb, resource and namespace of its call), and the check to copy for an admin when there is one. It is
 * announced as it opens. Nothing starts from here.
 */
@Composable
private fun Hint(
    hint: ActionHint,
    pack: String?,
    command: String?,
    onIntent: (DetailIntent) -> Unit,
    onCopy: (String) -> Boolean,
) {
    val action = when (val target = hint.action) {
        is HintedAction.Write -> writeTitle(target.action)
        HintedAction.Logs -> stringResource(Res.string.action_logs)
        HintedAction.Shell -> stringResource(Res.string.action_shell)
        HintedAction.PortForward -> stringResource(Res.string.action_port_forward)
        // "Suspend from the Flux pack", the pack named as its heading names it.
        is HintedAction.Pack -> pack?.let { name ->
            stringResource(Res.string.hint_pack_action, target.label, name.replaceFirstChar { it.uppercaseChar() })
        } ?: target.label
    }
    val title = stringResource(if (hint.block.checked) Res.string.hint_not_allowed else Res.string.hint_not_checked, action)
    Surface(
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, Pock8sTheme.colors.line),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag(ACTION_HINT_TAG).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // The label of a pack's action and the namespace are text from elsewhere.
            WholeUntrustedText(title, style = MaterialTheme.typography.labelMedium)
            WholeUntrustedText(blockText(hint.block), style = MaterialTheme.typography.bodySmall)
            if (!hint.block.checked) stringResource(Res.string.hint_not_checked_body).let { Muted(it, Modifier.spokenInRow(it)) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                if (command != null) RowAction(onClick = { onCopy(command) }) { CopyCheckLabel(short = true, of = action) }
                RowAction(onClick = { onIntent(DetailIntent.DismissHint) }, modifier = Modifier.testTag(ACTION_HINT_CLOSE_TAG)) {
                    Text(stringResource(Res.string.close))
                }
            }
        }
    }
}

/**
 * A denied action's line: the action, the permission it needs and Copy check. At the normal font size Copy check stands
 * beside the text; with large text it stands under it, so the line keeps its whole words (beside it at twice the font
 * size on 320 dp the line broke mid-word into ten narrow lines).
 */
@Composable
private fun MissingPermission(actions: String, missing: String, command: String?, onCopy: (String) -> Boolean) {
    val text = @Composable { modifier: Modifier ->
        Column(modifier) {
            Text(actions, style = MaterialTheme.typography.labelMedium)
            // The namespace is the cluster's text. Never cut: this line is what the user sends to an admin.
            WholeUntrustedText(missing, style = MaterialTheme.typography.bodySmall)
        }
    }
    val copy = @Composable { if (command != null) RowAction(onClick = { onCopy(command) }) { CopyCheckLabel(short = true, of = actions) } }
    if (LocalDensity.current.fontScale > MISSING_PERMISSION_BESIDE_MAX_FONT_SCALE) {
        Column(Modifier.fillMaxWidth().testTag(MISSING_PERMISSION_TAG)) {
            text(Modifier.fillMaxWidth())
            copy()
        }
    } else {
        Row(
            Modifier.fillMaxWidth().testTag(MISSING_PERMISSION_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            text(Modifier.weight(1f))
            copy()
        }
    }
}

/** Above this font scale Copy check stands under a denied action's line. */
private const val MISSING_PERMISSION_BESIDE_MAX_FONT_SCALE = 1.3f

private fun DrillWord.title(): StringResource = when (this) {
    DrillWord.PODS -> Res.string.action_pods
    DrillWord.CONTAINERS -> Res.string.action_containers
    DrillWord.JOBS -> Res.string.action_jobs
    DrillWord.NAMESPACE -> Res.string.action_namespace
}

@Composable
private fun writeTitle(action: StandardAction?): String =
    if (action == null) stringResource(Res.string.action_edit) else standardActionTitle(action)

/**
 * The containers of a Pod. A card opens its container's log, the last step of the drill ("container leads to logs");
 * when RBAC denies the log, the cards stay as they are and the Logs action says why. A main or ephemeral container has
 * its own Shell button; an init container has none, as it has run by the time anyone could type in it.
 */
@Composable
private fun ContainersTab(
    containers: List<ContainerModel>,
    logs: LogsActionModel?,
    shell: ShellActionModel?,
    onIntent: (DetailIntent) -> Unit,
    keyboard: WindowInsets,
) {
    if (containers.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp)) { Muted(stringResource(Res.string.no_containers)) }
        return
    }
    val keys = remember(containers) { lazyKeys("container", containers.map { it.kind.name + ":" + it.name }) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = listEndRoom(least = 16.dp, keyboard)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(containers, key = { index, _ -> keys[index] }) { _, container ->
            val openLogs = stringResource(Res.string.container_logs, container.name)
            val opens = logs?.enabled == true
            Surface(
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .focusReturnsHere(containerTag(container.name))
                    .clickable(enabled = opens, onClickLabel = openLogs, role = Role.Button) {
                        onIntent(DetailIntent.OpenLogs(container.name))
                    }
                    .testTag(containerTag(container.name)),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        UntrustedText(container.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        when (container.kind) {
                            ContainerKind.INIT -> Muted(stringResource(Res.string.container_init))
                            ContainerKind.EPHEMERAL -> Muted(stringResource(Res.string.container_ephemeral))
                            ContainerKind.MAIN -> Unit
                        }
                        StatusBadge(container.health, reason = container.reason)
                        if (opens) Icon(Pock8sIcons.ChevronRight, contentDescription = null, tint = Pock8sTheme.colors.textMuted)
                    }
                    container.image?.let {
                        UntrustedText(
                            it,
                            style = Pock8sTheme.type.monoSmall,
                        )
                    }
                    if (shell != null && container.kind != ContainerKind.INIT) {
                        val label = stringResource(Res.string.container_shell, container.name)
                        val shellTag = containerShellTag(container.name)
                        // The line that names the missing permission is on the Overview tab; a screen reader hears it here.
                        val denied = shell.missing?.let { stringResource(Res.string.logs_missing_permission, missingPermissionText(it)) }
                        ObscuredTouchGuard {
                            OutlinedButton(
                                onClick = { onIntent(DetailIntent.OpenShell(container.name)) },
                                enabled = shell.enabled,
                                modifier = Modifier.focusReturnsHere(shellTag).testTag(shellTag),
                            ) {
                                val words = sentences(listOfNotNull(label, denied)).removeSuffix(".")
                                Text(stringResource(Res.string.action_shell), Modifier.spokenAs(words))
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Muted(stringResource(if (container.ready) Res.string.container_ready else Res.string.container_not_ready))
                        Muted(pluralStringResource(Res.plurals.container_restarts, container.restarts, container.restarts))
                        if (container.ports.isNotEmpty()) {
                            UntrustedText(
                                container.ports.joinToString(", "),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EventsTab(state: EventsTabState, now: Instant, shown: Boolean, description: String, keyboard: WindowInsets) {
    val groups = when (state) {
        EventsTabState.Loading -> return if (shown) EventsTabSkeleton(description) else Unit
        is EventsTabState.Forbidden -> return Box(Modifier.fillMaxSize().padding(24.dp)) {
            WholeUntrustedText(stringResource(Res.string.events_forbidden, state.failure.missingPermission()))
        }
        is EventsTabState.Failed -> return Box(Modifier.fillMaxSize().padding(24.dp)) {
            UntrustedText(
                failureText(state.failure),
                allowLineBreaks = true,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        is EventsTabState.Ready -> state.groups
        is EventsTabState.Unreachable -> state.groups
    }
    Column(Modifier.fillMaxSize()) {
        if (state is EventsTabState.Unreachable) {
            Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(Res.string.events_unreachable, formatAge(state.since, now)),
                    Modifier
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .spokenAs(stringResource(Res.string.events_unreachable, spokenAge(state.since, now))),
                )
            }
        }
        if (groups.isEmpty()) {
            Box(Modifier.padding(24.dp)) { Muted(stringResource(Res.string.events_empty)) }
        } else {
            val keys = remember(groups) { lazyKeys("event", groups.map { it.type.name + ":" + it.reason }) }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = listEndRoom(least = 8.dp, keyboard)),
            ) {
                itemsIndexed(groups, key = { index, _ -> keys[index] }) { index, group ->
                    val tag = eventGroupTag(keys[index])
                    EventGroupRow(group, now, keptWhileRead(tag, now, subject = group), Modifier.testTag(tag))
                }
            }
        }
    }
}

internal fun eventGroupTag(key: String): String = "event-group:$key"

/** One stop for a screen reader; [heard] is the time its words are of ([keptWhileRead]). The message's button stays its own. */
@Composable
private fun EventGroupRow(group: EventGroupModel, now: Instant, heard: Instant, modifier: Modifier) {
    val warning = group.type == EventType.WARNING
    Row(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StatusGlyph(if (warning) HealthState.WARNING else HealthState.HEALTHY, size = 16.dp)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (warning) Res.string.event_warning else Res.string.event_normal),
                    style = MaterialTheme.typography.labelMedium,
                )
                UntrustedText(
                    group.reason,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                )
                Text(
                    stringResource(Res.string.event_count, group.count),
                    Modifier.spokenAs(spokenTimes(group.count)),
                    style = MaterialTheme.typography.labelMedium,
                )
                group.lastSeen?.let {
                    Text(
                        stringResource(Res.string.event_last_seen, formatAge(it, now)),
                        Modifier.spokenAs(stringResource(Res.string.event_last_seen, spokenAge(it, heard))),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            ExpandableUntrustedText(
                group.message,
                collapsedLines = 3,
                of = stringResource(Res.string.message_of, group.reason),
                style = MaterialTheme.typography.bodySmall,
                maxLength = MESSAGE_LENGTH,
            )
        }
    }
}

@Composable
private fun YamlTab(
    state: YamlTabState,
    /** Keeps a failure on the screen while its Retry runs. */
    retryHold: RetryHold<YamlTabState.Failed>,
    onIntent: (DetailIntent) -> Unit,
    /** YAML is copied as sensitive: Secret data is masked, but a ConfigMap or a pod's environment may hold a password. */
    onCopy: (String) -> Boolean,
    view: YamlViewerState,
    shown: Boolean,
    description: String,
    edit: WriteActionModel?,
    keyboard: WindowInsets,
) {
    val loading = state == YamlTabState.NotLoaded || state == YamlTabState.Loading
    val failed = retryHold.heldWhile(loading) ?: state as? YamlTabState.Failed
    when {
        failed != null -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.yaml_failed), style = MaterialTheme.typography.titleMedium)
            UntrustedText(failureText(failed.failure), allowLineBreaks = true, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
            RetryButton(retrying = loading) {
                retryHold.hold(failed)
                onIntent(DetailIntent.ReloadYaml)
            }
        }
        loading -> if (shown) YamlSkeleton(description)
        state is YamlTabState.Ready -> Column(Modifier.fillMaxSize()) {
            // In a low window the button stands beside the search; a denied one keeps its row, as its reason needs the width.
            val beside = edit != null && edit.missing == null && lowWindow()
            if (edit != null && !beside && !(view.searching && typingInLittleHeight(keyboard))) YamlEditRow(edit, onIntent)
            YamlViewer(
                document = state.document,
                onCopy = {
                    if (onCopy(state.text)) onIntent(DetailIntent.CopiedSensitive)
                },
                state = view,
                lead = edit.takeIf { beside }?.let { { YamlEditButton(it, onIntent) } },
                keyboard = keyboard,
            )
        }
    }
}

@Composable
private fun YamlEditButton(edit: WriteActionModel, onIntent: (DetailIntent) -> Unit) =
    WriteButton(edit, onIntent, Modifier.focusReturnsHere(YAML_EDIT_TAG).testTag(YAML_EDIT_TAG))

/**
 * Edit YAML at the top of the YAML tab: the overview's [WriteButton] on the overview's model, so it is enabled,
 * disabled with its reason or absent exactly as there. On a phone at the normal font size it is one row: a denied edit
 * says its permission beside the button, so the YAML's first lines move down by that row only. Below
 * [YAML_EDIT_BESIDE_MIN_WIDTH] or with large text the reason stands whole on its own line under the button (beside it
 * at twice the font size on 320 dp it wrapped into eight narrow lines and left no line of the YAML). The check to copy
 * for an admin is on the overview, whose line names every denied action.
 */
@Composable
private fun YamlEditRow(edit: WriteActionModel, onIntent: (DetailIntent) -> Unit) {
    val button = @Composable { YamlEditButton(edit, onIntent) }
    // The namespace is the cluster's text. Never cut: this line is what the user sends to an admin.
    val reason = edit.missing?.let { stringResource(Res.string.action_missing_permission, missingPermissionText(it)) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp).testTag(YAML_EDIT_ROW_TAG)) {
        val stacked = maxWidth < YAML_EDIT_BESIDE_MIN_WIDTH || LocalDensity.current.fontScale > YAML_EDIT_BESIDE_MAX_FONT_SCALE
        if (stacked) {
            Column {
                button()
                reason?.let {
                    WholeUntrustedText(it, modifier = Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                button()
                reason?.let { WholeUntrustedText(it, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/** The narrowest width at which a denied Edit YAML's reason stands beside the button on the YAML tab. */
private val YAML_EDIT_BESIDE_MIN_WIDTH = 360.dp

/** Above this font scale the reason stands under the button. */
private const val YAML_EDIT_BESIDE_MAX_FONT_SCALE = 1.3f

@Composable
private fun MessageBar(message: DetailMessage, onIntent: (DetailIntent) -> Unit) {
    // A notice that says when the clipboard clears the copy goes when the copy is gone, or after a lock.
    if (message == DetailMessage.CopiedValue || message == DetailMessage.CopiedSensitive) {
        WhenSensitiveCopyGone { onIntent(DetailIntent.CopyCleared) }
    }
    val text = when (message) {
        DetailMessage.Copied -> stringResource(Res.string.copied)
        DetailMessage.CopiedSensitive -> stringResource(Res.string.copied_sensitive)
        DetailMessage.CopiedValue -> stringResource(Res.string.copied_value)
        DetailMessage.ValueNotCopied -> stringResource(Res.string.value_not_copied)
        is DetailMessage.DrillFailed -> stringResource(Res.string.drill_failed, failureText(message.failure))
        DetailMessage.PrometheusWarningHidden -> stringResource(Res.string.prometheus_warning_hidden)
        is DetailMessage.PrometheusWarningNotHidden ->
            stringResource(Res.string.prometheus_warning_not_hidden, failureText(message.failure))
    }
    Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // A failed drill holds the server's words: escaped, and three lines of them at most. The app's own stay whole.
            UntrustedText(
                text,
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                color = Pock8sTheme.colors.text,
                maxLength = MESSAGE_LENGTH,
                maxLines = if (message is DetailMessage.DrillFailed) 3 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                allowLineBreaks = true,
            )
            TextAction(onClick = { onIntent(DetailIntent.DismissMessage) }) {
                Text(stringResource(Res.string.dismiss))
            }
        }
    }
}

/**
 * A state headline that wraps: `StatusBadge` keeps its words on one line, which cuts a long failure title on phones.
 * The glyph is decorative; the status word is the spoken state, so the headline still never relies on colour.
 */
@Composable
internal fun Headline(state: HealthState, title: String, spoken: String? = null) {
    val word = stateBeside(title, statusWord(state))
    Row(
        Modifier.semantics(mergeDescendants = true) {
            heading()
            word?.let { stateDescription = it }
        },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusGlyph(state, size = 20.dp)
        Text(title, Modifier.spokenAs(spoken), style = MaterialTheme.typography.titleMedium)
    }
}
