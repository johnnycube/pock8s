package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.events_loading
import io.github.johnnycube.pock8s.feature.detail.generated.loading
import io.github.johnnycube.pock8s.feature.detail.generated.reconnecting
import io.github.johnnycube.pock8s.feature.detail.generated.reconnecting_unnamed
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_loading
import io.github.johnnycube.pock8s.ui.activity.Skeleton
import io.github.johnnycube.pock8s.ui.activity.SkeletonBlock
import io.github.johnnycube.pock8s.ui.activity.SkeletonLine
import io.github.johnnycube.pock8s.ui.activity.skeletonColor
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val DETAIL_SKELETON_TAG = "detail-skeleton"

/** What screen readers hear: "Loading pod/api-7d9f8", "Reconnecting to lab", "Loading the YAML of pod/api-7d9f8". */
@Composable
internal fun activityDescription(state: DetailState, activity: DetailActivity?): String? = when (activity) {
    DetailActivity.LOADING -> stringResource(Res.string.loading, state.ref.label)
    DetailActivity.RECONNECTING -> state.cluster?.let { stringResource(Res.string.reconnecting, it) }
        ?: stringResource(Res.string.reconnecting_unnamed)
    DetailActivity.LOADING_EVENTS -> stringResource(Res.string.events_loading, state.ref.label)
    DetailActivity.LOADING_YAML -> stringResource(Res.string.yaml_loading, state.ref.label)
    null -> null
}

/**
 * The overview before the object arrived, in its geometry: the actions row, then metadata, conditions and the field
 * trees in the same paddings, line heights and columns as the real overview, so the first data fills in without a jump.
 */
@Composable
internal fun OverviewSkeleton(layout: LayoutClass, description: String) {
    val horizontal = if (layout == LayoutClass.COMPACT) 16.dp else 24.dp
    Skeleton(description, Modifier.fillMaxSize().clipToBounds().testTag(DETAIL_SKELETON_TAG)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (layout != LayoutClass.COMPACT && maxWidth >= TWO_COLUMNS) {
                Row(Modifier.fillMaxSize()) {
                    SkeletonColumn(Modifier.weight(0.45f), horizontal) { SummarySkeleton() }
                    VerticalDivider(color = Pock8sTheme.colors.line)
                    SkeletonColumn(Modifier.weight(0.55f), horizontal) { TreeSkeleton(lines = 16) }
                }
            } else {
                SkeletonColumn(Modifier.fillMaxWidth(), horizontal) {
                    SummarySkeleton()
                    TreeSkeleton(lines = 10)
                }
            }
        }
    }
}

@Composable
private fun SkeletonColumn(modifier: Modifier, horizontal: Dp, content: @Composable ColumnScope.() -> Unit) {
    // Laid out at full height and clipped by the pane, so the last lines are cut, not squeezed.
    Column(
        modifier.fillMaxHeight().wrapContentHeight(Alignment.Top, unbounded = true).padding(horizontal = horizontal, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

/** Read and write actions, metadata and conditions, as `Overview` lays them out. */
@Composable
private fun ColumnScope.SummarySkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SkeletonBlock(RoundedCornerShape(20.dp), Modifier.size(80.dp, 40.dp))
            SkeletonBlock(RoundedCornerShape(20.dp), Modifier.size(120.dp, 40.dp))
        }
        // The write actions: most kinds have a row of them under the read actions.
        Row(Modifier.height(48.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(64.dp, 52.dp, 40.dp, 56.dp).forEach { width ->
                SkeletonLine(MaterialTheme.typography.labelLarge, Modifier.padding(horizontal = 12.dp).width(width))
            }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp), color = Pock8sTheme.colors.line)
    }
    SectionSkeleton()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(0.5f, 0.7f, 0.85f, 0.4f, 0.3f).forEach { value ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(0.45f)) { SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.fillMaxWidth(0.6f)) }
                Row(Modifier.weight(0.55f)) { SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.fillMaxWidth(value)) }
            }
        }
    }
    SectionSkeleton()
    repeat(2) { index ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SkeletonBlock(CircleShape, Modifier.size(16.dp))
            SkeletonLine(MaterialTheme.typography.bodyMedium, Modifier.fillMaxWidth(if (index == 0) 0.55f else 0.4f))
        }
    }
}

/** Indented lines of a field tree in the small mono face. */
@Composable
private fun ColumnScope.TreeSkeleton(lines: Int) {
    SectionSkeleton()
    repeat(lines) { index ->
        val depth = TREE_DEPTHS[index % TREE_DEPTHS.size]
        Row(Modifier.fillMaxWidth().padding(start = (depth * 16).dp, top = 2.dp, bottom = 2.dp)) {
            SkeletonLine(Pock8sTheme.type.monoSmall, Modifier.fillMaxWidth(TREE_WIDTHS[index % TREE_WIDTHS.size]))
        }
    }
}

@Composable
private fun SectionSkeleton() {
    SkeletonLine(MaterialTheme.typography.titleSmall, Modifier.padding(top = 16.dp, bottom = 4.dp).width(96.dp))
}

/** The Events tab before its first sync: rows in the geometry of `EventGroupRow`. */
@Composable
internal fun EventsTabSkeleton(description: String) {
    Skeleton(description, Modifier.fillMaxSize().clipToBounds()) {
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).padding(vertical = 8.dp)) {
            repeat(8) { index ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SkeletonBlock(CircleShape, Modifier.size(16.dp))
                    Column(Modifier.weight(1f)) {
                        SkeletonLine(MaterialTheme.typography.bodyMedium, Modifier.fillMaxWidth(TREE_WIDTHS[index % TREE_WIDTHS.size]))
                        SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.fillMaxWidth(0.8f))
                    }
                }
            }
        }
    }
}

/** The YAML viewer before the request answered: its search field, its tool row, then numbered lines. */
@Composable
internal fun YamlSkeleton(description: String) {
    Skeleton(description, Modifier.fillMaxSize().clipToBounds()) {
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)) {
            // The search field's outline, empty: the field itself comes with the document.
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .height(56.dp)
                    .border(1.dp, skeletonColor, RoundedCornerShape(4.dp)),
            )
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                SkeletonLine(MaterialTheme.typography.bodySmall, Modifier.width(64.dp))
            }
            HorizontalDivider(color = Pock8sTheme.colors.line)
            Spacer(Modifier.height(4.dp))
            repeat(24) { index ->
                val depth = TREE_DEPTHS[index % TREE_DEPTHS.size]
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    SkeletonLine(Pock8sTheme.type.monoSmall, Modifier.width(20.dp))
                    Spacer(Modifier.width((16 + depth * 16).dp))
                    SkeletonLine(Pock8sTheme.type.monoSmall, Modifier.fillMaxWidth(TREE_WIDTHS[index % TREE_WIDTHS.size]))
                }
            }
        }
    }
}

private val TWO_COLUMNS = 840.dp
private val TREE_DEPTHS = intArrayOf(0, 1, 1, 2, 2, 1, 2, 3, 3, 1)
private val TREE_WIDTHS = floatArrayOf(0.42f, 0.56f, 0.34f, 0.62f, 0.48f, 0.3f, 0.52f)
