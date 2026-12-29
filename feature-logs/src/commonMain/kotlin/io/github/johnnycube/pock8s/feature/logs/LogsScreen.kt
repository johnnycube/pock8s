package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogPhase
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.logs.generated.Res
import io.github.johnnycube.pock8s.feature.logs.generated.all_hidden
import io.github.johnnycube.pock8s.feature.logs.generated.all_hidden_title
import io.github.johnnycube.pock8s.feature.logs.generated.banner_cap_reached
import io.github.johnnycube.pock8s.feature.logs.generated.banner_choose
import io.github.johnnycube.pock8s.feature.logs.generated.banner_dismiss
import io.github.johnnycube.pock8s.feature.logs.generated.banner_failed_said
import io.github.johnnycube.pock8s.feature.logs.generated.banner_no_previous
import io.github.johnnycube.pock8s.feature.logs.generated.banner_no_previous_more
import io.github.johnnycube.pock8s.feature.logs.generated.banner_over_cap
import io.github.johnnycube.pock8s.feature.logs.generated.banner_stopped
import io.github.johnnycube.pock8s.feature.logs.generated.banner_stopped_more
import io.github.johnnycube.pock8s.feature.logs.generated.banner_stopped_more_said
import io.github.johnnycube.pock8s.feature.logs.generated.banner_stopped_said
import io.github.johnnycube.pock8s.feature.logs.generated.connection_lost_title
import io.github.johnnycube.pock8s.feature.logs.generated.copy_visible
import io.github.johnnycube.pock8s.feature.logs.generated.copy_visible_description
import io.github.johnnycube.pock8s.feature.logs.generated.empty_log
import io.github.johnnycube.pock8s.feature.logs.generated.empty_log_title
import io.github.johnnycube.pock8s.feature.logs.generated.failed_title
import io.github.johnnycube.pock8s.feature.logs.generated.filter_clear
import io.github.johnnycube.pock8s.feature.logs.generated.filter_placeholder
import io.github.johnnycube.pock8s.feature.logs.generated.filtered_empty
import io.github.johnnycube.pock8s.feature.logs.generated.filtered_empty_title
import io.github.johnnycube.pock8s.feature.logs.generated.follow
import io.github.johnnycube.pock8s.feature.logs.generated.follow_chip_description
import io.github.johnnycube.pock8s.feature.logs.generated.forbidden_counter
import io.github.johnnycube.pock8s.feature.logs.generated.forbidden_title
import io.github.johnnycube.pock8s.feature.logs.generated.lines
import io.github.johnnycube.pock8s.feature.logs.generated.no_lines
import io.github.johnnycube.pock8s.feature.logs.generated.no_lines_title
import io.github.johnnycube.pock8s.feature.logs.generated.no_previous_body
import io.github.johnnycube.pock8s.feature.logs.generated.no_previous_title
import io.github.johnnycube.pock8s.feature.logs.generated.no_sources
import io.github.johnnycube.pock8s.feature.logs.generated.no_sources_title
import io.github.johnnycube.pock8s.feature.logs.generated.not_found_body
import io.github.johnnycube.pock8s.feature.logs.generated.not_found_title
import io.github.johnnycube.pock8s.feature.logs.generated.not_retrievable_body
import io.github.johnnycube.pock8s.feature.logs.generated.previous
import io.github.johnnycube.pock8s.feature.logs.generated.previous_not_yet_body
import io.github.johnnycube.pock8s.feature.logs.generated.previous_not_yet_retrying
import io.github.johnnycube.pock8s.feature.logs.generated.previous_not_yet_stopped
import io.github.johnnycube.pock8s.feature.logs.generated.previous_not_yet_title
import io.github.johnnycube.pock8s.feature.logs.generated.retry
import io.github.johnnycube.pock8s.feature.logs.generated.show_current
import io.github.johnnycube.pock8s.feature.logs.generated.sources
import io.github.johnnycube.pock8s.feature.logs.generated.timestamps
import io.github.johnnycube.pock8s.feature.logs.generated.title
import io.github.johnnycube.pock8s.feature.logs.generated.title_previous
import io.github.johnnycube.pock8s.feature.logs.generated.waiting_body
import io.github.johnnycube.pock8s.feature.logs.generated.waiting_reason
import io.github.johnnycube.pock8s.feature.logs.generated.waiting_title
import io.github.johnnycube.pock8s.feature.logs.generated.wrap
import io.github.johnnycube.pock8s.ui.access.CommandText
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.empty.EmptyPane
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.kubectl
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.LineField
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import io.github.johnnycube.pock8s.ui.layout.typingInLittleHeight
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.speech.Announcer
import io.github.johnnycube.pock8s.ui.speech.AnnouncerHost
import io.github.johnnycube.pock8s.ui.speech.rememberAnnouncer
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.status.stateBeside
import io.github.johnnycube.pock8s.ui.status.statusWord
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

const val LOG_FILTER_TAG = "log-filter"

/** The empty state of a log: no line yet, none that matches, an empty log, no pods, or every source hidden. */
const val LOG_EMPTY_TAG = "log-empty"

/** Cap for failure texts: a server message, long enough to read, short enough for one block. */
private const val MESSAGE_LENGTH = 4096

private val SourcePaneWidth = 300.dp

/** Share of the header's width the labels beside the target may take. */
private const val LABEL_SHARE = 0.4f

/**
 * The log viewer (spec "Logs, terminal and editing"). Stateless: [state] in, [onIntent] out.
 *
 * Compact windows stack the filter, the toggles and the source chips above the log and wrap long lines. Medium windows
 * put filter and toggles in one row and keep lines on one row each, scrolled sideways. Expanded windows show the source
 * list beside the log, as the spec's tablet requirements ask, instead of chips. Every source carries a colour and a
 * two-character tag, and every state of a source has a glyph and a word, never only a colour.
 */
@Composable
fun LogsScreen(
    state: LogsScreenState,
    onIntent: (LogsIntent) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    /** For log lines: a line carries a token or a password more often than it should, so lines are copied as sensitive. */
    onCopySensitive: (String) -> Unit = {},
    keyboard: WindowInsets = WindowInsets.ime,
) {
    val layout = LocalLayoutClass.current
    val horizontal = if (layout == LayoutClass.COMPACT) 16.dp else 24.dp
    val wrap = state.wrap ?: (layout == LayoutClass.COMPACT)
    val pane = layout == LayoutClass.EXPANDED && state.multiSource
    // The field keeps its own text so typing never waits for the ViewModel; both are saved, so they agree after recreation.
    var filter by rememberSaveable { mutableStateOf(state.filter) }
    val setFilter: (String) -> Unit = { text ->
        filter = text
        onIntent(LogsIntent.FilterChanged(text))
    }
    val activity = state.activity
    val shown = rememberActivityShown(activity != null)
    val description = activityDescription(state, activity)
    val skeleton = shown && state.content == LogsContent.LOADING
    val announcer = rememberAnnouncer()
    BannerSpeech(state, announcer)
    var inFilter by remember { mutableStateOf(false) }
    val typing = inFilter && typingInLittleHeight(keyboard)
    Box(modifier.fillMaxSize()) {
        SheetRegion {
            Column(Modifier.fillMaxSize()) {
                if (!typing) Header(state, horizontal)
                Toolbar(state, onIntent, filter, setFilter, { inFilter = it }, wrap, layout, typing, horizontal, onCopySensitive)
                if (state.multiSource && !pane && !typing) SourceChips(state, onIntent, horizontal)
                // On the hairline under the header, taking no height. Placeholder lines carry the description themselves.
                ActivityBar(activity != null, if (skeleton) null else description, shown = shown)
                HorizontalDivider(color = Pock8sTheme.colors.line)
                // Not the toolbar, which holds the field that is typed in.
                Row(Modifier.fillMaxSize().aboveKeyboard(keyboard)) {
                    if (pane) {
                        SourcePane(state, onIntent, Modifier.width(SourcePaneWidth).fillMaxHeight(), keyboard)
                        VerticalDivider(color = Pock8sTheme.colors.line)
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        if (!typing) Banners(state, onIntent, pane, horizontal)
                        if (state.content == LogsContent.LOADING) {
                            if (skeleton) LogsSkeleton(state.multiSource, horizontal, description.orEmpty())
                        } else {
                            Body(
                                state,
                                onIntent,
                                wrap,
                                listState,
                                horizontal,
                                onCopy,
                                clearFilter = { setFilter("") },
                                pane = pane,
                                keyboard = keyboard,
                            )
                        }
                    }
                }
            }
        }
        if (state.sourcesOpen && state.multiSource && !pane) SourcesSheet(state, onIntent)
        state.selected?.let { LineSheet(it, onIntent, onCopySensitive) }
        // Beside the region and in front of the sheets: what happens to the log is said while one of them is open too.
        AnnouncerHost(announcer)
    }
}

/**
 * Title, target and the labels beside them. The labels may take at most [LABEL_SHARE] of the width and wrap within it:
 * at large text "Previous container" alone would otherwise push the target out of the header.
 */
@Composable
private fun Header(state: LogsScreenState, horizontal: Dp) {
    // With large text the target gets a line of its own, the whole width and two lines: beside the title it showed only
    // "pod/…" at twice the font size on a narrow phone.
    val ownLine = LocalDensity.current.fontScale >= TARGET_OWN_LINE_FONT_SCALE
    val target: @Composable (Modifier, Int) -> Unit = { modifier, lines ->
        UntrustedText(
            listOfNotNull(state.target.describe(), state.cluster).joinToString(" · "),
            modifier,
            style = MaterialTheme.typography.bodyMedium,
            color = Pock8sTheme.colors.textMuted,
            maxLines = lines,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = horizontal, end = horizontal, top = 8.dp, bottom = 4.dp)) {
        val label = Modifier.widthIn(max = maxWidth * LABEL_SHARE)
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(Res.string.title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                if (ownLine) Spacer(Modifier.weight(1f)) else target(Modifier.weight(1f), 1)
                if (state.previous) Text(stringResource(Res.string.title_previous), label, style = MaterialTheme.typography.labelMedium)
                if (state.content == LogsContent.LINES) {
                    Text(
                        pluralStringResource(Res.plurals.lines, state.lineRows, state.lineRows),
                        label,
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                }
            }
            if (ownLine) target(Modifier.fillMaxWidth(), 2)
        }
    }
}

/** From this font scale on, the log's target stands on its own line under the title. */
private const val TARGET_OWN_LINE_FONT_SCALE = 1.5f

/**
 * The filter over the toggles on a phone, beside them elsewhere. [tight], above the keyboard of a phone held sideways: beside
 * them there too, in a row that scrolls where large text needs more than the width, and the field without its glyph. One tree in
 * both, so the filter keeps its focus, and with it the keyboard, when that opens.
 */
@Composable
private fun Toolbar(
    state: LogsScreenState,
    onIntent: (LogsIntent) -> Unit,
    filter: String,
    setFilter: (String) -> Unit,
    onFilterFocus: (Boolean) -> Unit,
    wrap: Boolean,
    layout: LayoutClass,
    tight: Boolean,
    horizontal: Dp,
    onCopy: (String) -> Unit,
) {
    val toggles: @Composable () -> Unit = {
        val followDescription = stringResource(Res.string.follow_chip_description)
        ToggleChip(
            selected = state.following,
            onClick = { onIntent(if (state.following) LogsIntent.Pause else LogsIntent.Follow) },
            label = { Text(stringResource(Res.string.follow), Modifier.spokenAs(followDescription)) },
            modifier = Modifier.testTag(FOLLOW_CHIP_TAG),
        )
        ToggleChip(
            selected = wrap,
            onClick = { onIntent(LogsIntent.ToggleWrap(wrap)) },
            label = { Text(stringResource(Res.string.wrap)) },
        )
        ToggleChip(
            selected = state.timestamps,
            onClick = { onIntent(LogsIntent.ToggleTimestamps) },
            label = { Text(stringResource(Res.string.timestamps)) },
        )
        ToggleChip(
            selected = state.previous,
            onClick = { onIntent(LogsIntent.TogglePrevious) },
            label = { Text(stringResource(Res.string.previous)) },
        )
        val copyDescription = stringResource(Res.string.copy_visible_description)
        TextAction(
            onClick = { onCopy(LogFormat.copy(state.rows, sources = state.multiSource, timestamps = state.timestamps)) },
            enabled = state.lineRows > 0,
        ) { Text(stringResource(Res.string.copy_visible), Modifier.spokenAs(copyDescription)) }
    }
    val toggled = rememberScrollState()
    if (layout == LayoutClass.COMPACT) {
        FlowRow(Modifier.fillMaxWidth().keepsReach().padding(horizontal = horizontal), itemVerticalAlignment = Alignment.CenterVertically) {
            // A fixed width, which the weight stretches: FlowRow would else ask the field how wide it would like to be.
            val room = if (tight) Modifier.weight(1f).width(FilterLeast) else Modifier.fillMaxWidth()
            FilterField(filter, setFilter, onFilterFocus, room, tight)
            // Wraps instead of scrolling sideways: at large text Previous and Copy were cut at the edge.
            FlowRow(
                if (tight) Modifier.leaves(FilterLeast).horizontalScroll(toggled) else Modifier.fillMaxWidth(),
                // Closer than elsewhere, so the five stand on one line of a phone 400 dp wide.
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) { toggles() }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().keepsReach().padding(horizontal = horizontal),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterField(filter, setFilter, onFilterFocus, Modifier.weight(1f).widthIn(max = 520.dp), tight)
            toggles()
        }
    }
}

/** What the filter keeps beside the toggles, about ten letters. */
private val FilterLeast = 140.dp

/** At most what [least] and a gap leave of the width; the gap stands before it. */
private fun Modifier.leaves(least: Dp): Modifier = layout { measurable, constraints ->
    val gap = 8.dp.roundToPx()
    val most = (constraints.maxWidth - least.roundToPx() - gap).coerceAtLeast(0)
    val inside = measurable.measure(constraints.copy(minWidth = 0, maxWidth = most))
    layout(inside.width + gap, inside.height) { inside.placeRelative(gap, 0) }
}

/**
 * A filter is technical text that may name a host, a token or a Secret's key: the keyboard is asked for no suggestions and
 * no learning ([PrivateKeyboard]), as the editor's search is. The box carries the toolbar's weight for the field.
 */
@Composable
private fun FilterField(
    filter: String,
    setFilter: (String) -> Unit,
    onFocus: (Boolean) -> Unit,
    modifier: Modifier,
    tight: Boolean,
) {
    Box(modifier.onFocusChanged { onFocus(it.hasFocus) }) {
        PrivateKeyboard { FilterTextField(filter, setFilter, tight) }
    }
}

@Composable
private fun FilterTextField(filter: String, setFilter: (String) -> Unit, tight: Boolean) {
    LineField(
        value = filter,
        onValueChange = setFilter,
        name = stringResource(Res.string.filter_placeholder),
        modifier = Modifier.fillMaxWidth().testTag(LOG_FILTER_TAG),
        tight = tight,
        leadingIcon = if (tight) {
            null
        } else {
            { Icon(Pock8sIcons.Search, contentDescription = null, modifier = Modifier.size(20.dp.scaledLikeText())) }
        },
        trailingIcon = if (filter.isNotEmpty()) {
            {
                val clear = stringResource(Res.string.filter_clear)
                IconAction(Pock8sIcons.Close, clear, { setFilter("") }, tint = Pock8sTheme.colors.textMuted)
            }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
    )
}

/** Retry under a stopped log, or the login or server trust when only the user can resolve it ([FailureAction]). */
@Composable
private fun BannerAction(failure: LogFailure?, onIntent: (LogsIntent) -> Unit) {
    val kube = failure?.kube
    if (kube?.resolution != null) {
        FailureAction(kube, onRetry = { onIntent(LogsIntent.Retry) }, onResolve = { onIntent(LogsIntent.Resolve) })
    } else {
        TextAction(onClick = { onIntent(LogsIntent.Retry) }) { Text(stringResource(Res.string.retry)) }
    }
}

/** Problems that leave the log readable: a stopped source, the cap, a refused pick. The log itself stays below. */
@Composable
private fun Banners(state: LogsScreenState, onIntent: (LogsIntent) -> Unit, pane: Boolean, horizontal: Dp) {
    val readable = state.readable
    val phase = state.phase
    if (readable && phase is LogPhase.Failed) {
        Banner(HealthState.FAILED, reasonText(phase.failure), horizontal) { BannerAction(phase.failure, onIntent) }
    }
    val failed = state.failed
    if (readable && failed.isNotEmpty()) {
        val first = failed.first()
        val reason = first.failure?.let { reasonText(it) }.orEmpty()
        val text = if (failed.size == 1) {
            stringResource(Res.string.banner_stopped, first.source.label, reason)
        } else {
            pluralStringResource(Res.plurals.banner_stopped_more, failed.size - 1, first.source.label, failed.size - 1, reason)
        }
        Banner(HealthState.FAILED, text, horizontal) { BannerAction(first.failure, onIntent) }
    }
    if (readable && state.withoutPrevious.isNotEmpty()) {
        // Nothing went wrong and a retry finds the same, so there is no action.
        Banner(HealthState.UNKNOWN, noPreviousText(state.withoutPrevious), horizontal) {}
    }
    if (state.overCap > 0) {
        Banner(HealthState.SUSPENDED, stringResource(Res.string.banner_over_cap, state.followed, state.sources.size), horizontal) {
            if (!pane) TextAction(onClick = { onIntent(LogsIntent.OpenSources) }) { Text(stringResource(Res.string.banner_choose)) }
        }
    }
    if (state.notice == LogsNotice.CapReached) {
        Banner(HealthState.WARNING, stringResource(Res.string.banner_cap_reached, state.maxSources), horizontal) {
            IconAction(Pock8sIcons.Close, stringResource(Res.string.banner_dismiss), { onIntent(LogsIntent.DismissNotice) })
        }
    }
}

/** Which of the sources beside those with lines have no previous log, and why. */
@Composable
private fun noPreviousText(sources: List<SourceItem>): String {
    val name = sources.firstOrNull()?.let { UntrustedString.of(it.label).visibleText }.orEmpty()
    val more = sources.size - 1
    return if (more > 0) {
        pluralStringResource(Res.plurals.banner_no_previous_more, more, name, more)
    } else {
        stringResource(Res.string.banner_no_previous, name)
    }
}

/** Lines are shown, or would be without the filter: what went wrong stands in a banner above them. */
private val LogsScreenState.readable: Boolean
    get() = content == LogsContent.LINES || content == LogsContent.FILTERED_EMPTY

/**
 * Says once what a banner shows when it appears, and not again while it stays; what appears in one moment as one, in the
 * order of the banners. In the app's words with the names of the sources: a reason may be the server's text, which is read
 * where it stands.
 */
@Composable
private fun BannerSpeech(state: LogsScreenState, announcer: Announcer) {
    val capReached = stringResource(Res.string.banner_cap_reached, state.maxSources)
    val refused = state.notice == LogsNotice.CapReached

    val overCap = stringResource(Res.string.banner_over_cap, state.followed, state.sources.size)
    val over = state.overCap > 0

    val failed = if (state.readable) state.failed else emptyList()
    val name = failed.firstOrNull()?.let { UntrustedString.of(it.label).visibleText }.orEmpty()
    val stopped = if (failed.size > 1) {
        pluralStringResource(Res.plurals.banner_stopped_more_said, failed.size - 1, name, failed.size - 1)
    } else {
        stringResource(Res.string.banner_stopped_said, name)
    }
    val sources = failed.map { it.source }.toSet()

    val ended = stringResource(Res.string.banner_failed_said)
    val streamFailed = state.readable && state.phase is LogPhase.Failed

    val without = if (state.readable) state.withoutPrevious else emptyList()
    val noPrevious = noPreviousText(without)

    val shown = ShownBanners(streamFailed, sources, over, refused, without.map { it.source }.toSet())
    var known by remember { mutableStateOf(ShownBanners()) }
    LaunchedEffect(shown) {
        val news = listOfNotNull(
            ended.takeIf { shown.streamFailed && !known.streamFailed },
            stopped.takeIf { (shown.stopped - known.stopped).isNotEmpty() },
            noPrevious.takeIf { (shown.noPrevious - known.noPrevious).isNotEmpty() },
            overCap.takeIf { shown.overCap && !known.overCap },
            capReached.takeIf { shown.refused && !known.refused },
        )
        known = shown
        if (news.isNotEmpty()) announcer.say(news.joinToString(" "))
    }
}

/** What the banners say, without their words. */
private data class ShownBanners(
    val streamFailed: Boolean = false,
    val stopped: Set<LogSource> = emptySet(),
    val overCap: Boolean = false,
    val refused: Boolean = false,
    val noPrevious: Set<LogSource> = emptySet(),
)

@Composable
private fun Banner(health: HealthState, text: String, horizontal: Dp, action: @Composable () -> Unit) {
    Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth().keepsReach()) {
        Row(Modifier.padding(start = horizontal, end = 8.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusGlyph(health, size = 16.dp)
            UntrustedText(
                text,
                Modifier.weight(1f).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                maxLength = MESSAGE_LENGTH,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            action()
        }
    }
    HorizontalDivider(color = Pock8sTheme.colors.line)
}

@Composable
private fun Body(
    state: LogsScreenState,
    onIntent: (LogsIntent) -> Unit,
    wrap: Boolean,
    listState: LazyListState,
    horizontal: Dp,
    onCopy: (String) -> Unit,
    clearFilter: () -> Unit,
    pane: Boolean,
    keyboard: WindowInsets,
) {
    when (state.content) {
        LogsContent.LINES -> LogList(state, onIntent, wrap, listState, horizontal, keyboard)
        // Each empty log says why it is empty and what helps, in the empty state poctos's logs share.
        LogsContent.FILTERED_EMPTY -> Empty(Pock8sIcons.Search, Res.string.filtered_empty_title, Res.string.filtered_empty) {
            OutlinedButton(onClick = clearFilter) { Text(stringResource(Res.string.filter_clear)) }
        }
        // Drawn by LogsScreen: placeholder lines after the activity delay, blank before.
        LogsContent.LOADING -> Unit
        LogsContent.NO_LINES -> Empty(Pock8sIcons.History, Res.string.no_lines_title, Res.string.no_lines)
        LogsContent.EMPTY_LOG -> Empty(Pock8sIcons.History, Res.string.empty_log_title, Res.string.empty_log)
        LogsContent.NO_SOURCES -> Empty(Pock8sIcons.Kind, Res.string.no_sources_title, Res.string.no_sources)
        // Beside the source list of a pane the choice is already in view; elsewhere the action opens it.
        LogsContent.ALL_HIDDEN -> Empty(
            Pock8sIcons.Sliders,
            Res.string.all_hidden_title,
            Res.string.all_hidden,
            action = if (pane) {
                null
            } else {
                { OutlinedButton(onClick = { onIntent(LogsIntent.OpenSources) }) { Text(stringResource(Res.string.sources)) } }
            },
        )
        LogsContent.WAITING -> Block(horizontal) {
            Headline(HealthState.PROGRESSING, stringResource(Res.string.waiting_title))
            val waiting = state.sources.firstOrNull { it.condition == SourceCondition.WAITING }
            val reason = (waiting?.failure as? LogFailure.WaitingToStart)?.reason
            if (reason != null) {
                UntrustedText(
                    stringResource(Res.string.waiting_reason, reason),
                    maxLength = MESSAGE_LENGTH,
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(stringResource(Res.string.waiting_body), color = Pock8sTheme.colors.textMuted)
        }
        LogsContent.FORBIDDEN -> Block(horizontal) {
            val failure = (state.failure as LogFailure.Forbidden).failure
            Headline(HealthState.SUSPENDED, stringResource(Res.string.forbidden_title))
            // The namespace is the cluster's text.
            WholeUntrustedText(stringResource(Res.string.forbidden_counter, failure.missingPermission()))
            // No command when a word of the cluster is not plain: the permission above is what there is to send.
            val command = failure.kubectl()
            if (command != null) {
                CommandText(command)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (command != null) {
                    OutlinedButton(onClick = { onCopy(command) }) { CopyCheckLabel() }
                }
                TextAction(onClick = { onIntent(LogsIntent.Retry) }) { Text(stringResource(Res.string.retry)) }
            }
        }
        LogsContent.NO_PREVIOUS -> Block(horizontal) {
            Headline(HealthState.UNKNOWN, stringResource(Res.string.no_previous_title))
            Text(stringResource(Res.string.no_previous_body))
            OutlinedButton(onClick = { onIntent(LogsIntent.TogglePrevious) }) { Text(stringResource(Res.string.show_current)) }
        }
        LogsContent.PREVIOUS_NOT_YET -> Block(horizontal) {
            // Progressing while the follow still asks on its own. The headline and the line that says so are one polite
            // live region, so the stop is announced once, in words.
            Headline(
                if (state.retryingPrevious) HealthState.PROGRESSING else HealthState.UNKNOWN,
                stringResource(Res.string.previous_not_yet_title),
                live = true,
                detail = if (state.retryingPrevious) {
                    pluralStringResource(Res.plurals.previous_not_yet_retrying, state.notYetMinutes, state.notYetMinutes)
                } else {
                    stringResource(Res.string.previous_not_yet_stopped)
                },
            )
            Text(stringResource(Res.string.previous_not_yet_body))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onIntent(LogsIntent.Retry) }) { Text(stringResource(Res.string.retry)) }
                TextAction(onClick = { onIntent(LogsIntent.TogglePrevious) }) { Text(stringResource(Res.string.show_current)) }
            }
        }
        LogsContent.CONNECTION_LOST ->
            Failure(HealthState.FAILED, stringResource(Res.string.connection_lost_title), state, onIntent, horizontal)
        LogsContent.NOT_FOUND -> Block(horizontal) {
            Headline(HealthState.UNKNOWN, stringResource(Res.string.not_found_title))
            Text(stringResource(Res.string.not_found_body))
            OutlinedButton(onClick = { onIntent(LogsIntent.Retry) }) { Text(stringResource(Res.string.retry)) }
        }
        LogsContent.FAILED -> Failure(HealthState.FAILED, stringResource(Res.string.failed_title), state, onIntent, horizontal)
    }
}

@Composable
private fun Failure(health: HealthState, title: String, state: LogsScreenState, onIntent: (LogsIntent) -> Unit, horizontal: Dp) {
    Block(horizontal) {
        Headline(health, title)
        state.failure?.let { failure ->
            val detail = when (failure) {
                is LogFailure.ConnectionLost -> failureText(failure.cause)
                is LogFailure.Other -> failureText(failure.failure)
                LogFailure.NotRetrievable -> stringResource(Res.string.not_retrievable_body)
                else -> reasonText(failure)
            }
            UntrustedText(
                detail,
                allowLineBreaks = true,
                maxLength = MESSAGE_LENGTH,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val kube = state.failure?.kube
        if (kube != null) {
            FailureAction(kube, onRetry = { onIntent(LogsIntent.Retry) }, onResolve = { onIntent(LogsIntent.Resolve) })
        } else {
            OutlinedButton(onClick = { onIntent(LogsIntent.Retry) }) { Text(stringResource(Res.string.retry)) }
        }
    }
}

@Composable
private fun Block(horizontal: Dp, content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = horizontal, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Empty(icon: ImageVector, title: StringResource, body: StringResource, action: (@Composable () -> Unit)? = null) {
    EmptyPane(icon, stringResource(title), stringResource(body), Modifier.testTag(LOG_EMPTY_TAG), action = action)
}

/**
 * A state headline that wraps. The glyph is decorative; the status word is spoken, so the state never relies on colour.
 * [live] makes it a polite live region, for a state that changes without the user's tap; [detail] is a muted line under
 * it in the same node, so a screen reader announces what changed, not only the status word.
 */
@Composable
private fun Headline(health: HealthState, title: String, live: Boolean = false, detail: String? = null) {
    val word = stateBeside(title, statusWord(health))
    Column(
        Modifier.semantics(mergeDescendants = true) {
            heading()
            word?.let { stateDescription = it }
            if (live) liveRegion = LiveRegionMode.Polite
        },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusGlyph(health, size = 20.dp)
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        if (detail != null) Text(detail, color = Pock8sTheme.colors.textMuted)
    }
}
