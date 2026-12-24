package io.github.johnnycube.pock8s.ui.failure

import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.ui.activity.ButtonProgress
import io.github.johnnycube.pock8s.ui.activity.keptWhileBusy
import io.github.johnnycube.pock8s.ui.activity.outlineKeptWhileBusy
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.failure_action_add_credential
import io.github.johnnycube.pock8s.ui.resources.failure_action_confirm_identity
import io.github.johnnycube.pock8s.ui.resources.failure_action_grant_access
import io.github.johnnycube.pock8s.ui.resources.failure_action_log_in
import io.github.johnnycube.pock8s.ui.resources.failure_action_open_settings
import io.github.johnnycube.pock8s.ui.resources.failure_action_retry
import io.github.johnnycube.pock8s.ui.resources.failure_action_review_server
import org.jetbrains.compose.resources.stringResource

/**
 * The button under a failure: the screen that resolves it when only the user can ([KubeFailure.resolution]), because a
 * retry would fail the same way, else a retry. The same words on every screen.
 *
 * Only the retry waits in place: while it runs ([retrying], from `rememberRetryHold`) it keeps its size and shows its
 * progress inside (spec, "Loading and waiting"). "Log in", "Review server", "Confirm it is you" and "Add credential" open another screen and need no progress.
 * "Grant access" shows the system dialog in place, or "Open settings" once Android no longer shows it; the screen
 * reconnects by itself afterwards (`RequestLocalNetworkAccess`).
 */
@Composable
fun FailureAction(
    failure: KubeFailure,
    onRetry: () -> Unit,
    onResolve: () -> Unit,
    modifier: Modifier = Modifier,
    retrying: Boolean = false,
) {
    // A verb the server does not offer gets the same answer every time: no button that could never change anything.
    if (failure is KubeFailure.NotAllowed) return
    when (failure.resolution) {
        FailureResolution.LOGIN -> OutlinedButton(onClick = onResolve, modifier = modifier) {
            Text(stringResource(Res.string.failure_action_log_in))
        }
        FailureResolution.SERVER_TRUST -> OutlinedButton(onClick = onResolve, modifier = modifier) {
            Text(stringResource(Res.string.failure_action_review_server))
        }
        FailureResolution.CONFIRM_IDENTITY -> OutlinedButton(onClick = onResolve, modifier = modifier) {
            Text(stringResource(Res.string.failure_action_confirm_identity))
        }
        FailureResolution.ADD_CREDENTIAL -> OutlinedButton(onClick = onResolve, modifier = modifier) {
            Text(stringResource(Res.string.failure_action_add_credential))
        }
        // The one filled button: the explanation above it is the rationale, the tap shows the system dialog.
        FailureResolution.LOCAL_NETWORK -> Button(onClick = onResolve, modifier = modifier) {
            val blocked = (failure as? KubeFailure.LocalNetworkDenied)?.permission == LocalNetworkPermission.DENIED_PERMANENTLY
            Text(stringResource(if (blocked) Res.string.failure_action_open_settings else Res.string.failure_action_grant_access))
        }
        null -> OutlinedButton(
            // Enabled while it retries, so a focus on it is kept; a tap then does nothing.
            onClick = { if (!retrying) onRetry() },
            modifier = modifier,
            colors = ButtonDefaults.outlinedButtonColors().keptWhileBusy(retrying),
            border = outlineKeptWhileBusy(enabled = true, busy = retrying),
        ) { ButtonProgress(retrying) { Text(stringResource(Res.string.failure_action_retry)) } }
    }
}
