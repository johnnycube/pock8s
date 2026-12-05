package io.github.johnnycube.pock8s.feature.shell.lock

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.lock_body
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_cancelled
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_invalidated
import io.github.johnnycube.pock8s.feature.shell.resources.lock_title
import io.github.johnnycube.pock8s.feature.shell.resources.lock_unlock
import io.github.johnnycube.pock8s.feature.shell.resources.lock_unlocking
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** Why the last unlock did not open the vault. Each has its own message, because each needs a different next step. */
enum class LockFailure { CANCELLED, KEY_INVALIDATED, FAILED }

@Immutable
data class LockState(val unlocking: Boolean = false, val failure: LockFailure? = null)

sealed interface LockIntent {
    data object Unlock : LockIntent
}

object LockTags {
    const val UNLOCK = "lock-unlock"
}

/**
 * The app lock screen (M2-2), stateless. It shows nothing that came from a cluster: no names, no codes, no
 * environment colour, so a locked phone on a desk gives nothing away. The mechanism (when to lock, the biometric
 * prompt, the vault) belongs to the vault work; this is only the look and the one intent.
 */
@Composable
fun LockScreen(state: LockState, onIntent: (LockIntent) -> Unit, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    Box(modifier.fillMaxSize().background(colors.canvas).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 400.dp).fillMaxWidth().padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Surface(shape = CircleShape, color = colors.raised, border = BorderStroke(1.dp, colors.line), modifier = Modifier.size(64.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Pock8sIcons.Lock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(30.dp))
                }
            }
            Text(
                stringResource(Res.string.lock_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(Res.string.lock_body), style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
            state.failure?.let { failure ->
                Text(
                    stringResource(
                        when (failure) {
                            LockFailure.CANCELLED -> Res.string.lock_failed_cancelled
                            LockFailure.KEY_INVALIDATED -> Res.string.lock_failed_invalidated
                            LockFailure.FAILED -> Res.string.lock_failed
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failure == LockFailure.CANCELLED) colors.text else colors.status(HealthState.FAILED),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Button(
                onClick = { onIntent(LockIntent.Unlock) },
                enabled = !state.unlocking,
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                modifier = Modifier.fillMaxWidth().heightIn(min = Dimensions.MinTouchTarget + 4.dp).testTag(LockTags.UNLOCK),
            ) {
                if (state.unlocking) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.textMuted)
                    Text(stringResource(Res.string.lock_unlocking), modifier = Modifier.padding(start = 10.dp))
                } else {
                    Icon(Pock8sIcons.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(Res.string.lock_unlock), modifier = Modifier.padding(start = 10.dp))
                }
            }
        }
    }
}
