package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.descriptor.planRefusalText
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.saysNothingChanged
import io.github.johnnycube.pock8s.ui.guard.CallBlock
import io.github.johnnycube.pock8s.ui.guard.DelayedWriteSnackbar
import io.github.johnnycube.pock8s.ui.guard.DryRunState
import io.github.johnnycube.pock8s.ui.guard.ReadOnlyNotice
import io.github.johnnycube.pock8s.ui.guard.UnknownOutcomeSnackbar
import io.github.johnnycube.pock8s.ui.guard.WriteConfirmation
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_cancel
import io.github.johnnycube.pock8s.ui.resources.pack_action_consequence
import io.github.johnnycube.pock8s.ui.resources.pack_action_counting
import io.github.johnnycube.pock8s.ui.resources.pack_action_done
import io.github.johnnycube.pock8s.ui.resources.pack_action_done_pending
import io.github.johnnycube.pock8s.ui.resources.pack_action_dry_run_again
import io.github.johnnycube.pock8s.ui.resources.pack_action_failed
import io.github.johnnycube.pock8s.ui.resources.pack_action_failed_said
import io.github.johnnycube.pock8s.ui.resources.pack_action_gone
import io.github.johnnycube.pock8s.ui.resources.pack_action_not_sent
import io.github.johnnycube.pock8s.ui.resources.pack_action_not_sent_window
import io.github.johnnycube.pock8s.ui.resources.pack_action_refused
import io.github.johnnycube.pock8s.ui.resources.pack_action_stale
import io.github.johnnycube.pock8s.ui.resources.pack_action_stopped
import io.github.johnnycube.pock8s.ui.resources.pack_action_waits
import io.github.johnnycube.pock8s.ui.resources.pack_action_working
import io.github.johnnycube.pock8s.ui.resources.std_dismiss
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

const val PACK_STEP_TAG = "pack-action-step"
const val PACK_NOTICE_TAG = "pack-action-notice"

/** The words of the waiting confirmation of a pack's action: it opens once the dry run was accepted. */
const val PACK_WAITS_TAG = "pack-action-waits"

/**
 * The steps and the outcome of [PackActionFlow] over a screen, in the screen's sheet placement as for a standard action:
 * the confirmation with its Call block, the countdown and the outcome below. The action's label is the pack's, reviewed
 * data of the APK; every name from the cluster is drawn as untrusted text.
 */
@Composable
fun PackActionHost(state: PackActionState, layout: LayoutClass, onEvent: (PackEvent) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        val step = state.step
        if (step != null && step !is PackStep.Counting) {
            val placement = when (layout) {
                LayoutClass.COMPACT -> OverlayPlacement.BOTTOM_SHEET
                LayoutClass.MEDIUM -> OverlayPlacement.ANCHORED_SHEET
                LayoutClass.EXPANDED -> OverlayPlacement.DIALOG
            }
            Overlay(
                title = step.label,
                placement = placement,
                onDismiss = { onEvent(PackEvent.Cancel) },
                modifier = Modifier.testTag(PACK_STEP_TAG),
                heightFraction = 0.9f,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) { PackStepContent(step, onEvent) }
            }
        }
        val bottom = Modifier.align(Alignment.BottomCenter).padding(12.dp).testTag(PACK_NOTICE_TAG)
        if (step is PackStep.Counting) {
            DelayedWriteSnackbar(
                message = stringResource(Res.string.pack_action_counting, step.label, step.ref.name),
                environment = step.target.environment,
                clusterCode = step.target.clusterCode,
                remaining = step.remaining,
                total = step.total,
                onCancel = { onEvent(PackEvent.Cancel) },
                modifier = bottom,
            )
        } else {
            state.notice?.let { PackNoticeContent(it, onEvent, bottom) }
        }
    }
}

/** One step's content, the confirmation above all; public for the goldens and the UI tests. */
@Composable
fun PackStepContent(step: PackStep, onEvent: (PackEvent) -> Unit) {
    when (step) {
        is PackStep.Working -> Working(stringResource(Res.string.pack_action_working, step.label, step.ref.name))
        is PackStep.Confirm -> PackConfirmation(step, onEvent)
        is PackStep.ReadOnly -> ReadOnlyNotice(
            step.target,
            minutes = WINDOW_MINUTES,
            onOpenWindow = { onEvent(PackEvent.OpenWindow) },
            onCancel = { onEvent(PackEvent.Cancel) },
        )
        is PackStep.Counting -> Unit
    }
}

/**
 * The confirmation of a pack's action: the sheet of every write ([WriteConfirmation]) with the Call block, which shows
 * [PackStep.Confirm.call] and nothing else. The button stays disabled, and a typed name's field closed, until the server
 * accepted the dry run of that very call; then the guard's friction decides (Flux's reviewed actions: the sheet, T2).
 */
@Composable
fun PackConfirmation(step: PackStep.Confirm, onEvent: (PackEvent) -> Unit) {
    val target = step.target
    if (target == null) {
        // The cluster's profile is being read: the call already shows, nothing confirms.
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Working(stringResource(Res.string.pack_action_working, step.label, step.ref.name))
            CallBlock(step.call)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextAction(onClick = { onEvent(PackEvent.Cancel) }) { Text(stringResource(Res.string.guard_cancel)) }
            }
        }
        return
    }
    val again = step.dryRun == PackDryRun.Unanswered || step.dryRun == PackDryRun.Stale
    WriteConfirmation(
        target = target,
        consequence = stringResource(Res.string.pack_action_consequence),
        action = step.label,
        // Until the dry run answers, the friction is not known: a plain sheet whose button stays disabled.
        friction = step.friction ?: Friction.ConfirmSheet(holdToConfirm = false),
        onConfirm = { onEvent(PackEvent.Confirmed(it)) },
        onCancel = { onEvent(PackEvent.Cancel) },
        dryRun = dryRunState(step.dryRun),
        onDryRun = { onEvent(PackEvent.DryRunAgain) }.takeIf { again },
        dryRunLabel = stringResource(Res.string.pack_action_dry_run_again),
        call = step.call,
        receipt = step.receipt,
        confirmOpen = step.confirmable,
    )
    if (!step.confirmable) {
        Text(
            stringResource(Res.string.pack_action_waits, step.label),
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).testTag(PACK_WAITS_TAG),
        )
    }
}

@Composable
private fun Working(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(20.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        WholeUntrustedText(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun dryRunState(dryRun: PackDryRun): DryRunState = when (dryRun) {
    PackDryRun.Running -> DryRunState.Running
    PackDryRun.Accepted -> DryRunState.Accepted(emptyList())
    is PackDryRun.Refused -> DryRunState.Refused(failureText(dryRun.failure))
    is PackDryRun.Stopped -> DryRunState.Stopped(stringResource(Res.string.pack_action_stopped, dryRun.reason))
    PackDryRun.Unanswered -> DryRunState.Unanswered
    PackDryRun.Stale -> DryRunState.Stopped(stringResource(Res.string.pack_action_stale))
}

@Composable
private fun PackNoticeContent(notice: PackNotice, onEvent: (PackEvent) -> Unit, modifier: Modifier) {
    val dismiss = { onEvent(PackEvent.DismissNotice) }
    val name = notice.ref.name
    when (notice) {
        is PackNotice.Done -> {
            val accessibility = LocalAccessibilityManager.current
            LaunchedEffect(notice, accessibility) {
                val shown = accessibility?.calculateRecommendedTimeoutMillis(
                    DONE_NOTICE_SHOWN.inWholeMilliseconds,
                    containsIcons = false,
                    containsText = true,
                    containsControls = false,
                ) ?: DONE_NOTICE_SHOWN.inWholeMilliseconds
                delay(shown)
                dismiss()
            }
            val words = if (notice.pending) Res.string.pack_action_done_pending else Res.string.pack_action_done
            Message(stringResource(words, notice.label, name), dismiss, modifier)
        }
        is PackNotice.Refused ->
            Message(stringResource(Res.string.pack_action_refused, notice.label, planRefusalText(notice.refusal)), dismiss, modifier)
        is PackNotice.Gone -> Message(stringResource(Res.string.pack_action_gone, name), dismiss, modifier)
        is PackNotice.Failed -> Message(
            stringResource(
                if (notice.failure.saysNothingChanged()) Res.string.pack_action_failed_said else Res.string.pack_action_failed,
                notice.label,
                failureText(notice.failure),
            ),
            dismiss,
            modifier,
        )
        is PackNotice.Unknown -> UnknownOutcomeSnackbar(notice.target, onCheck = dismiss, onDismiss = dismiss, modifier = modifier)
        is PackNotice.NotSent -> Message(
            if (notice.windowNotOpened) {
                stringResource(Res.string.pack_action_not_sent_window)
            } else {
                stringResource(Res.string.pack_action_not_sent, notice.label)
            },
            dismiss,
            modifier,
        )
    }
}

/** A notice with Dismiss, as a standard action's; the message names the cluster's objects and is drawn as untrusted text. */
@Composable
private fun Message(message: String, onDismiss: () -> Unit, modifier: Modifier) {
    Surface(
        modifier.widthIn(max = 560.dp).fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = Pock8sTheme.colors.raised,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp)) {
            Box(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                WholeUntrustedText(message, style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextAction(onClick = onDismiss) { Text(stringResource(Res.string.std_dismiss)) }
            }
        }
    }
}

/** `RequestWriteWindow` opens ten minutes (spec, "Production guard rails"). */
private const val WINDOW_MINUTES = 10
