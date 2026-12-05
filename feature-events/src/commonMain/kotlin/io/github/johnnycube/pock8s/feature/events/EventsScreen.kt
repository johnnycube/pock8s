package io.github.johnnycube.pock8s.feature.events

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import io.github.johnnycube.pock8s.feature.events.generated.copy_command
import io.github.johnnycube.pock8s.feature.events.generated.count
import io.github.johnnycube.pock8s.feature.events.generated.empty
import io.github.johnnycube.pock8s.feature.events.generated.failed_title
import io.github.johnnycube.pock8s.feature.events.generated.filtered_empty
import io.github.johnnycube.pock8s.feature.events.generated.forbidden_counter
import io.github.johnnycube.pock8s.feature.events.generated.forbidden_title
import io.github.johnnycube.pock8s.feature.events.generated.grouped
import io.github.johnnycube.pock8s.feature.events.generated.last_seen
import io.github.johnnycube.pock8s.feature.events.generated.open_object
import io.github.johnnycube.pock8s.feature.events.generated.retry
import io.github.johnnycube.pock8s.feature.events.generated.show_all
import io.github.johnnycube.pock8s.feature.events.generated.shown
import io.github.johnnycube.pock8s.feature.events.generated.syncing
import io.github.johnnycube.pock8s.feature.events.generated.title
import io.github.johnnycube.pock8s.feature.events.generated.type_normal
import io.github.johnnycube.pock8s.feature.events.generated.type_other
import io.github.johnnycube.pock8s.feature.events.generated.type_warning
import io.github.johnnycube.pock8s.feature.events.generated.unreachable_banner
import io.github.johnnycube.pock8s.feature.events.generated.unreachable_title
import io.github.johnnycube.pock8s.feature.events.generated.warnings_only
import io.github.johnnycube.pock8s.feature.events.kit.HealthBadge
import io.github.johnnycube.pock8s.feature.events.kit.HealthGlyph
import io.github.johnnycube.pock8s.feature.events.kit.LayoutClass
import io.github.johnnycube.pock8s.feature.events.kit.Untrusted
import io.github.johnnycube.pock8s.feature.events.kit.UntrustedText
import io.github.johnnycube.pock8s.feature.events.kit.currentLayoutClass
import io.github.johnnycube.pock8s.feature.events.kit.failureText
import io.github.johnnycube.pock8s.feature.events.kit.formatAge
import io.github.johnnycube.pock8s.feature.events.kit.kubectl
import io.github.johnnycube.pock8s.feature.events.kit.missingPermission
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

const val EVENTS_LIST_TAG = "events-list"

internal fun eventRowTag(key: String): String = "event:$key"

/**
 * The event stream (backlog M3-6). Stateless: [state] in, [onIntent] out. Compact and medium windows show two-line
 * rows; expanded windows a table with one column per field, since a stretched two-line row wastes the width.
 * A row opens its object's detail on the Events tab.
 */
@Composable
fun EventsScreen(
    state: EventsScreenState,
    onIntent: (EventsIntent) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    val layout = currentLayoutClass()
    val horizontal = if (layout == LayoutClass.COMPACT) 16.dp else 24.dp
    Column(modifier.fillMaxSize()) {
        Header(state, onIntent, horizontal)
        val phase = state.phase
        if (phase is EventsPhase.Unreachable && state.content == EventsContent.Rows) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = horizontal, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    HealthGlyph(HealthState.UNKNOWN, size = 16.dp)
                    Text(
                        stringResource(Res.string.unreachable_banner, formatAge(phase.since, state.now)),
                        Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { onIntent(EventsIntent.Retry) }) { Text(stringResource(Res.string.retry)) }
                }
            }
        }
        HorizontalDivider()
        when (state.content) {
            EventsContent.Rows -> Rows(state, onIntent, listState, table = layout == LayoutClass.EXPANDED, horizontal)
            EventsContent.Syncing -> Message(stringResource(Res.string.syncing), horizontal)
            EventsContent.Empty -> Message(stringResource(Res.string.empty), horizontal)
            EventsContent.FilteredEmpty -> Column(
                Modifier.padding(horizontal = horizontal, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(Res.string.filtered_empty, state.total))
                OutlinedButton(onClick = { onIntent(EventsIntent.ToggleWarnings) }) { Text(stringResource(Res.string.show_all)) }
            }
            EventsContent.Forbidden -> {
                val failure = (phase as EventsPhase.Forbidden).failure
                Column(Modifier.padding(horizontal = horizontal, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HealthBadge(
                        HealthState.SUSPENDED,
                        stringResource(Res.string.forbidden_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(stringResource(Res.string.forbidden_counter, failure.missingPermission()))
                    Text(failure.kubectl(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { onCopy(failure.kubectl()) }) { Text(stringResource(Res.string.copy_command)) }
                }
            }
            EventsContent.UnreachableNoData -> Failure(
                stringResource(Res.string.unreachable_title),
                (phase as EventsPhase.Unreachable).cause,
                onIntent,
                horizontal,
            )
            EventsContent.Failed -> Failure(
                stringResource(Res.string.failed_title),
                (phase as EventsPhase.Failed).failure,
                onIntent,
                horizontal,
            )
        }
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            UntrustedText(
                "  $scope · ${state.cluster}",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.content == EventsContent.Rows) {
                Text(
                    pluralStringResource(Res.plurals.shown, state.rows.size, state.rows.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.warningsOnly,
                onClick = { onIntent(EventsIntent.ToggleWarnings) },
                label = { Text(stringResource(Res.string.warnings_only, state.warnings)) },
                leadingIcon = { HealthGlyph(HealthState.WARNING, size = 16.dp) },
            )
            FilterChip(
                selected = state.grouped,
                onClick = { onIntent(EventsIntent.ToggleGrouped) },
                label = { Text(stringResource(Res.string.grouped)) },
            )
        }
    }
}

@Composable
private fun Message(text: String, horizontal: Dp) {
    Text(text, Modifier.padding(horizontal = horizontal, vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Failure(title: String, failure: KubeFailure, onIntent: (EventsIntent) -> Unit, horizontal: Dp) {
    Column(Modifier.padding(horizontal = horizontal, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HealthBadge(HealthState.FAILED, title, style = MaterialTheme.typography.titleMedium)
        UntrustedText(failureText(failure), multiline = true, maxLength = Untrusted.LONG)
        OutlinedButton(onClick = { onIntent(EventsIntent.Retry) }) { Text(stringResource(Res.string.retry)) }
    }
}

@Composable
private fun Rows(
    state: EventsScreenState,
    onIntent: (EventsIntent) -> Unit,
    listState: LazyListState,
    table: Boolean,
    horizontal: Dp,
) {
    Column(Modifier.fillMaxSize()) {
        if (table) TableHeader(horizontal)
        LazyColumn(Modifier.fillMaxSize().testTag(EVENTS_LIST_TAG), state = listState) {
            items(state.rows, key = { it.key }, contentType = { "event" }) { row ->
                val open = stringResource(Res.string.open_object, row.involved.label)
                val modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = open) { onIntent(EventsIntent.OpenInvolved(row.involved)) }
                    .testTag(eventRowTag(row.key))
                if (table) TableRow(row, state.now, modifier, horizontal) else TwoLineRow(row, state.now, modifier, horizontal)
                HorizontalDivider(Modifier.padding(start = horizontal))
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
private fun TwoLineRow(row: EventRow, now: Instant, modifier: Modifier, horizontal: Dp) {
    Row(
        modifier.heightIn(min = 64.dp).padding(horizontal = horizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HealthGlyph(row.type.health(), size = 20.dp, description = row.type.word())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                UntrustedText(
                    row.reason,
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                )
                if (row.count > 1) Text(stringResource(Res.string.count, row.count), style = MaterialTheme.typography.labelMedium)
                Text(lastSeen(row, now), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            UntrustedText(row.involved.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            UntrustedText(
                row.message,
                style = MaterialTheme.typography.bodySmall,
                multiline = true,
                maxLines = 2,
                maxLength = Untrusted.LONG,
            )
        }
    }
}

private val TypeWidth = 108.dp
private val CountWidth = 64.dp
private val SeenWidth = 96.dp

@Composable
private fun TableHeader(horizontal: Dp) {
    val style = MaterialTheme.typography.labelMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(Res.string.column_type), Modifier.width(TypeWidth), style = style, color = color)
        Text(stringResource(Res.string.column_object), Modifier.weight(1.2f), style = style, color = color)
        Text(stringResource(Res.string.column_reason), Modifier.weight(0.9f), style = style, color = color)
        Text(stringResource(Res.string.column_count), Modifier.width(CountWidth), style = style, color = color, textAlign = TextAlign.End)
        Text(stringResource(Res.string.column_last_seen), Modifier.width(SeenWidth), style = style, color = color)
        Text(stringResource(Res.string.column_message), Modifier.weight(2.4f), style = style, color = color)
    }
    HorizontalDivider()
}

@Composable
private fun TableRow(row: EventRow, now: Instant, modifier: Modifier, horizontal: Dp) {
    val style = MaterialTheme.typography.bodyMedium
    Row(
        modifier.heightIn(min = 48.dp).padding(horizontal = horizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HealthBadge(row.type.health(), row.type.word(), Modifier.width(TypeWidth), style = style)
        UntrustedText(row.involved.label, Modifier.weight(1.2f), style = style, color = MaterialTheme.colorScheme.primary)
        UntrustedText(row.reason, Modifier.weight(0.9f), style = style.copy(fontWeight = FontWeight.Medium))
        Text(
            if (row.count > 1) stringResource(Res.string.count, row.count) else "",
            Modifier.width(CountWidth),
            style = style,
            textAlign = TextAlign.End,
        )
        Text(lastSeen(row, now), Modifier.width(SeenWidth), style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
        UntrustedText(
            row.message,
            Modifier.weight(2.4f),
            style = MaterialTheme.typography.bodySmall,
            multiline = true,
            maxLines = 2,
            maxLength = Untrusted.LONG,
        )
    }
}
