package io.github.johnnycube.pock8s.feature.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.feature.events.generated.Res
import io.github.johnnycube.pock8s.feature.events.generated.all_namespaces
import io.github.johnnycube.pock8s.feature.events.generated.cluster_scope
import io.github.johnnycube.pock8s.feature.events.generated.loading
import io.github.johnnycube.pock8s.feature.events.generated.reconnecting
import io.github.johnnycube.pock8s.feature.events.generated.reconnecting_unnamed
import io.github.johnnycube.pock8s.ui.activity.Skeleton
import io.github.johnnycube.pock8s.ui.activity.SkeletonBlock
import io.github.johnnycube.pock8s.ui.activity.SkeletonLine
import io.github.johnnycube.pock8s.ui.activity.StaleContent
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val EVENTS_SKELETON_TAG = "events-skeleton"
internal const val EVENTS_STALE_TAG = "events-stale"

@Composable
internal fun scopeLabel(scope: NamespaceScope): String = when (scope) {
    NamespaceScope.All -> stringResource(Res.string.all_namespaces)
    NamespaceScope.ClusterWide -> stringResource(Res.string.cluster_scope)
    is NamespaceScope.Named -> scope.name
}

/** What screen readers hear: "Loading events in shop", "Reconnecting to lab". */
@Composable
internal fun activityDescription(state: EventsScreenState, activity: EventsActivity?): String? = when (activity) {
    EventsActivity.LOADING -> stringResource(Res.string.loading, scopeLabel(state.scope))
    EventsActivity.RECONNECTING -> state.cluster?.let { stringResource(Res.string.reconnecting, it) }
        ?: stringResource(Res.string.reconnecting_unnamed)
    null -> null
}

/**
 * Placeholder rows in the geometry of the real ones: the 64dp two-line rows (glyph, reason, object, message), or the
 * table's header and 48dp rows on expanded windows, under the real header. Static; shown after the activity delay, together with the bar.
 */
@Composable
internal fun EventsSkeleton(table: Boolean, horizontal: Dp, description: String) {
    Skeleton(description, Modifier.fillMaxSize().clipToBounds().testTag(EVENTS_SKELETON_TAG)) {
        // Laid out at full height and clipped by the pane, so the last rows are cut, not squeezed.
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)) {
            // The columns are fixed, so the real header stands above the placeholders.
            if (table) TableHeader(horizontal)
            repeat(SKELETON_ROWS) { index ->
                if (table) TableSkeletonRow(index, horizontal) else TwoLineSkeletonRow(index, horizontal)
                HorizontalDivider(Modifier.padding(start = horizontal), color = Pock8sTheme.colors.line)
            }
        }
    }
}

@Composable
private fun TwoLineSkeletonRow(index: Int, horizontal: Dp) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = horizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SkeletonBlock(CircleShape, Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SkeletonLine(MaterialTheme.typography.bodyMedium, Modifier.fillMaxWidth(widthOf(index, REASON_WIDTHS)))
            SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.fillMaxWidth(widthOf(index, OBJECT_WIDTHS)))
            SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.fillMaxWidth(widthOf(index, MESSAGE_WIDTHS)))
        }
    }
}

@Composable
private fun TableSkeletonRow(index: Int, horizontal: Dp) {
    val style = MaterialTheme.typography.bodyMedium
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = horizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.width(108.dp), verticalAlignment = Alignment.CenterVertically) {
            SkeletonBlock(CircleShape, Modifier.size(16.dp))
            SkeletonLine(style, Modifier.padding(start = 6.dp).width(56.dp))
        }
        Box(Modifier.weight(1.2f)) { SkeletonLine(style, Modifier.fillMaxWidth(widthOf(index, OBJECT_WIDTHS))) }
        Box(Modifier.weight(0.9f)) { SkeletonLine(style, Modifier.fillMaxWidth(widthOf(index, REASON_WIDTHS))) }
        Box(Modifier.width(64.dp))
        Box(Modifier.width(96.dp)) { SkeletonLine(style, Modifier.width(48.dp)) }
        Box(Modifier.weight(2.4f)) {
            SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.fillMaxWidth(widthOf(index, MESSAGE_WIDTHS)))
        }
    }
}

/**
 * The events of the stream this one replaced, same cluster, another namespace: dimmed and inert until the first events
 * of the new namespace replace them; screen readers hear only that the new namespace is loading.
 */
@Composable
internal fun StaleEvents(previous: EventsScreenState, table: Boolean, horizontal: Dp, description: String) {
    StaleContent(stale = true, description = description, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Rows(previous, onIntent = {}, rememberLazyListState(), table, horizontal, tag = EVENTS_STALE_TAG)
        }
    }
}

private fun widthOf(index: Int, widths: FloatArray): Float = widths[index % widths.size]

private const val SKELETON_ROWS = 14
private val REASON_WIDTHS = floatArrayOf(0.32f, 0.24f, 0.4f, 0.28f, 0.36f)
private val OBJECT_WIDTHS = floatArrayOf(0.5f, 0.62f, 0.44f, 0.58f, 0.38f, 0.66f)
private val MESSAGE_WIDTHS = floatArrayOf(0.86f, 0.72f, 0.92f, 0.64f, 0.8f)
