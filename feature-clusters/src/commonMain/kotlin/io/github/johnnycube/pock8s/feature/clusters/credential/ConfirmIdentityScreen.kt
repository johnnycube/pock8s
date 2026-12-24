package io.github.johnnycube.pock8s.feature.clusters.credential

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterPage
import io.github.johnnycube.pock8s.feature.clusters.common.Columns
import io.github.johnnycube.pock8s.feature.clusters.common.NoticeCard
import io.github.johnnycube.pock8s.feature.clusters.common.NoticeTone
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.cluster_gone
import io.github.johnnycube.pock8s.feature.clusters.resources.confirm_action
import io.github.johnnycube.pock8s.feature.clusters.resources.confirm_body
import io.github.johnnycube.pock8s.feature.clusters.resources.confirm_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.confirm_title
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

object ConfirmTags {
    const val CONFIRM = "confirm-identity"
}

/** Under the phone's prompt: which cluster it is for, why, and the button that asks again. */
@Composable
fun ConfirmIdentityScreen(state: ConfirmIdentityState, onIntent: (ConfirmIdentityIntent) -> Unit, modifier: Modifier = Modifier) {
    ClusterPage(stringResource(Res.string.confirm_title), onBack = { onIntent(ConfirmIdentityIntent.Back) }, modifier = modifier) {
        val cluster = state.cluster
        if (!state.loaded) return@ClusterPage
        if (cluster == null) {
            Text(stringResource(Res.string.cluster_gone))
            return@ClusterPage
        }
        Columns(
            first = { ClusterHead(cluster) },
            second = {
                Section(title = null) {
                    Text(stringResource(Res.string.confirm_body), style = MaterialTheme.typography.bodyLarge)
                    state.failure?.let { NoticeCard(failureText(it), NoticeTone.WARNING) }
                    PrimaryButton(
                        stringResource(Res.string.confirm_action),
                        onClick = { onIntent(ConfirmIdentityIntent.Confirm) },
                        busy = state.busy,
                        modifier = Modifier.testTag(ConfirmTags.CONFIRM),
                    )
                    Text(
                        stringResource(Res.string.confirm_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Pock8sTheme.colors.textMuted,
                    )
                }
            },
        )
    }
}
