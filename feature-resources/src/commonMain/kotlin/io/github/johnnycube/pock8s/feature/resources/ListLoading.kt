package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.activity_checking_access
import io.github.johnnycube.pock8s.feature.resources.generated.activity_loading
import io.github.johnnycube.pock8s.feature.resources.generated.activity_reconnecting
import io.github.johnnycube.pock8s.feature.resources.generated.activity_reconnecting_unnamed
import io.github.johnnycube.pock8s.feature.resources.generated.scope_all
import io.github.johnnycube.pock8s.feature.resources.generated.scope_cluster
import io.github.johnnycube.pock8s.ui.activity.Skeleton
import io.github.johnnycube.pock8s.ui.activity.SkeletonBlock
import io.github.johnnycube.pock8s.ui.activity.SkeletonLine
import io.github.johnnycube.pock8s.ui.activity.StaleContent
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val LIST_SKELETON_TAG = "list-skeleton"
internal const val LIST_STALE_TAG = "list-stale"

/** What screen readers hear about the list's activity: "Loading pods in shop", "Reconnecting to lab". */
@Composable
internal fun activityDescription(state: ResourceListState, activity: ListActivity?): String? = when (activity) {
    ListActivity.LOADING -> stringResource(Res.string.activity_loading, state.kindLabel, scopeLabel(state.scope))
    ListActivity.RECONNECTING ->
        if (state.cluster.isBlank()) {
            stringResource(Res.string.activity_reconnecting_unnamed)
        } else {
            stringResource(Res.string.activity_reconnecting, state.cluster)
        }
    null -> null
}

@Composable
internal fun checkingAccessDescription(): String = stringResource(Res.string.activity_checking_access)

/**
 * Placeholder rows in the geometry of the real ones: two-line rows of 56dp on phones, the table's 48dp header and 48dp
 * rows on wide windows. The rows that arrive take exactly their places. Static, and shown only after the activity delay
 * together with the bar, so a fast list goes from blank straight to rows.
 *
 * The table's columns come from the server with the first rows, so the placeholders use the columns of pods, the kind
 * opened most: for pods the rows land exactly, for other kinds the columns shift once.
 */
@Composable
internal fun ListSkeleton(table: Boolean, description: String, modifier: Modifier = Modifier) {
    Skeleton(description, modifier.fillMaxSize().clipToBounds()) {
        // Laid out at full height and clipped by the pane, so the last rows are cut, not squeezed.
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).align(Alignment.TopStart)) {
            if (table) {
                Box(Modifier.fillMaxWidth().height(TableHeaderHeight))
                HorizontalDivider(color = Pock8sTheme.colors.line)
                repeat(SKELETON_ROWS) { TableSkeletonRow(it) }
            } else {
                repeat(SKELETON_ROWS) { TwoLineSkeletonRow(it) }
            }
        }
    }
}

/** A phone's row ([ListRow]) without data: glyph, the name in mono, the status line in small text. */
@Composable
private fun TwoLineSkeletonRow(index: Int) {
    Row(Modifier.fillMaxWidth().heightIn(min = TwoLineRowHeight), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(12.dp))
        SkeletonBlock(CircleShape, Modifier.size(16.dp.scaledLikeText()))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(end = 8.dp, top = RowTextPadding, bottom = RowTextPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkeletonLine(Pock8sTheme.type.mono, Modifier.fillMaxWidth(widthOf(index, NAME_WIDTHS)))
            }
            SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.fillMaxWidth(widthOf(index, DETAIL_WIDTHS)))
            // At a large font size the columns stand under the status.
            if (largeFont()) SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.fillMaxWidth(widthOf(index, NAME_WIDTHS)))
        }
    }
}

/** A table's row ([ListRow]) without data: the status cell, then the name and the value cells of pods at the table's weights. */
@Composable
private fun TableSkeletonRow(index: Int) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = TableRowHeight).padding(end = InfoZoneWidth + 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(12.dp))
        Row(Modifier.weight(1.6f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SkeletonBlock(CircleShape, Modifier.size(16.dp.scaledLikeText()))
            Spacer(Modifier.width(6.dp))
            SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.width(56.dp))
        }
        Box(Modifier.weight(2.4f).padding(horizontal = 6.dp)) {
            SkeletonLine(Pock8sTheme.type.mono, Modifier.fillMaxWidth(widthOf(index, NAME_WIDTHS)))
        }
        POD_VALUE_COLUMNS.forEachIndexed { column, numeric ->
            Box(
                Modifier.weight(if (numeric) 0.8f else 1.2f).padding(horizontal = 6.dp),
                contentAlignment = if (numeric) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                val width = if (numeric) Modifier.width(16.dp) else Modifier.fillMaxWidth(widthOf(index + column, DETAIL_WIDTHS) + 0.2f)
                SkeletonLine(MaterialTheme.typography.bodyMedium, width)
            }
        }
    }
}

/** Ready, Status, Restarts, Age, Node: true for a numeric column, which the table aligns to the end. */
private val POD_VALUE_COLUMNS = listOf(false, false, true, false, false)

/**
 * The rows of the list this one replaced, same cluster and kind, another namespace: they keep the page in place while
 * the new namespace syncs, dimmed and inert, and screen readers hear only that the new one is loading.
 */
@Composable
internal fun StaleRows(previous: ResourceListState, presentation: Presentation, description: String) {
    val callbacks = remember { RowCallbacks(onBody = {}, onInfo = {}, onActions = {}) }
    StaleContent(stale = true, description = description, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Rows(previous, onIntent = {}, presentation, selection = null, callbacks, rememberLazyListState(), tag = LIST_STALE_TAG)
        }
    }
}

@Composable
internal fun scopeLabel(scope: NamespaceScope): String = when (scope) {
    NamespaceScope.All -> stringResource(Res.string.scope_all)
    NamespaceScope.ClusterWide -> stringResource(Res.string.scope_cluster)
    is NamespaceScope.Named -> scope.name
}

private fun widthOf(index: Int, widths: FloatArray): Float = widths[index % widths.size]

/** Enough rows to fill a tall tablet pane; the column clips the rest. */
private const val SKELETON_ROWS = 18

/** Varied, so a column of placeholders does not read as a column of equal names. */
private val NAME_WIDTHS = floatArrayOf(0.62f, 0.44f, 0.71f, 0.53f, 0.66f, 0.38f, 0.58f)
private val DETAIL_WIDTHS = floatArrayOf(0.34f, 0.46f, 0.28f, 0.4f, 0.3f)
