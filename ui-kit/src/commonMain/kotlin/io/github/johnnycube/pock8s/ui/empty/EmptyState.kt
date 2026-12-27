package io.github.johnnycube.pock8s.ui.empty

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

object EmptyStateTags {
    /** The icon, title and sentence: one stop for a screen reader. */
    const val TEXT = "empty-state-text"
}

/**
 * What stands where a list or a pane has nothing to show: an icon, a short title and one sentence that says why it is
 * empty and what to do, and at most one [action] that helps, such as **Clear filters** or **Clear the filter**. Never
 * dummy content, and never in place of a failure or a forbidden list, which keep their own blocks.
 *
 * The shape is poctos's `EmptyState`, kept the same in both apps: centred, at most 400 dp wide, the icon 40 dp at the
 * normal font size and in the muted ink, the title in `titleMedium`, the sentence in `bodyMedium` and the muted ink (5.7:1 on the light canvas,
 * 6.9:1 on the dark one, 8.3:1 on true black). The icon says nothing a screen reader needs; the title and the sentence
 * are one stop and a heading, so TalkBack reads both together and a heading swipe finds the empty state. The action is
 * a stop of its own. [announced] makes that stop a polite live region, for a state that comes as the answer to what the
 * user did (an apply's unknown outcome); only for the app's own words, never a cluster's. [textModifier] is that stop's, for
 * one that is a step of its screen (`stepTitle`).
 */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    announced: Boolean = false,
    textModifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = Pock8sTheme.colors
    Column(
        modifier.widthIn(max = EmptyStateMaxWidth).padding(horizontal = EmptyStateInset, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            textModifier.semantics(mergeDescendants = true) {
                heading()
                if (announced) liveRegion = LiveRegionMode.Polite
            }.testTag(EmptyStateTags.TEXT),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.padding(bottom = 4.dp).size(40.dp.scaledLikeText()),
            )
            Text(
                title,
                Modifier.spokenAs(UntrustedString.of(title).visibleText),
                style = MaterialTheme.typography.titleMedium,
                color = colors.text,
                textAlign = TextAlign.Center,
            )
            // A heading, so the full stop of the screen reader follows the body's.
            Text(
                body,
                Modifier.spokenInRow(body),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
            )
        }
        action?.invoke()
    }
}

/**
 * An [EmptyState] that takes a whole pane: centred in it while it fits, scrolled when it does not (twice the font size
 * on a phone in landscape). The scrolling also lets a pull to refresh around it start. [announced] is passed on.
 */
@Composable
fun EmptyPane(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    announced: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            EmptyState(icon, title, body, announced = announced, action = action)
        }
    }
}

/** Wide enough for the sentence to read in two or three lines, narrow enough that it never runs across a tablet. */
val EmptyStateMaxWidth = 400.dp

/** The sibling contract's screen inset, poctos's `Dimensions.ScreenInset`, so the two empty states line up. */
private val EmptyStateInset = 20.dp
