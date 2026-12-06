package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.logs.generated.Res
import io.github.johnnycube.pock8s.feature.logs.generated.loading
import io.github.johnnycube.pock8s.feature.logs.generated.reconnecting
import io.github.johnnycube.pock8s.ui.activity.Skeleton
import io.github.johnnycube.pock8s.ui.activity.SkeletonLine
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val LOGS_SKELETON_TAG = "logs-skeleton"

private const val SKELETON_LINES = 32

/** Widths of the placeholder lines, varied so they read as text of a log rather than a table. */
private val LINE_WIDTHS = listOf(0.92f, 0.64f, 0.78f, 0.45f, 0.86f, 0.71f, 0.58f, 0.95f, 0.38f, 0.82f)

/** What screen readers hear: "Opening the log of deploy/web", "Reconnecting to the log of pod/api-1". */
@Composable
internal fun activityDescription(state: LogsScreenState, activity: LogsActivity?): String? = when (activity) {
    LogsActivity.LOADING -> stringResource(Res.string.loading, state.target.describe())
    LogsActivity.RECONNECTING -> stringResource(Res.string.reconnecting, state.target.describe())
    null -> null
}

/**
 * Placeholder lines in the geometry of the real ones: the monospace line with its vertical padding, and the column of
 * source tags when the target has several sources. Static; shown after the activity delay, together with the bar.
 */
@Composable
internal fun LogsSkeleton(tags: Boolean, horizontal: Dp, description: String) {
    val style = Pock8sTheme.type.monoSmall
    Skeleton(description, Modifier.fillMaxSize().clipToBounds().testTag(LOGS_SKELETON_TAG)) {
        // Laid out at full height and clipped by the pane, so the last lines are cut, not squeezed.
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)) {
            repeat(SKELETON_LINES) { index ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (tags) SkeletonLine(style, Modifier.width(24.dp))
                    SkeletonLine(style, Modifier.fillMaxWidth(LINE_WIDTHS[index % LINE_WIDTHS.size]))
                }
            }
        }
    }
}
