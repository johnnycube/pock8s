package io.github.johnnycube.pock8s.app.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.johnnycube.pock8s.R
import io.github.johnnycube.pock8s.app.security.rejectObscuredTouches
import io.github.johnnycube.pock8s.domain.model.KubeFailure

/**
 * Shows [content] only while unlocked. While locked not even the composition of [content] exists, so nothing of a
 * cluster is drawn before unlock (security review, App lock 1), and a lock removes it at once.
 */
@Composable
fun LockGate(
    state: LockState,
    softwareKeys: Boolean,
    onUnlock: () -> Unit,
    onResume: () -> Unit,
    onResetVault: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (state == LockState.Unlocked) {
        content()
    } else {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { onResume() }
        LockScreen(state, softwareKeys, onUnlock, onResetVault)
    }
}

/**
 * Deliberately plain: the shell engineer owns the look. Window protection comes from `SecureWindowPolicy`.
 * [softwareKeys] warns that the vault key is not in secure hardware, which only a debug build accepts (emulator).
 */
@Composable
fun LockScreen(state: LockState, softwareKeys: Boolean, onUnlock: () -> Unit, onResetVault: () -> Unit) {
    var obscured by remember { mutableStateOf(false) }
    val failure = (state as? LockState.Locked)?.failure
    Box(Modifier.fillMaxSize().testTag(LOCK_SCREEN_TAG), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.headlineSmall)
            when {
                state == LockState.Unlocking -> Text(stringResource(R.string.lock_unlocking))
                failure == KubeFailure.VaultKeyInvalidated -> {
                    Text(stringResource(R.string.lock_invalidated), textAlign = TextAlign.Center)
                    OutlinedButton(onClick = onResetVault, modifier = Modifier.rejectObscuredTouches { obscured = true }) {
                        Text(stringResource(R.string.lock_reset_vault))
                    }
                }
                failure == KubeFailure.AuthenticationCancelled -> Text(stringResource(R.string.lock_cancelled))
                failure is KubeFailure.Unexpected -> {
                    Text(stringResource(R.string.lock_failed, failure.message), textAlign = TextAlign.Center)
                }
            }
            if (softwareKeys) {
                Text(stringResource(R.string.lock_software_keys), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            if (obscured) Text(stringResource(R.string.lock_obscured), color = MaterialTheme.colorScheme.error)
            Button(
                onClick = onUnlock,
                enabled = state != LockState.Unlocking,
                modifier = Modifier.rejectObscuredTouches { obscured = true },
            ) {
                Text(stringResource(R.string.lock_unlock))
            }
        }
    }
}

const val LOCK_SCREEN_TAG: String = "lock-screen"
