package io.github.johnnycube.pock8s.feature.events

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.events.generated.Res
import io.github.johnnycube.pock8s.feature.events.generated.all_namespaces
import io.github.johnnycube.pock8s.feature.events.generated.cluster_scope
import io.github.johnnycube.pock8s.feature.events.generated.column_count
import io.github.johnnycube.pock8s.feature.events.generated.column_last_seen
import io.github.johnnycube.pock8s.feature.events.generated.column_message
import io.github.johnnycube.pock8s.feature.events.generated.column_object
import io.github.johnnycube.pock8s.feature.events.generated.column_reason
import io.github.johnnycube.pock8s.feature.events.generated.column_type
import io.github.johnnycube.pock8s.feature.events.generated.count
import io.github.johnnycube.pock8s.feature.events.generated.empty
import io.github.johnnycube.pock8s.feature.events.generated.empty_title
import io.github.johnnycube.pock8s.feature.events.generated.failed_title
import io.github.johnnycube.pock8s.feature.events.generated.filtered_empty
import io.github.johnnycube.pock8s.feature.events.generated.filtered_empty_title
import io.github.johnnycube.pock8s.feature.events.generated.forbidden_counter
import io.github.johnnycube.pock8s.feature.events.generated.forbidden_title
import io.github.johnnycube.pock8s.feature.events.generated.grouped
import io.github.johnnycube.pock8s.feature.events.generated.last_seen
import io.github.johnnycube.pock8s.feature.events.generated.message_of
import io.github.johnnycube.pock8s.feature.events.generated.open_object
import io.github.johnnycube.pock8s.feature.events.generated.retry
import io.github.johnnycube.pock8s.feature.events.generated.show_all
import io.github.johnnycube.pock8s.feature.events.generated.shown
import io.github.johnnycube.pock8s.feature.events.generated.title
import io.github.johnnycube.pock8s.feature.events.generated.type_normal
import io.github.johnnycube.pock8s.feature.events.generated.type_other
import io.github.johnnycube.pock8s.feature.events.generated.type_warning
import io.github.johnnycube.pock8s.feature.events.generated.unreachable_banner
import io.github.johnnycube.pock8s.feature.events.generated.unreachable_title
import io.github.johnnycube.pock8s.feature.events.generated.warnings_only
import io.github.johnnycube.pock8s.ui.access.CommandText
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.activity.rememberRetryHold
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.empty.EmptyPane
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureAdvice
import io.github.johnnycube.pock8s.ui.failure.kubectl
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.speech.AnnounceOn
import io.github.johnnycube.pock8s.ui.speech.ConnectionAnnouncer
import io.github.johnnycube.pock8s.ui.speech.keptWhileRead
import io.github.johnnycube.pock8s.ui.speech.spokenAge
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenTimes
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.status.stateBeside
import io.github.johnnycube.pock8s.ui.status.statusWord
import io.github.johnnycube.pock8s.ui.text.ExpandableUntrustedText
import io.github.johnnycube.pock8s.ui.text.NAME_LINES
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

const val EVENTS_LIST_TAG = "events-list"

/** No events, or none that is a warning while the filter is on. */
const val EVENTS_EMPTY_TAG = "events-empty"

internal fun eventRowTag(key: String): String = "event:$key"

/** Cap for messages and condition texts: long enough for a real controller message, short enough for one row. */
internal const val MESSAGE_LENGTH: Int = 4096

/**
 * The event stream. Stateless: [state] in, [onIntent] out. Compact and medium windows show two-line rows; expanded
 * windows a table with one column per field, since a stretched two-line row wastes the width. A row opens its object's
 * detail on the Events tab.
 */
@Composable
fun EventsScreen(
    state: EventsScreenState,
    onIntent: (EventsIntent) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    previous: EventsScreenState? = null,
) {
    val layout = LocalLayoutClass.current
    val horizontal = if (layout == LayoutClass.COMPACT) 16.dp else 24.dp
    val table = layout == LayoutClass.EXPANDED
    val activity = state.activity
    val syncing = state.content == EventsContent.Syncing
    val stale = previous?.takeIf { syncing && it.rows.isNotEmpty() }
    val shown = rememberActivityShown(activity != null, atOnce = stale != null)
    val description = activityDescription(state, activity)
    // A failure keeps its place while its Retry runs, with the button busy, instead of blinking through blank.
    val retryHold = rememberRetryHold<EventsPhase>(loading = syncing)
    val held = retryHold.heldWhile(syncing)
    val retry: () -> Unit = {
        retryHold.hold(state.phase)
        onIntent(EventsIntent.Retry)
    }
    val resolve: () -> Unit = { onIntent(EventsIntent.Resolve) }
    Column(modifier.fillMaxSize()) {
        Header(state, onIntent, horizontal)
        val phase = state.phase
        if (phase is EventsPhase.Unreachable && state.content == EventsContent.Rows) {
            Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = horizontal, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusGlyph(HealthState.UNKNOWN, size = 16.dp)
                    Text(
                        stringResource(Res.string.unreachable_banner, formatAge(phase.since, state.now)),
                        Modifier
                            .weight(1f)
                            .padding(start = 8.dp)
                            .spokenAs(stringResource(Res.string.unreachable_banner, spokenAge(phase.since, state.now))),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextAction(onClick = { onIntent(EventsIntent.Retry) }) { Text(stringResource(Res.string.retry)) }
                }
            }
        }
        // On the header's hairline, taking no height. A skeleton or stale rows below carry the description instead.
        val describedBelow = syncing && held == null && (stale != null || shown)
        ActivityBar(activity != null, if (describedBelow) null else description, shown = shown)
        ConnectionAnnouncer(state.clusterId, state.cluster, state.connection)
        // The answer to a filter chip and to a list that cannot be read shows below what the reader is on.
        val answer = when (state.content) {
            EventsContent.Rows -> pluralStringResource(Res.plurals.shown, state.rows.size, state.rows.size)
            EventsContent.FilteredEmpty -> stringResource(Res.string.filtered_empty_title)
            EventsContent.Empty -> stringResource(Res.string.empty_title)
            EventsContent.Syncing -> null
            else -> ""
        }
        AnnounceOn(state.warningsOnly to state.grouped, answer)
        val refused = when (state.content) {
            EventsContent.Forbidden -> stringResource(Res.string.forbidden_title)
            EventsContent.Failed -> stringResource(Res.string.failed_title)
            else -> ""
        }
        AnnounceOn(refused, refused)
        HorizontalDivider(color = Pock8sTheme.colors.line)
        when {
            held != null -> Failure(held, retry, resolve, retrying = true, horizontal)
            stale != null -> StaleEvents(stale, table, horizontal, description.orEmpty())
            else -> when (state.content) {
                EventsContent.Rows -> Rows(state, onIntent, listState, table, horizontal)
                EventsContent.Syncing -> if (shown) EventsSkeleton(table, horizontal, description.orEmpty())
                // Nothing happened lately, or the warning filter hides it all: told apart, with what helps.
                EventsContent.Empty -> EmptyPane(
                    Pock8sIcons.History,
                    stringResource(Res.string.empty_title),
                    stringResource(Res.string.empty),
                    Modifier.testTag(EVENTS_EMPTY_TAG),
                )
                EventsContent.FilteredEmpty -> EmptyPane(
                    Pock8sIcons.Search,
                    stringResource(Res.string.filtered_empty_title),
                    stringResource(Res.string.filtered_empty),
                    Modifier.testTag(EVENTS_EMPTY_TAG),
                ) {
                    OutlinedButton(onClick = { onIntent(EventsIntent.ToggleWarnings) }) { Text(stringResource(Res.string.show_all)) }
                }
                EventsContent.Forbidden -> {
                    val failure = (phase as EventsPhase.Forbidden).failure
                    Column(Modifier.padding(horizontal = horizontal, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Headline(HealthState.SUSPENDED, stringResource(Res.string.forbidden_title))
                        // The namespace is the cluster's text.
                        WholeUntrustedText(stringResource(Res.string.forbidden_counter, failure.missingPermission()))
                        // No command when a word of the cluster is not plain: the permission above is what there is to send.
                        failure.kubectl()?.let { command ->
                            CommandText(command)
                            OutlinedButton(onClick = { onCopy(command) }) { CopyCheckLabel() }
                        }
                    }
                }
                EventsContent.UnreachableNoData, EventsContent.Failed -> Failure(phase, retry, resolve, retrying = false, horizontal)
            }
        }
    }
}

/** The failure blocks a Retry can leave; [retrying] keeps one in place, its button busy, while the retry runs. */
@Composable
private fun Failure(phase: EventsPhase, retry: () -> Unit, resolve: () -> Unit, retrying: Boolean, horizontal: Dp) {
    when (phase) {
        is EventsPhase.Unreachable -> {
            Failure(stringResource(Res.string.unreachable_title), phase.cause, retry, resolve, retrying, horizontal)
        }
        is EventsPhase.Failed -> Failure(stringResource(Res.string.failed_title), phase.failure, retry, resolve, retrying, horizontal)
        else -> Unit
    }
}

@Composable
private fun Header(state: EventsScreenState, onIntent: (EventsIntent) -> Unit, horizontal: Dp) {
    val scope = when (val scope = state.scope) {
        NamespaceScope.All -> stringResource(Res.string.all_namespaces)
        NamespaceScope.ClusterWide -> stringResource(Res.string.cluster_scope)
        is NamespaceScope.Named -> scope.name
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val large = largeFont()
        val title = @Composable {
            Text(
                stringResource(Res.string.title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.screenTitle(),
            )
        }
        val place = @Composable { modifier: Modifier ->
            UntrustedText(
                listOfNotNull(if (large) scope else "  $scope", state.cluster).joinToString(" · "),
                modifier,
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
                maxLines = if (large) NAME_LINES else 1,
            )
        }
        val count = @Composable {
            if (state.content == EventsContent.Rows) {
                Text(
                    pluralStringResource(Res.plurals.shown, state.rows.size, state.rows.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                )
            }
        }
        if (large) {
            // Beside the title and the count, the namespace had room for one word.
            title()
            place(Modifier)
            count()
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                title()
                place(Modifier.weight(1f))
                count()
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ToggleChip(
                selected = state.warningsOnly,
                onClick = { onIntent(EventsIntent.ToggleWarnings) },
                label = { Text(stringResource(Res.string.warnings_only, state.warnings)) },
                leadingIcon = { StatusGlyph(HealthState.WARNING, size = 16.dp) },
            )
            ToggleChip(
                selected = state.grouped,
                onClick = { onIntent(EventsIntent.ToggleGrouped) },
                label = { Text(stringResource(Res.string.grouped)) },
            )
        }
    }
}

@Composable
private fun Failure(
    title: String,
    failure: KubeFailure,
    retry: () -> Unit,
    resolve: () -> Unit,
    retrying: Boolean,
    horizontal: Dp,
) {
    Column(Modifier.padding(horizontal = horizontal, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Headline(HealthState.FAILED, title)
        UntrustedText(
            failureAdvice(failure),
            allowLineBreaks = true,
            maxLength = MESSAGE_LENGTH,
            maxLines = Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
        )
        FailureAction(failure, onRetry = retry, onResolve = resolve, retrying = retrying)
    }
}

@Composable
internal fun Rows(
    state: EventsScreenState,
    onIntent: (EventsIntent) -> Unit,
    listState: LazyListState,
    table: Boolean,
    horizontal: Dp,
    tag: String = EVENTS_LIST_TAG,
) {
    Column(Modifier.fillMaxSize()) {
        if (table) TableHeader(horizontal)
        LazyColumn(Modifier.fillMaxSize().testTag(tag), state = listState) {
            items(state.rows, key = { it.key }, contentType = { "event" }) { row ->
                val open = stringResource(Res.string.open_object, row.involved.label)
                val modifier = Modifier
                    .fillMaxWidth()
                    .focusReturnsHere(eventRowTag(row.key))
                    .clickable(onClickLabel = open) { onIntent(EventsIntent.OpenInvolved(row.involved)) }
                    .testTag(eventRowTag(row.key))
                val heard = keptWhileRead(eventRowTag(row.key), state.now, subject = row)
                if (table) {
                    TableRow(
                        row,
                        state.now,
                        heard,
                        modifier,
                        horizontal,
                    )
                } else {
                    TwoLineRow(row, state.now, heard, modifier, horizontal)
                }
                HorizontalDivider(Modifier.padding(start = horizontal), color = Pock8sTheme.colors.line)
            }
        }
    }
}

private fun EventType.health(): HealthState = when (this) {
    EventType.WARNING -> HealthState.WARNING
    EventType.NORMAL -> HealthState.HEALTHY
    EventType.OTHER -> HealthState.UNKNOWN
}

@Composable
private fun EventType.word(): String = stringResource(
    when (this) {
        EventType.WARNING -> Res.string.type_warning
        EventType.NORMAL -> Res.string.type_normal
        EventType.OTHER -> Res.string.type_other
    },
)

@Composable
private fun lastSeen(row: EventRow, now: Instant): String =
    row.lastSeen?.let { stringResource(Res.string.last_seen, formatAge(it, now)) } ?: "–"

@Composable
private fun spokenLastSeen(row: EventRow, now: Instant): String? =
    row.lastSeen?.let { stringResource(Res.string.last_seen, spokenAge(it, now)) }

@Composable
private fun TwoLineRow(row: EventRow, now: Instant, heard: Instant, modifier: Modifier, horizontal: Dp) {
    Row(
        modifier.heightIn(min = 64.dp).padding(horizontal = horizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val word = row.type.word()
        StatusGlyph(row.type.health(), Modifier.semantics { contentDescription = word }, size = 20.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val large = largeFont()
            val reason = @Composable { modifier: Modifier ->
                UntrustedText(
                    row.reason,
                    modifier,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    maxLines = if (large) NAME_LINES else 1,
                )
            }
            val countAndAge = @Composable {
                if (row.count > 1) {
                    Text(
                        stringResource(Res.string.count, row.count),
                        Modifier.spokenAs(spokenTimes(row.count)),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Text(
                    lastSeen(row, now),
                    Modifier.spokenAs(spokenLastSeen(row, heard)),
                    style = MaterialTheme.typography.labelMedium,
                    color = Pock8sTheme.colors.textMuted,
                )
            }
            if (large) {
                // The reason has the line to itself; beside the count and the age it kept three letters.
                reason(Modifier)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { countAndAge() }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    reason(Modifier.weight(1f, fill = false))
                    countAndAge()
                }
            }
            UntrustedText(row.involved.label, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
            ExpandableUntrustedText(
                row.message,
                collapsedLines = 2,
                of = stringResource(Res.string.message_of, row.reason),
                style = MaterialTheme.typography.bodySmall,
                maxLength = MESSAGE_LENGTH,
            )
        }
    }
}

private val TypeWidth = 108.dp
private val CountWidth = 64.dp
private val SeenWidth = 96.dp

@Composable
internal fun TableHeader(horizontal: Dp) {
    val style = MaterialTheme.typography.labelMedium
    val color = Pock8sTheme.colors.textMuted
    Row(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(Res.string.column_type), Modifier.width(TypeWidth), style = style, color = color)
        Text(stringResource(Res.string.column_object), Modifier.weight(1.2f), style = style, color = color)
        Text(stringResource(Res.string.column_reason), Modifier.weight(0.9f), style = style, color = color)
        Text(stringResource(Res.string.column_count), Modifier.width(CountWidth), style = style, color = color, textAlign = TextAlign.End)
        Text(stringResource(Res.string.column_last_seen), Modifier.width(SeenWidth), style = style, color = color)
        Text(stringResource(Res.string.column_message), Modifier.weight(2.4f), style = style, color = color)
    }
    HorizontalDivider(color = Pock8sTheme.colors.line)
}

@Composable
private fun TableRow(row: EventRow, now: Instant, heard: Instant, modifier: Modifier, horizontal: Dp) {
    val style = MaterialTheme.typography.bodyMedium
    Row(
        modifier.heightIn(min = 48.dp).padding(horizontal = horizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusBadge(row.type.health(), Modifier.width(TypeWidth), reason = row.type.word(), style = style, ownStop = false)
        UntrustedText(row.involved.label, Modifier.weight(1.2f), style = style)
        UntrustedText(row.reason, Modifier.weight(0.9f), style = style.copy(fontWeight = FontWeight.Medium))
        Text(
            if (row.count > 1) stringResource(Res.string.count, row.count) else "",
            Modifier.width(CountWidth).spokenAs(if (row.count > 1) spokenTimes(row.count) else null),
            style = style,
            textAlign = TextAlign.End,
        )
        Text(
            lastSeen(row, now),
            Modifier.width(SeenWidth).spokenAs(spokenLastSeen(row, heard)),
            style = style,
            color = Pock8sTheme.colors.textMuted,
        )
        ExpandableUntrustedText(
            row.message,
            collapsedLines = 2,
            of = stringResource(Res.string.message_of, row.reason),
            modifier = Modifier.weight(2.4f),
            style = MaterialTheme.typography.bodySmall,
            maxLength = MESSAGE_LENGTH,
        )
    }
}

/**
 * A state headline that wraps: `StatusBadge` keeps its words on one line, which cuts a long failure title on phones.
 * The glyph is decorative; the status word is the spoken state, so the headline still never relies on colour.
 */
@Composable
private fun Headline(state: HealthState, title: String) {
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
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}
