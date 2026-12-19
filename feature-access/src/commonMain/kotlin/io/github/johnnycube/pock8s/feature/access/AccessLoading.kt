package io.github.johnnycube.pock8s.feature.access

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.activity.Skeleton
import io.github.johnnycube.pock8s.ui.activity.SkeletonLine
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

internal const val ACCESS_SKELETON_TAG = "access-skeleton"

/**
 * Placeholders in the geometry of what arrives (spec, "Loading and waiting"): the identity block, then the 56dp
 * two-line rows, or on expanded windows the real column header and 48dp rows. Static; shown after the activity delay,
 * together with the bar.
 */
@Composable
internal fun AccessSkeleton(table: Boolean, horizontal: Dp, description: String) {
    Skeleton(description, Modifier.fillMaxSize().clipToBounds().testTag(ACCESS_SKELETON_TAG)) {
        // Laid out at full height and clipped by the pane, so the last rows are cut, not squeezed.
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                SkeletonLine(MaterialTheme.typography.labelMedium, Modifier.fillMaxWidth(LABEL_WIDTH))
                SkeletonLine(Pock8sTheme.type.mono, Modifier.fillMaxWidth(USER_WIDTH))
            }
            HorizontalDivider(color = Pock8sTheme.colors.line)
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
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = horizontal, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        SkeletonLine(Pock8sTheme.type.mono, Modifier.fillMaxWidth(widthOf(index, RESOURCE_WIDTHS)))
        SkeletonLine(Pock8sTheme.type.monoSmall, Modifier.fillMaxWidth(widthOf(index, VERB_WIDTHS)))
    }
}

@Composable
private fun TableSkeletonRow(index: Int, horizontal: Dp) {
    val style = Pock8sTheme.type.mono
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = horizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(RESOURCE_WEIGHT)) { SkeletonLine(style, Modifier.fillMaxWidth(widthOf(index, RESOURCE_WIDTHS))) }
        Box(Modifier.weight(URL_WEIGHT))
        Box(Modifier.weight(NAME_WEIGHT))
        Box(Modifier.weight(VERB_WEIGHT)) { SkeletonLine(style, Modifier.fillMaxWidth(widthOf(index, VERB_WIDTHS))) }
    }
}

private fun widthOf(index: Int, widths: FloatArray): Float = widths[index % widths.size]

private const val SKELETON_ROWS = 16
private const val LABEL_WIDTH = 0.22f
private const val USER_WIDTH = 0.6f
private val RESOURCE_WIDTHS = floatArrayOf(0.42f, 0.3f, 0.56f, 0.36f, 0.48f, 0.26f)
private val VERB_WIDTHS = floatArrayOf(0.34f, 0.5f, 0.28f, 0.44f, 0.38f)
