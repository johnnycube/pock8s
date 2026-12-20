package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_open_window
import io.github.johnnycube.pock8s.ui.resources.guard_read_only_body
import io.github.johnnycube.pock8s.ui.resources.guard_read_only_title
import io.github.johnnycube.pock8s.ui.resources.guard_sends_in
import io.github.johnnycube.pock8s.ui.resources.guard_snackbar_cancel
import io.github.johnnycube.pock8s.ui.resources.guard_snackbar_undo
import io.github.johnnycube.pock8s.ui.resources.guard_unknown_check
import io.github.johnnycube.pock8s.ui.resources.guard_unknown_dismiss
import io.github.johnnycube.pock8s.ui.resources.guard_unknown_outcome
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil
import kotlin.time.Duration

/**
 * The snackbar every delete waits in (spec, "Production guard rails"): [message] names what goes, the countdown says
 * when, and Cancel stops it. The message names the cluster's objects, so it is drawn as untrusted text. Nothing is sent while it shows; `WriteGate` holds the request for the plan's cancel delay
 * and cancelling its flow sends nothing. The cluster's code is in the message, so a snackbar that outlives a cluster
 * switch still says where it acts.
 */
@Composable
fun DelayedWriteSnackbar(
    message: String,
    environment: Environment,
    clusterCode: String,
    remaining: Duration,
    total: Duration,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val seconds = ceil(remaining.inWholeMilliseconds / 1000.0).toInt().coerceAtLeast(0)
    // A screen reader hears the start and the last three seconds, not every tick: five announcements in five seconds
    // talk over the Cancel button the user is looking for.
    val spoken = if (seconds > ANNOUNCED_FROM) ceil(total.inWholeMilliseconds / 1000.0).toInt() else seconds
    val spokenText = stringResource(Res.string.guard_sends_in, spoken)
    SnackbarFrame(modifier) {
        // Code and message above, countdown and Cancel below: at twice the font size a row of all four leaves the
        // message a column of syllables.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            EnvironmentSwatch(environment)
            Text(clusterCode, style = Pock8sTheme.type.code)
            WholeUntrustedText(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.guard_sends_in, seconds),
                style = MaterialTheme.typography.labelMedium,
                color = Pock8sTheme.colors.textMuted,
                modifier = Modifier.weight(1f).clearAndSetSemantics {
                    contentDescription = spokenText
                    liveRegion = LiveRegionMode.Polite
                },
            )
            TextAction(onClick = onCancel) { Text(stringResource(Res.string.guard_snackbar_cancel)) }
        }
        val fraction = if (total <= Duration.ZERO) 0f else (remaining / total).toFloat().coerceIn(0f, 1f)
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    }
}

/** A reversible write (T1) runs at once; this offers the inverse action for a few seconds. */
@Composable
fun UndoSnackbar(message: String, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    SnackbarFrame(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            WholeUntrustedText(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextAction(onClick = onUndo) { Text(stringResource(Res.string.guard_snackbar_undo)) }
        }
    }
}

/**
 * A write whose answer never came back (`WriteResult.Unknown`): the cluster may have applied it or not. It is its own
 * state, neither success nor failure, and it offers no retry: a second delete or create could run twice. The object
 * is named below the sentence by [WriteTargetHeader], which renders the cluster's names as untrusted text, and Check
 * opens it so the user sees what happened before trying again.
 */
@Composable
fun UnknownOutcomeSnackbar(
    target: WriteTarget,
    onCheck: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    SnackbarFrame(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Pock8sIcons.Info,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = Pock8sTheme.colors.status(HealthState.UNKNOWN),
            )
            Text(
                stringResource(Res.string.guard_unknown_outcome),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        WriteTargetHeader(target)
        // What the request may have made, such as a run now's Job: named, so the user looks for it before trying again.
        detail?.let { WholeUntrustedText(it, style = MaterialTheme.typography.bodyMedium) }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextAction(onClick = onDismiss) { Text(stringResource(Res.string.guard_unknown_dismiss)) }
            TextAction(onClick = onCheck) { Text(stringResource(Res.string.guard_unknown_check)) }
        }
    }
}

@Composable
private fun SnackbarFrame(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier.widthIn(max = 560.dp).fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = Pock8sTheme.colors.raised,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

/**
 * What a write on a read-only cluster shows instead of a confirmation: the cluster is read-only, and a fresh
 * authentication opens a write window. [minutes] is the window's length.
 */
@Composable
fun ReadOnlyNotice(target: WriteTarget, minutes: Int, onOpenWindow: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Pock8sIcons.Lock, contentDescription = null, modifier = Modifier.size(20.dp), tint = Pock8sTheme.colors.textMuted)
            Text(stringResource(Res.string.guard_read_only_title, target.clusterCode), style = MaterialTheme.typography.titleLarge)
        }
        WriteTargetHeader(target)
        Text(stringResource(Res.string.guard_read_only_body, minutes), style = MaterialTheme.typography.bodyMedium)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextAction(onClick = onCancel) { Text(stringResource(Res.string.guard_snackbar_cancel)) }
            Button(onClick = onOpenWindow) { Text(stringResource(Res.string.guard_open_window)) }
        }
    }
}

/** The countdown is announced at its start and from this many seconds on. */
private const val ANNOUNCED_FROM = 3
