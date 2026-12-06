package io.github.johnnycube.pock8s.ui.failure

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.failure_action_log_in
import io.github.johnnycube.pock8s.ui.resources.failure_action_retry
import io.github.johnnycube.pock8s.ui.resources.failure_action_review_server
import org.jetbrains.compose.resources.stringResource

/**
 * The button under a failure: the screen that resolves it when only the user can ([KubeFailure.resolution]), because a
 * retry would fail the same way, else a retry. The same words on every screen.
 */
@Composable
fun FailureAction(failure: KubeFailure, onRetry: () -> Unit, onResolve: () -> Unit, modifier: Modifier = Modifier) {
    when (failure.resolution) {
        FailureResolution.LOGIN -> OutlinedButton(onClick = onResolve, modifier = modifier) {
            Text(stringResource(Res.string.failure_action_log_in))
        }
        FailureResolution.SERVER_TRUST -> OutlinedButton(onClick = onResolve, modifier = modifier) {
            Text(stringResource(Res.string.failure_action_review_server))
        }
        null -> OutlinedButton(onClick = onRetry, modifier = modifier) { Text(stringResource(Res.string.failure_action_retry)) }
    }
}
