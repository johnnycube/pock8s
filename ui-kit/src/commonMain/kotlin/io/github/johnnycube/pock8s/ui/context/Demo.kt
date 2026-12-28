package io.github.johnnycube.pock8s.ui.context

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.context_demo
import io.github.johnnycube.pock8s.ui.resources.demo_not_added
import io.github.johnnycube.pock8s.ui.resources.demo_try
import io.github.johnnycube.pock8s.ui.resources.demo_try_hint
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** Test tags of [TryDemo], the same on every screen that offers it. */
object DemoTags {
    const val TRY = "demo-try"
    const val HINT = "demo-try-hint"
    const val NOT_ADDED = "demo-not-added"
}

/** The word of [DemoMark], for a row that says its words itself. */
@Composable
fun demoWord(): String = stringResource(Res.string.context_demo)

/**
 * The word Demo in an outline, beside the code or the name of the demo cluster: a word, so nobody has to know a colour or a sign.
 * [autoSize] makes it smaller where a place keeps its width, as the rail does.
 */
@Composable
fun DemoMark(modifier: Modifier = Modifier, autoSize: TextAutoSize? = null) {
    val colors = Pock8sTheme.colors
    Text(
        demoWord(),
        style = MaterialTheme.typography.labelSmall,
        color = colors.text,
        maxLines = 1,
        softWrap = false,
        autoSize = autoSize,
        modifier = modifier.border(1.dp, colors.outline, RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/**
 * The way to the demo cluster, on the screens a user without a cluster comes to and only while the demo is not there. Never the
 * main action of its screen. [explained] says above it what the demo is, for a screen that has no sentence of its own about it;
 * [failed] says under it that the demo could not be added.
 */
@Composable
fun TryDemo(
    failed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    explained: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Before the button, so a screen reader says what the demo is before it offers it.
        if (explained) {
            Text(
                stringResource(Res.string.demo_try_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
                modifier = Modifier.testTag(DemoTags.HINT),
            )
        }
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).focusReturnsHere(DemoTags.TRY).testTag(DemoTags.TRY),
        ) { Text(stringResource(Res.string.demo_try)) }
        if (failed) {
            Text(
                stringResource(Res.string.demo_not_added),
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.text,
                modifier = Modifier.testTag(DemoTags.NOT_ADDED).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
