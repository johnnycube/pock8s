package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.MetadataEdit
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.saysNothingChanged
import io.github.johnnycube.pock8s.ui.guard.DelayedWriteSnackbar
import io.github.johnnycube.pock8s.ui.guard.DryRunState
import io.github.johnnycube.pock8s.ui.guard.ReadOnlyNotice
import io.github.johnnycube.pock8s.ui.guard.UndoSnackbar
import io.github.johnnycube.pock8s.ui.guard.UnknownOutcomeSnackbar
import io.github.johnnycube.pock8s.ui.guard.WriteConfirmation
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_cancel
import io.github.johnnycube.pock8s.ui.resources.std_button_annotations
import io.github.johnnycube.pock8s.ui.resources.std_button_cordon
import io.github.johnnycube.pock8s.ui.resources.std_button_delete
import io.github.johnnycube.pock8s.ui.resources.std_button_labels
import io.github.johnnycube.pock8s.ui.resources.std_button_pause
import io.github.johnnycube.pock8s.ui.resources.std_button_restart
import io.github.johnnycube.pock8s.ui.resources.std_button_resume
import io.github.johnnycube.pock8s.ui.resources.std_button_resume_rollout
import io.github.johnnycube.pock8s.ui.resources.std_button_run_now
import io.github.johnnycube.pock8s.ui.resources.std_button_scale
import io.github.johnnycube.pock8s.ui.resources.std_button_suspend
import io.github.johnnycube.pock8s.ui.resources.std_button_uncordon
import io.github.johnnycube.pock8s.ui.resources.std_button_undo
import io.github.johnnycube.pock8s.ui.resources.std_counting
import io.github.johnnycube.pock8s.ui.resources.std_counting_delete
import io.github.johnnycube.pock8s.ui.resources.std_delete_background
import io.github.johnnycube.pock8s.ui.resources.std_delete_background_says
import io.github.johnnycube.pock8s.ui.resources.std_delete_foreground
import io.github.johnnycube.pock8s.ui.resources.std_delete_foreground_says
import io.github.johnnycube.pock8s.ui.resources.std_delete_orphan
import io.github.johnnycube.pock8s.ui.resources.std_delete_orphan_says
import io.github.johnnycube.pock8s.ui.resources.std_dismiss
import io.github.johnnycube.pock8s.ui.resources.std_does_cordon
import io.github.johnnycube.pock8s.ui.resources.std_does_delete_background
import io.github.johnnycube.pock8s.ui.resources.std_does_delete_finalizers
import io.github.johnnycube.pock8s.ui.resources.std_does_delete_foreground
import io.github.johnnycube.pock8s.ui.resources.std_does_delete_orphan
import io.github.johnnycube.pock8s.ui.resources.std_does_delete_replaced
import io.github.johnnycube.pock8s.ui.resources.std_does_metadata
import io.github.johnnycube.pock8s.ui.resources.std_does_pause
import io.github.johnnycube.pock8s.ui.resources.std_does_restart
import io.github.johnnycube.pock8s.ui.resources.std_does_resume
import io.github.johnnycube.pock8s.ui.resources.std_does_resume_rollout
import io.github.johnnycube.pock8s.ui.resources.std_does_run_now
import io.github.johnnycube.pock8s.ui.resources.std_does_scale
import io.github.johnnycube.pock8s.ui.resources.std_does_scale_unknown
import io.github.johnnycube.pock8s.ui.resources.std_does_suspend
import io.github.johnnycube.pock8s.ui.resources.std_does_uncordon
import io.github.johnnycube.pock8s.ui.resources.std_does_undo
import io.github.johnnycube.pock8s.ui.resources.std_done_annotations
import io.github.johnnycube.pock8s.ui.resources.std_done_cordon
import io.github.johnnycube.pock8s.ui.resources.std_done_delete
import io.github.johnnycube.pock8s.ui.resources.std_done_delete_pending
import io.github.johnnycube.pock8s.ui.resources.std_done_labels
import io.github.johnnycube.pock8s.ui.resources.std_done_pause
import io.github.johnnycube.pock8s.ui.resources.std_done_restart
import io.github.johnnycube.pock8s.ui.resources.std_done_resume
import io.github.johnnycube.pock8s.ui.resources.std_done_resume_rollout
import io.github.johnnycube.pock8s.ui.resources.std_done_run_now
import io.github.johnnycube.pock8s.ui.resources.std_done_scale
import io.github.johnnycube.pock8s.ui.resources.std_done_suspend
import io.github.johnnycube.pock8s.ui.resources.std_done_uncordon
import io.github.johnnycube.pock8s.ui.resources.std_done_undo
import io.github.johnnycube.pock8s.ui.resources.std_dry_run_stopped
import io.github.johnnycube.pock8s.ui.resources.std_failed
import io.github.johnnycube.pock8s.ui.resources.std_failed_said
import io.github.johnnycube.pock8s.ui.resources.std_metadata_current
import io.github.johnnycube.pock8s.ui.resources.std_metadata_duplicate
import io.github.johnnycube.pock8s.ui.resources.std_metadata_empty
import io.github.johnnycube.pock8s.ui.resources.std_metadata_hint
import io.github.johnnycube.pock8s.ui.resources.std_metadata_key
import io.github.johnnycube.pock8s.ui.resources.std_metadata_label
import io.github.johnnycube.pock8s.ui.resources.std_metadata_label_value
import io.github.johnnycube.pock8s.ui.resources.std_metadata_line
import io.github.johnnycube.pock8s.ui.resources.std_metadata_masked
import io.github.johnnycube.pock8s.ui.resources.std_metadata_none
import io.github.johnnycube.pock8s.ui.resources.std_metadata_not_a_change
import io.github.johnnycube.pock8s.ui.resources.std_metadata_too_long
import io.github.johnnycube.pock8s.ui.resources.std_next
import io.github.johnnycube.pock8s.ui.resources.std_not_sent_already
import io.github.johnnycube.pock8s.ui.resources.std_not_sent_gone
import io.github.johnnycube.pock8s.ui.resources.std_not_sent_lapsed
import io.github.johnnycube.pock8s.ui.resources.std_not_sent_lapsed_after_attempt
import io.github.johnnycube.pock8s.ui.resources.std_not_sent_paused
import io.github.johnnycube.pock8s.ui.resources.std_not_sent_refused
import io.github.johnnycube.pock8s.ui.resources.std_not_sent_revision
import io.github.johnnycube.pock8s.ui.resources.std_not_sent_server_changed
import io.github.johnnycube.pock8s.ui.resources.std_not_sent_window
import io.github.johnnycube.pock8s.ui.resources.std_scale_invalid
import io.github.johnnycube.pock8s.ui.resources.std_scale_label
import io.github.johnnycube.pock8s.ui.resources.std_scale_now
import io.github.johnnycube.pock8s.ui.resources.std_title_annotations
import io.github.johnnycube.pock8s.ui.resources.std_title_cordon
import io.github.johnnycube.pock8s.ui.resources.std_title_delete
import io.github.johnnycube.pock8s.ui.resources.std_title_labels
import io.github.johnnycube.pock8s.ui.resources.std_title_pause
import io.github.johnnycube.pock8s.ui.resources.std_title_restart
import io.github.johnnycube.pock8s.ui.resources.std_title_resume
import io.github.johnnycube.pock8s.ui.resources.std_title_resume_rollout
import io.github.johnnycube.pock8s.ui.resources.std_title_run_now
import io.github.johnnycube.pock8s.ui.resources.std_title_scale
import io.github.johnnycube.pock8s.ui.resources.std_title_suspend
import io.github.johnnycube.pock8s.ui.resources.std_title_uncordon
import io.github.johnnycube.pock8s.ui.resources.std_title_undo
import io.github.johnnycube.pock8s.ui.resources.std_typing_waits
import io.github.johnnycube.pock8s.ui.resources.std_undo_current
import io.github.johnnycube.pock8s.ui.resources.std_undo_no_cause
import io.github.johnnycube.pock8s.ui.resources.std_undo_revision
import io.github.johnnycube.pock8s.ui.resources.std_unknown_run_now
import io.github.johnnycube.pock8s.ui.resources.std_working
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

const val ACTION_STEP_TAG = "action-step"
const val ACTION_NOTICE_TAG = "action-notice"
const val METADATA_LINES_TAG = "action-metadata-lines"

/**
 * How long a success stays below the screen with its Undo, unless the platform's accessibility settings ask for longer;
 * failures and unknown outcomes stay until dismissed.
 */
val DONE_NOTICE_SHOWN = 8.seconds

/** The name of a standard action in a sheet, a detail and a title. */
@Composable
fun standardActionTitle(action: StandardAction): String = stringResource(
    when (action) {
        StandardAction.SCALE -> Res.string.std_title_scale
        StandardAction.RESTART -> Res.string.std_title_restart
        StandardAction.PAUSE_ROLLOUT -> Res.string.std_title_pause
        StandardAction.RESUME_ROLLOUT -> Res.string.std_title_resume_rollout
        StandardAction.UNDO_ROLLOUT -> Res.string.std_title_undo
        StandardAction.CORDON -> Res.string.std_title_cordon
        StandardAction.UNCORDON -> Res.string.std_title_uncordon
        StandardAction.SUSPEND -> Res.string.std_title_suspend
        StandardAction.RESUME -> Res.string.std_title_resume
        StandardAction.RUN_NOW -> Res.string.std_title_run_now
        StandardAction.EDIT_LABELS -> Res.string.std_title_labels
        StandardAction.EDIT_ANNOTATIONS -> Res.string.std_title_annotations
        StandardAction.DELETE -> Res.string.std_title_delete
    },
)

/**
 * The steps and the outcome of [ActionFlow] over a screen: input and confirmation in the screen's sheet placement (a
 * bottom sheet on phones, a card on wider windows), the delete's countdown and the outcome below it. Every name from
 * the cluster is drawn as untrusted text.
 */
@Composable
fun ActionFlowHost(state: ActionFlowState, layout: LayoutClass, onEvent: (ActionEvent) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        val step = state.step
        if (step != null && step !is ActionStep.Counting) {
            val placement = when (layout) {
                LayoutClass.COMPACT -> OverlayPlacement.BOTTOM_SHEET
                LayoutClass.MEDIUM -> OverlayPlacement.ANCHORED_SHEET
                LayoutClass.EXPANDED -> OverlayPlacement.DIALOG
            }
            Overlay(
                title = standardActionTitle(step.action),
                placement = placement,
                onDismiss = { onEvent(ActionEvent.Cancel) },
                modifier = Modifier.testTag(ACTION_STEP_TAG),
                heightFraction = 0.9f,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) { StepContent(step, onEvent) }
            }
        }
        val bottom = Modifier.align(Alignment.BottomCenter).padding(12.dp).testTag(ACTION_NOTICE_TAG)
        if (step is ActionStep.Counting) {
            DelayedWriteSnackbar(
                message = if (step.action == StandardAction.DELETE) {
                    stringResource(Res.string.std_counting_delete, step.ref.name)
                } else {
                    stringResource(Res.string.std_counting, standardActionTitle(step.action), step.ref.name)
                },
                environment = step.target.environment,
                clusterCode = step.target.clusterCode,
                remaining = step.remaining,
                total = step.total,
                onCancel = { onEvent(ActionEvent.Cancel) },
                modifier = bottom,
            )
        } else {
            state.notice?.let { NoticeContent(it, onEvent, bottom) }
        }
    }
}

@Composable
private fun StepContent(step: ActionStep, onEvent: (ActionEvent) -> Unit) {
    when (step) {
        is ActionStep.Working -> Row(
            Modifier.fillMaxWidth().padding(20.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            WholeUntrustedText(stringResource(Res.string.std_working, step.ref.name), style = MaterialTheme.typography.bodyMedium)
        }
        is ActionStep.ScaleInput -> InputFrame(step, onEvent, nextEnabled = step.count.isNotBlank()) {
            OutlinedTextField(
                value = step.count,
                onValueChange = { onEvent(ActionEvent.CountChanged(it.filter(Char::isDigit).take(MAX_COUNT_DIGITS))) },
                label = { Text(stringResource(Res.string.std_scale_label)) },
                singleLine = true,
                isError = step.invalid,
                supportingText = {
                    when {
                        step.invalid -> Text(stringResource(Res.string.std_scale_invalid, PrepareAction.MAX_REPLICAS))
                        step.before != null -> Text(stringResource(Res.string.std_scale_now, step.before))
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = Pock8sTheme.type.mono,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ActionStep.MetadataInput -> InputFrame(step, onEvent, nextEnabled = step.text.isNotBlank()) {
            Muted(stringResource(Res.string.std_metadata_current), MaterialTheme.typography.labelMedium)
            if (step.current.isEmpty()) {
                Text(stringResource(Res.string.std_metadata_none), style = MaterialTheme.typography.bodyMedium)
            }
            step.current.entries.take(SHOWN_ENTRIES).forEach { (key, value) ->
                UntrustedText("$key=$value", style = Pock8sTheme.type.monoSmall, maxLength = 253, maxLines = 2)
            }
            // Labels and annotations are technical text, an annotation's value can hold a host or a token: the keyboard is
            // asked not to suggest or learn from it, as in the other text fields of the app (PrivateKeyboard).
            PrivateKeyboard {
                OutlinedTextField(
                    value = step.text,
                    onValueChange = { onEvent(ActionEvent.LinesChanged(it)) },
                    label = { Text(stringResource(Res.string.std_metadata_label)) },
                    supportingText = {
                        val problem = step.problem
                        if (problem == null) {
                            Text(stringResource(Res.string.std_metadata_hint))
                        } else {
                            Text(stringResource(Res.string.std_metadata_line, problem.line, problemText(problem.problem)))
                        }
                    },
                    isError = step.problem != null,
                    minLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    textStyle = Pock8sTheme.type.mono,
                    modifier = Modifier.fillMaxWidth().testTag(METADATA_LINES_TAG),
                )
            }
        }
        is ActionStep.UndoInput -> InputFrame(step, onEvent, nextEnabled = step.chosen != null) {
            Column(Modifier.selectableGroup()) {
                step.revisions.forEach { revision ->
                    val selected = revision.revision == step.chosen
                    ChoiceRow(
                        selected = selected,
                        enabled = !revision.current,
                        onClick = { onEvent(ActionEvent.RevisionChosen(revision.revision)) },
                    ) {
                        val title = if (revision.current) Res.string.std_undo_current else Res.string.std_undo_revision
                        Text(stringResource(title, revision.revision.toInt()), style = MaterialTheme.typography.bodyLarge)
                        revision.images.forEach { UntrustedText(it, style = Pock8sTheme.type.monoSmall, maxLength = 253, maxLines = 2) }
                        val cause = revision.changeCause
                        if (cause == null) {
                            Muted(stringResource(Res.string.std_undo_no_cause))
                        } else {
                            val style = MaterialTheme.typography.bodySmall
                            UntrustedText(cause, style = style, color = Pock8sTheme.colors.textMuted, maxLines = 3)
                        }
                    }
                }
            }
        }
        is ActionStep.DeleteInput -> InputFrame(step, onEvent, nextEnabled = true) {
            Column(Modifier.selectableGroup()) {
                PROPAGATIONS.forEach { (propagation, title, says) ->
                    val choose = { onEvent(ActionEvent.PropagationChosen(propagation)) }
                    ChoiceRow(propagation == step.propagation, enabled = true, onClick = choose) {
                        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
                        Muted(stringResource(says))
                    }
                }
            }
        }
        is ActionStep.Confirm -> {
            val typed = step.friction is Friction.TypedConfirmation
            val open = !typed || step.dryRun == null || step.dryRun == DryRun.Accepted
            WriteConfirmation(
                target = step.target,
                consequence = consequence(step.action, step.facts),
                action = buttonLabel(step.action, step.target.kind, step.facts),
                friction = step.friction,
                onConfirm = { onEvent(ActionEvent.Confirmed(it)) },
                onCancel = { onEvent(ActionEvent.Cancel) },
                destructive = step.action == StandardAction.DELETE,
                dryRun = step.dryRun?.let { dryRunState(it) },
                onDryRun = { onEvent(ActionEvent.RetryDryRun) }.takeIf { step.dryRun == DryRun.Unanswered },
                typingOpen = open,
            )
            if (!open) {
                Text(
                    stringResource(Res.string.std_typing_waits),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                )
            }
        }
        is ActionStep.ReadOnly -> ReadOnlyNotice(
            step.target,
            minutes = WINDOW_MINUTES,
            onOpenWindow = { onEvent(ActionEvent.OpenWindow) },
            onCancel = { onEvent(ActionEvent.Cancel) },
        )
        is ActionStep.Counting -> Unit
    }
}

/** An input step: the object's name, the fields, Cancel and Next. */
@Composable
private fun InputFrame(step: ActionStep, onEvent: (ActionEvent) -> Unit, nextEnabled: Boolean, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        UntrustedText(step.ref.label, style = Pock8sTheme.type.mono, maxLength = 253, maxLines = 3)
        content()
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextAction(onClick = { onEvent(ActionEvent.Cancel) }) { Text(stringResource(Res.string.guard_cancel)) }
            Button(onClick = { onEvent(ActionEvent.Next) }, enabled = nextEnabled) { Text(stringResource(Res.string.std_next)) }
        }
    }
}

@Composable
private fun Muted(text: String, style: TextStyle = MaterialTheme.typography.bodySmall) {
    Text(text, style = style, color = Pock8sTheme.colors.textMuted)
}

@Composable
private fun ChoiceRow(selected: Boolean, enabled: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
    }
}

@Composable
private fun NoticeContent(notice: ActionNotice, onEvent: (ActionEvent) -> Unit, modifier: Modifier) {
    val name = notice.ref.name
    when (notice) {
        is ActionNotice.Done -> {
            // As long as the platform's accessibility settings ask for an action's notice (M4-2 review L9).
            val accessibility = LocalAccessibilityManager.current
            LaunchedEffect(notice, accessibility) {
                val shown = accessibility?.calculateRecommendedTimeoutMillis(
                    DONE_NOTICE_SHOWN.inWholeMilliseconds,
                    containsIcons = false,
                    containsText = true,
                    containsControls = notice.undo != null,
                ) ?: DONE_NOTICE_SHOWN.inWholeMilliseconds
                delay(shown)
                onEvent(ActionEvent.DismissNotice)
            }
            val message = if (notice.pending && notice.action == StandardAction.DELETE) {
                stringResource(Res.string.std_done_delete_pending, name)
            } else {
                doneLike(notice.action, name, notice.facts)
            }
            if (notice.undo != null) {
                UndoSnackbar(message, onUndo = { onEvent(ActionEvent.Undo) }, modifier = modifier)
            } else {
                MessageSnackbar(message, onDismiss = { onEvent(ActionEvent.DismissNotice) }, modifier = modifier)
            }
        }
        is ActionNotice.Failed -> MessageSnackbar(
            // Said once: a failure whose own words say that nothing was changed gets no prefix that says it again.
            stringResource(
                if (notice.failure.saysNothingChanged()) Res.string.std_failed_said else Res.string.std_failed,
                standardActionTitle(notice.action),
                failureText(notice.failure),
            ),
            onDismiss = { onEvent(ActionEvent.DismissNotice) },
            modifier = modifier,
        )
        is ActionNotice.Unknown -> UnknownOutcomeSnackbar(
            notice.target,
            detail = notice.job?.let { stringResource(Res.string.std_unknown_run_now, it.name) },
            onCheck = { onEvent(ActionEvent.Check) },
            onDismiss = { onEvent(ActionEvent.DismissNotice) },
            modifier = modifier,
        )
        is ActionNotice.NotSent -> MessageSnackbar(
            when (notice.reason) {
                NotSentReason.GONE -> stringResource(Res.string.std_not_sent_gone, name)
                NotSentReason.ALREADY_DONE -> stringResource(Res.string.std_not_sent_already, name)
                NotSentReason.PAUSED -> stringResource(Res.string.std_not_sent_paused, name)
                NotSentReason.NO_SUCH_REVISION -> stringResource(Res.string.std_not_sent_revision, name)
                NotSentReason.REFUSED -> stringResource(Res.string.std_not_sent_refused, standardActionTitle(notice.action))
                NotSentReason.WINDOW_NOT_OPENED -> stringResource(Res.string.std_not_sent_window)
                NotSentReason.SERVER_CHANGED -> stringResource(Res.string.std_not_sent_server_changed)
                NotSentReason.LAPSED -> stringResource(Res.string.std_not_sent_lapsed)
                NotSentReason.LAPSED_AFTER_ATTEMPT -> stringResource(Res.string.std_not_sent_lapsed_after_attempt)
            },
            onDismiss = { onEvent(ActionEvent.DismissNotice) },
            modifier = modifier,
        )
    }
}

/** A notice with Dismiss; the message names the cluster's objects and is drawn as untrusted text. */
@Composable
private fun MessageSnackbar(message: String, onDismiss: () -> Unit, modifier: Modifier) {
    Surface(
        modifier.widthIn(max = 560.dp).fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = Pock8sTheme.colors.raised,
        shadowElevation = 6.dp,
    ) {
        // The message above and Dismiss below it: at twice the font a row of both leaves the message a column of syllables.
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

@Composable
private fun dryRunState(dryRun: DryRun): DryRunState = when (dryRun) {
    DryRun.Running -> DryRunState.Running
    DryRun.Accepted -> DryRunState.Accepted(emptyList())
    is DryRun.Refused -> DryRunState.Refused(dryRun.failure?.let { failureText(it) } ?: stringResource(Res.string.std_dry_run_stopped))
    DryRun.Unanswered -> DryRunState.Unanswered
}

/** What the action does, for the confirmation; the object is named above it by the target header. */
@Composable
private fun consequence(action: StandardAction, facts: ActionFacts): String = when (action) {
    StandardAction.SCALE -> {
        val after = facts.replicasAfter ?: 0
        // The plural follows the count the scale goes to: "Runs 1 replica instead of 2."
        facts.replicasBefore?.let { pluralStringResource(Res.plurals.std_does_scale, after, it, after) }
            ?: pluralStringResource(Res.plurals.std_does_scale_unknown, after, after)
    }
    StandardAction.RESTART -> stringResource(Res.string.std_does_restart)
    StandardAction.PAUSE_ROLLOUT -> stringResource(Res.string.std_does_pause)
    StandardAction.RESUME_ROLLOUT -> stringResource(Res.string.std_does_resume_rollout)
    StandardAction.UNDO_ROLLOUT -> {
        val revision = facts.revision
        stringResource(Res.string.std_does_undo, revision?.revision?.toInt() ?: 0, revision?.images?.joinToString(", ").orEmpty())
    }
    StandardAction.CORDON -> stringResource(Res.string.std_does_cordon)
    StandardAction.UNCORDON -> stringResource(Res.string.std_does_uncordon)
    StandardAction.SUSPEND -> stringResource(Res.string.std_does_suspend)
    StandardAction.RESUME -> stringResource(Res.string.std_does_resume)
    StandardAction.RUN_NOW -> stringResource(Res.string.std_does_run_now, facts.jobName.orEmpty())
    StandardAction.EDIT_LABELS, StandardAction.EDIT_ANNOTATIONS -> {
        val edit = facts.metadata
        val counts = stringResource(Res.string.std_does_metadata, edit?.set?.size ?: 0, edit?.remove?.size ?: 0)
        val lines = edit?.let { parsed ->
            parsed.set.map { (key, value) -> "$key=${value.take(SHOWN_VALUE)}" } + parsed.remove.map { "$it-" }
        }.orEmpty()
        if (lines.isEmpty()) counts else "$counts ${lines.joinToString(", ")}"
    }
    StandardAction.DELETE -> {
        val how = when (facts.propagation ?: Propagation.BACKGROUND) {
            Propagation.BACKGROUND -> stringResource(Res.string.std_does_delete_background)
            Propagation.FOREGROUND -> stringResource(Res.string.std_does_delete_foreground)
            Propagation.ORPHAN -> stringResource(Res.string.std_does_delete_orphan)
        }
        val replaced = if (facts.replacedByController) stringResource(Res.string.std_does_delete_replaced) else null
        val waits = if (facts.hasFinalizers) stringResource(Res.string.std_does_delete_finalizers) else null
        listOfNotNull(how, replaced, waits).joinToString(" ")
    }
}

/** The outcome on the confirming button, never "OK". */
@Composable
private fun buttonLabel(action: StandardAction, kind: String, facts: ActionFacts): String = when (action) {
    StandardAction.SCALE -> stringResource(Res.string.std_button_scale, facts.replicasAfter ?: 0)
    StandardAction.RESTART -> stringResource(Res.string.std_button_restart, kind.lowercase())
    StandardAction.PAUSE_ROLLOUT -> stringResource(Res.string.std_button_pause)
    StandardAction.RESUME_ROLLOUT -> stringResource(Res.string.std_button_resume_rollout)
    StandardAction.UNDO_ROLLOUT -> stringResource(Res.string.std_button_undo, facts.revision?.revision?.toInt() ?: 0)
    StandardAction.CORDON -> stringResource(Res.string.std_button_cordon)
    StandardAction.UNCORDON -> stringResource(Res.string.std_button_uncordon)
    StandardAction.SUSPEND -> stringResource(Res.string.std_button_suspend)
    StandardAction.RESUME -> stringResource(Res.string.std_button_resume)
    StandardAction.RUN_NOW -> stringResource(Res.string.std_button_run_now)
    StandardAction.EDIT_LABELS -> stringResource(Res.string.std_button_labels)
    StandardAction.EDIT_ANNOTATIONS -> stringResource(Res.string.std_button_annotations)
    StandardAction.DELETE -> stringResource(Res.string.std_button_delete, kind.lowercase())
}

/** What changed, for the result. */
@Composable
private fun doneLike(action: StandardAction, name: String, facts: ActionFacts): String = when (action) {
    StandardAction.SCALE -> stringResource(Res.string.std_done_scale, name, facts.replicasAfter ?: 0)
    StandardAction.RESTART -> stringResource(Res.string.std_done_restart, name)
    StandardAction.PAUSE_ROLLOUT -> stringResource(Res.string.std_done_pause, name)
    StandardAction.RESUME_ROLLOUT -> stringResource(Res.string.std_done_resume_rollout, name)
    StandardAction.UNDO_ROLLOUT -> stringResource(Res.string.std_done_undo, name, facts.revision?.revision?.toInt() ?: 0)
    StandardAction.CORDON -> stringResource(Res.string.std_done_cordon, name)
    StandardAction.UNCORDON -> stringResource(Res.string.std_done_uncordon, name)
    StandardAction.SUSPEND -> stringResource(Res.string.std_done_suspend, name)
    StandardAction.RESUME -> stringResource(Res.string.std_done_resume, name)
    StandardAction.RUN_NOW -> stringResource(Res.string.std_done_run_now, facts.jobName.orEmpty())
    StandardAction.EDIT_LABELS -> stringResource(Res.string.std_done_labels, name)
    StandardAction.EDIT_ANNOTATIONS -> stringResource(Res.string.std_done_annotations, name)
    StandardAction.DELETE -> stringResource(Res.string.std_done_delete, name)
}

@Composable
private fun problemText(problem: MetadataEdit.Problem): String = stringResource(
    when (problem) {
        MetadataEdit.Problem.EMPTY -> Res.string.std_metadata_empty
        MetadataEdit.Problem.NOT_A_CHANGE -> Res.string.std_metadata_not_a_change
        MetadataEdit.Problem.KEY -> Res.string.std_metadata_key
        MetadataEdit.Problem.LABEL_VALUE -> Res.string.std_metadata_label_value
        MetadataEdit.Problem.DUPLICATE -> Res.string.std_metadata_duplicate
        MetadataEdit.Problem.MASKED -> Res.string.std_metadata_masked
        MetadataEdit.Problem.TOO_LONG -> Res.string.std_metadata_too_long
    },
)

private val PROPAGATIONS: List<Triple<Propagation, StringResource, StringResource>> = listOf(
    Triple(Propagation.BACKGROUND, Res.string.std_delete_background, Res.string.std_delete_background_says),
    Triple(Propagation.FOREGROUND, Res.string.std_delete_foreground, Res.string.std_delete_foreground_says),
    Triple(Propagation.ORPHAN, Res.string.std_delete_orphan, Res.string.std_delete_orphan_says),
)

/** `RequestWriteWindow` opens ten minutes (spec, "Production guard rails"). */
private const val WINDOW_MINUTES = 10
private const val MAX_COUNT_DIGITS = 6
private const val SHOWN_ENTRIES = 20
private const val SHOWN_VALUE = 80
