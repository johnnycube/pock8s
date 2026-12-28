package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.ui.activity.ActivitySpinner
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.descriptor.planRefusalText
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.saysNothingChanged
import io.github.johnnycube.pock8s.ui.guard.CallBlock
import io.github.johnnycube.pock8s.ui.guard.DelayedWriteSnackbar
import io.github.johnnycube.pock8s.ui.guard.DryRunState
import io.github.johnnycube.pock8s.ui.guard.ReadOnlyNotice
import io.github.johnnycube.pock8s.ui.guard.SendingSnackbar
import io.github.johnnycube.pock8s.ui.guard.UnknownOutcomeSnackbar
import io.github.johnnycube.pock8s.ui.guard.WriteConfirmation
import io.github.johnnycube.pock8s.ui.guard.WritePlace
import io.github.johnnycube.pock8s.ui.guard.WriteResultSnackbar
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.overlay.FocusOnStep
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_cancel
import io.github.johnnycube.pock8s.ui.resources.guard_stopped
import io.github.johnnycube.pock8s.ui.resources.pack_action_connecting
import io.github.johnnycube.pock8s.ui.resources.pack_action_consequence
import io.github.johnnycube.pock8s.ui.resources.pack_action_counting
import io.github.johnnycube.pock8s.ui.resources.pack_action_done
import io.github.johnnycube.pock8s.ui.resources.pack_action_done_pending
import io.github.johnnycube.pock8s.ui.resources.pack_action_dry_run_again
import io.github.johnnycube.pock8s.ui.resources.pack_action_failed
import io.github.johnnycube.pock8s.ui.resources.pack_action_failed_said
import io.github.johnnycube.pock8s.ui.resources.pack_action_gone
import io.github.johnnycube.pock8s.ui.resources.pack_action_not_sent_lapsed
import io.github.johnnycube.pock8s.ui.resources.pack_action_not_sent_lapsed_after_attempt
import io.github.johnnycube.pock8s.ui.resources.pack_action_not_sent_refused
import io.github.johnnycube.pock8s.ui.resources.pack_action_not_sent_replaced
import io.github.johnnycube.pock8s.ui.resources.pack_action_not_sent_server_changed
import io.github.johnnycube.pock8s.ui.resources.pack_action_not_sent_window
import io.github.johnnycube.pock8s.ui.resources.pack_action_refused
import io.github.johnnycube.pock8s.ui.resources.pack_action_sending
import io.github.johnnycube.pock8s.ui.resources.pack_action_stale
import io.github.johnnycube.pock8s.ui.resources.pack_action_still_out
import io.github.johnnycube.pock8s.ui.resources.pack_action_still_waits
import io.github.johnnycube.pock8s.ui.resources.pack_action_stopped
import io.github.johnnycube.pock8s.ui.resources.pack_action_waits
import io.github.johnnycube.pock8s.ui.resources.pack_action_working
import io.github.johnnycube.pock8s.ui.resources.std_start_again
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.shownFor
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
fun PackActionHost(
    state: PackActionState,
    layout: LayoutClass,
    onEvent: (PackEvent) -> Unit,
    modifier: Modifier = Modifier,
    keyboard: WindowInsets = WindowInsets.ime,
    room: NoticeRoom? = null,
) {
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
                keyboard = keyboard,
            ) {
                FocusOnStep(step.shown())
                Column(Modifier.verticalScroll(rememberScrollState())) { PackStepContent(step, onEvent) }
            }
        }
        val sheet = step != null && step !is PackStep.Counting
        // Over a sheet a notice would hide the buttons at its bottom, so it waits until the sheet is closed.
        val waits = sheet || sheetIsOpen()
        val stopped = rememberStoppedCountdown { state.trace }
        PackOutcomes(state, onEvent, onStop = {
            stopped.pressed(it, state.trace)
        }, Modifier.align(Alignment.BottomCenter).aboveKeyboard(keyboard).takesRoom(room).noticeMargin(), waits = waits)
    }
}

/** What a pack's actions say below their screen, or in the shell while it is away, as [ActionOutcomes] for a standard action. */
@Composable
internal fun PackOutcomes(
    state: PackActionState,
    onEvent: (PackEvent) -> Unit,
    onStop: (sentence: String) -> Unit,
    modifier: Modifier = Modifier,
    onCheck: (() -> Unit)? = null,
    takesFocus: Boolean = true,
    canCheck: Boolean = true,
    waits: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (rememberActivityShown(state.sending.isNotEmpty()) && state.sending.isNotEmpty() && !waits) {
            SendingSnackbar(
                state.sending.map { sent ->
                    val words = if (sent.sent) Res.string.pack_action_sending else Res.string.pack_action_connecting
                    stringResource(words, sent.label, sent.ref.name) to WritePlace(sent.ref, state.cluster)
                },
                sent = state.sending.any { it.sent },
                Modifier.testTag(ACTION_SENDING_TAG),
            )
        }
        val step = state.step
        val bottom = Modifier.testTag(PACK_NOTICE_TAG)
        if (step is PackStep.Counting) {
            val message = stringResource(Res.string.pack_action_counting, step.label, step.ref.name)
            val stop = stringResource(Res.string.guard_stopped, message)
            DelayedWriteSnackbar(
                message = message,
                environment = step.target.environment,
                clusterCode = step.target.clusterCode,
                remaining = step.remaining,
                total = step.total,
                onCancel = {
                    onStop(stop)
                    onEvent(PackEvent.Cancel)
                },
                modifier = bottom,
                takesFocus = takesFocus,
            )
        } else if (!waits) {
            state.notice?.let { notice ->
                LaunchedEffect(notice) { onEvent(PackEvent.NoticeShown) }
                PackNoticeContent(notice, WritePlace(notice.ref, state.cluster), onEvent, bottom, onCheck, canCheck)
            }
        }
    }
}

internal val PackActionState.trace: StoppedCountdown.Trace
    get() = StoppedCountdown.Trace(step is PackStep.Counting, notice to sending.size)

/** One step's content, the confirmation above all; public for the goldens and the UI tests. */
@Composable
fun PackStepContent(step: PackStep, onEvent: (PackEvent) -> Unit) {
    when (step) {
        is PackStep.Working -> Working(stringResource(Res.string.pack_action_working, step.label, step.ref.name))
        is PackStep.StillOut -> Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            WholeUntrustedText(
                stringResource(
                    if (step.sent) Res.string.pack_action_still_out else Res.string.pack_action_still_waits,
                    step.label,
                    step.ref.name,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextAction(onClick = { onEvent(PackEvent.Cancel) }) { Text(stringResource(Res.string.guard_cancel)) }
                Button(onClick = { onEvent(PackEvent.StartAgain) }) { Text(stringResource(Res.string.std_start_again)) }
            }
        }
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
    val again = step.dryRun.canAskAgain
    val cancelFor = timeToCancel()
    WriteConfirmation(
        target = target,
        consequence = stringResource(Res.string.pack_action_consequence),
        action = step.label,
        // Until the dry run answers, the friction is not known: a plain sheet whose button stays disabled.
        friction = step.friction ?: Friction.ConfirmSheet(holdToConfirm = false),
        onConfirm = { onEvent(PackEvent.Confirmed(it, cancelFor)) },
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
        ActivitySpinner(Modifier.size(20.dp), color = Pock8sTheme.colors.accent)
        WholeUntrustedText(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun dryRunState(dryRun: PackDryRun): DryRunState = when (dryRun) {
    PackDryRun.Running -> DryRunState.Running
    PackDryRun.Accepted -> DryRunState.Accepted(emptyList())
    is PackDryRun.Refused -> DryRunState.Refused(failureText(dryRun.failure))
    is PackDryRun.Stopped -> DryRunState.Stopped(stringResource(Res.string.pack_action_stopped, dryRun.reason))
    is PackDryRun.Failed -> dryRunState(DryRun.Failed(dryRun.failure))
    is PackDryRun.NotSent -> dryRunState(DryRun.NotSent(dryRun.reason))
    PackDryRun.Unanswered -> DryRunState.Unanswered
    PackDryRun.Stale -> DryRunState.Stopped(stringResource(Res.string.pack_action_stale))
}

@Composable
private fun PackNoticeContent(
    notice: PackNotice,
    place: WritePlace,
    onEvent: (PackEvent) -> Unit,
    modifier: Modifier,
    onCheck: (() -> Unit)?,
    canCheck: Boolean,
) {
    val dismiss = { onEvent(PackEvent.DismissNotice) }
    val name = notice.ref.name
    when (notice) {
        is PackNotice.Done -> {
            val shown = shownFor(DONE_NOTICE_SHOWN, controls = false)
            LaunchedEffect(notice, shown) {
                delay(shown)
                dismiss()
            }
            val words = if (notice.pending) Res.string.pack_action_done_pending else Res.string.pack_action_done
            WriteResultSnackbar(stringResource(words, notice.label, name), place, dismiss, modifier)
        }
        is PackNotice.Refused -> WriteResultSnackbar(
            stringResource(Res.string.pack_action_refused, notice.label, name, planRefusalText(notice.refusal)),
            place,
            dismiss,
            modifier,
        )
        is PackNotice.Gone -> WriteResultSnackbar(stringResource(Res.string.pack_action_gone, notice.label, name), place, dismiss, modifier)
        is PackNotice.Failed -> WriteResultSnackbar(
            stringResource(
                if (notice.failure.saysNothingChanged()) Res.string.pack_action_failed_said else Res.string.pack_action_failed,
                notice.label,
                name,
                failureText(notice.failure),
            ),
            place,
            dismiss,
            modifier,
        )
        is PackNotice.Unknown -> UnknownOutcomeSnackbar(
            notice.target,
            onCheck = {
                dismiss()
                onCheck?.invoke()
                Unit
            }.takeIf { canCheck },
            onDismiss = dismiss,
            modifier = modifier,
            action = notice.label,
        )
        is PackNotice.NotSent -> WriteResultSnackbar(
            stringResource(
                when (notice.reason) {
                    NotSentReason.WINDOW_NOT_OPENED -> Res.string.pack_action_not_sent_window
                    NotSentReason.SERVER_CHANGED -> Res.string.pack_action_not_sent_server_changed
                    NotSentReason.LAPSED -> Res.string.pack_action_not_sent_lapsed
                    NotSentReason.LAPSED_AFTER_ATTEMPT -> Res.string.pack_action_not_sent_lapsed_after_attempt
                    NotSentReason.REPLACED -> Res.string.pack_action_not_sent_replaced
                    NotSentReason.GONE -> Res.string.pack_action_gone
                    NotSentReason.REFUSED, NotSentReason.ALREADY_DONE, NotSentReason.PAUSED, NotSentReason.NO_SUCH_REVISION,
                    -> Res.string.pack_action_not_sent_refused
                },
                notice.label,
                name,
            ),
            place,
            dismiss,
            modifier,
        )
    }
}

/** `RequestWriteWindow` opens ten minutes (spec, "Production guard rails"). */
private const val WINDOW_MINUTES = 10

/** The step for [FocusOnStep]. Working is none, nor is a confirmation whose cluster is still being read. */
private fun PackStep.shown(): String? = when (this) {
    is PackStep.Working -> null
    is PackStep.StillOut -> "still out"
    is PackStep.Confirm -> if (target == null) null else "confirm"
    is PackStep.ReadOnly -> "read-only"
    is PackStep.Counting -> "counting"
}
