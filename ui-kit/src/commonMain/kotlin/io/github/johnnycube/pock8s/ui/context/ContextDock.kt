package io.github.johnnycube.pock8s.ui.context

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.chips.CommandButton
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.environment.EnvironmentBand
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.context_activity
import io.github.johnnycube.pock8s.ui.resources.context_command
import io.github.johnnycube.pock8s.ui.resources.context_home
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The context dock of compact and medium windows (spec, "Context dock"): Home, cluster, kind, namespace, activity and
 * the command button, at the bottom where the thumb is, with the environment band along its top edge. Kind comes before
 * namespace so the dock reads like the `:` command and k9s (`:deploy shop`). It keeps this place and shape on every
 * screen, so each switch is two taps from anywhere.
 */
@Composable
fun ContextDock(state: ContextBarState, actions: ContextBarActions, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    Surface(color = colors.raised, contentColor = colors.text, modifier = modifier.fillMaxWidth().semantics { isTraversalGroup = true }) {
        Column(Modifier.navigationBarsPadding()) {
            val cluster = state.cluster
            if (cluster != null) {
                EnvironmentBand(cluster.environment, Modifier.fillMaxWidth().height(Dimensions.EnvironmentBand))
            } else {
                Box(Modifier.fillMaxWidth().height(Dimensions.EnvironmentBand))
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(Dimensions.DockHeight).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconAction(Pock8sIcons.Home, stringResource(Res.string.context_home), actions.onHome, Modifier.testTag(ContextTags.HOME))
                ClusterChip(cluster, state, actions, Modifier.testTag(ContextTags.CLUSTER))
                // The namespace takes the flexible width and shrinks first, with a middle ellipsis; the command button stays
                // at the end, where the thumb expects it.
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (cluster != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            KindChip(state, actions, Modifier.testTag(ContextTags.KIND))
                            NamespaceChip(state, actions, Modifier.weight(1f, fill = false).testTag(ContextTags.NAMESPACE), compact = true)
                        }
                    }
                }
                if (state.activityCount > 0) ActivityButton(state.activityCount, actions.onActivity)
                CommandButton(stringResource(Res.string.context_command), actions.onCommand, Modifier.testTag(ContextTags.COMMAND))
            }
        }
    }
}

@Composable
internal fun ActivityButton(count: Int, onClick: () -> Unit) {
    BadgedBox(badge = {
        Badge(containerColor = Pock8sTheme.colors.text, contentColor = Pock8sTheme.colors.canvas) { Text(count.toString()) }
    }) {
        IconAction(Pock8sIcons.Activity, pluralStringResource(Res.plurals.context_activity, count, count), onClick)
    }
}
