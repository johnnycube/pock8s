package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_cancel
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_accepted
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_count
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_refused
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_running
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_unanswered
import io.github.johnnycube.pock8s.ui.resources.guard_type_container
import io.github.johnnycube.pock8s.ui.resources.guard_type_count
import io.github.johnnycube.pock8s.ui.resources.guard_type_label
import io.github.johnnycube.pock8s.ui.resources.guard_type_name
import io.github.johnnycube.pock8s.ui.resources.guard_type_port
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** The server's answer to a dry run of the request, shown above the confirmation. */
@Immutable
sealed interface DryRunState {
    data object Running : DryRunState

    /** The server accepted the dry run. [counts] are the objects it would touch, by kind, for example `Pod` to 3. */
    data class Accepted(val counts: List<Pair<String, Int>>) : DryRunState

    /** The server refused it; [reason] is already a sentence from the failure texts. */
    data class Refused(val reason: String) : DryRunState

    /** No answer came back, which says nothing about the request; [onDryRun] asks again. */
    data object Unanswered : DryRunState
}

/**
 * The confirmation of a write whose friction asks for no sheet (T0, and T1 outside production): the tap that started it
 * is the user's answer, as the Implicit button of [WriteConfirmation] would be. Null for every other friction, which
 * needs the sheet. It lives here because only this file makes [Confirmation] values: the compiler keeps them in
 * `ui-kit`, whose build file alone opts in to their constructors, and `WriteGateArchitectureTest` keeps them in this
 * file (backlog M4-7). `WriteGate` decides again on the stored profile, so an implicit answer for a plan that went
 * stale is refused there.
 */
fun confirmationWithoutSheet(friction: Friction): Confirmation? = when (friction) {
    Friction.None, Friction.UndoSnackbar -> Confirmation.Implicit()
    is Friction.ConfirmSheet, is Friction.DiffConfirm, is Friction.TypedConfirmation -> null
}

/**
 * The confirmation every write shows before [Confirmation] goes to `WriteGate` (spec, "Production guard rails"). It
 * names the cluster with its colour and code, the namespace, the object and the [consequence], and labels the button
 * with the outcome ([action], for example "Delete pod"), never "OK".
 *
 * [friction] is the guard's, from `PlanWrite`: a sheet, a sheet held for a second, or the object's name typed. The
 * typed field takes the exact text only, so a name that differs by case or a trailing space does not confirm, and a
 * blank name (which the guard refuses anyway) is never confirmed by an empty field. A [dryRun] preview with its counts
 * shows when the screen asked the server first ([onDryRun]). With [typingOpen] false the typed field stays closed: a
 * standard action at T3 opens it only once the server accepted the dry run (spec, "The standard actions").
 *
 * [action] and [consequence] may carry the cluster's names ("Delete pod web-1"), and the dry run's kinds and reasons
 * come from the server: all of them are drawn as untrusted text, on the buttons and in what a screen reader hears too,
 * so a right-to-left override or an invisible character cannot make the button say something else.
 */
@Composable
fun WriteConfirmation(
    target: WriteTarget,
    consequence: String,
    action: String,
    friction: Friction,
    onConfirm: (Confirmation) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    dryRun: DryRunState? = null,
    onDryRun: (() -> Unit)? = null,
    typingOpen: Boolean = true,
) {
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        WholeUntrustedText(action, style = MaterialTheme.typography.titleLarge)
        WriteTargetHeader(target)
        WholeUntrustedText(consequence, style = MaterialTheme.typography.bodyMedium)
        if (dryRun != null) DryRunPreview(dryRun)
        if (friction is Friction.TypedConfirmation) {
            TypedConfirmation(friction, action, destructive, onConfirm, onCancel, onDryRun, typingOpen)
            return@Column
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.guard_cancel)) }
            if (onDryRun != null) OutlinedButton(onClick = onDryRun) { Text(stringResource(Res.string.guard_dry_run)) }
            when (friction) {
                is Friction.ConfirmSheet -> if (friction.holdToConfirm) {
                    HoldToConfirmButton(action, onConfirmed = { onConfirm(Confirmation.Sheet(held = true)) }, destructive = destructive)
                } else {
                    ActionButton(action, destructive) { onConfirm(Confirmation.Sheet(held = false)) }
                }
                is Friction.DiffConfirm -> if (friction.holdToConfirm) {
                    HoldToConfirmButton(action, onConfirmed = { onConfirm(Confirmation.DiffAccepted(held = true)) }, destructive = destructive)
                } else {
                    ActionButton(action, destructive) { onConfirm(Confirmation.DiffAccepted()) }
                }
                Friction.UndoSnackbar, Friction.None -> ActionButton(action, destructive) { onConfirm(Confirmation.Implicit()) }
                is Friction.TypedConfirmation -> Unit
            }
        }
    }
}

@Composable
private fun TypedConfirmation(
    friction: Friction.TypedConfirmation,
    action: String,
    destructive: Boolean,
    onConfirm: (Confirmation) -> Unit,
    onCancel: () -> Unit,
    onDryRun: (() -> Unit)?,
    open: Boolean,
) {
    var typed by rememberSaveable(friction.text) { mutableStateOf("") }
    val prompt = when (friction.expected) {
        Friction.TypedConfirmation.Expected.OBJECT_NAME -> Res.string.guard_type_name
        Friction.TypedConfirmation.Expected.OBJECT_COUNT -> Res.string.guard_type_count
        Friction.TypedConfirmation.Expected.CONTAINER_NAME -> Res.string.guard_type_container
        Friction.TypedConfirmation.Expected.PORT -> Res.string.guard_type_port
    }
    // Digits only for a count and a port; names, the container's included, need letters.
    val numeric = friction.expected == Friction.TypedConfirmation.Expected.OBJECT_COUNT ||
        friction.expected == Friction.TypedConfirmation.Expected.PORT
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(prompt), style = MaterialTheme.typography.bodyMedium)
        UntrustedText(friction.text, style = Pock8sTheme.type.mono, maxLength = 253, maxLines = 3, allowLineBreaks = false)
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            label = { Text(stringResource(Res.string.guard_type_label)) },
            enabled = open,
            singleLine = true,
            textStyle = Pock8sTheme.type.mono,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Ascii,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.guard_cancel)) }
            if (onDryRun != null) OutlinedButton(onClick = onDryRun) { Text(stringResource(Res.string.guard_dry_run)) }
            ActionButton(action, destructive, enabled = open && friction.text.isNotBlank() && typed == friction.text) {
                onConfirm(Confirmation.Typed(typed))
            }
        }
    }
}

@Composable
private fun ActionButton(label: String, destructive: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = if (destructive) {
            ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
        } else {
            ButtonDefaults.buttonColors()
        },
    ) { WholeUntrustedText(label) }
}

/** The dry run's answer: running, the counts the server would touch, or why it refused. Announced when it changes. */
@Composable
fun DryRunPreview(state: DryRunState, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    Surface(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(8.dp),
        color = colors.raised,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (state) {
                DryRunState.Running -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(Res.string.guard_dry_run_running), style = MaterialTheme.typography.bodyMedium)
                }
                is DryRunState.Accepted -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Pock8sIcons.Info, contentDescription = null, Modifier.size(16.dp), tint = colors.status(HealthState.HEALTHY))
                        Text(stringResource(Res.string.guard_dry_run_accepted), style = MaterialTheme.typography.bodyMedium)
                    }
                    state.counts.forEach { (kind, count) ->
                        WholeUntrustedText(stringResource(Res.string.guard_dry_run_count, kind, count), style = Pock8sTheme.type.mono)
                    }
                }
                is DryRunState.Refused -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Pock8sIcons.Blocked, contentDescription = null, Modifier.size(16.dp), tint = colors.status(HealthState.FAILED))
                    WholeUntrustedText(stringResource(Res.string.guard_dry_run_refused, state.reason), style = MaterialTheme.typography.bodyMedium)
                }
                DryRunState.Unanswered -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Pock8sIcons.Info, contentDescription = null, Modifier.size(16.dp), tint = colors.status(HealthState.UNKNOWN))
                    Text(stringResource(Res.string.guard_dry_run_unanswered), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
