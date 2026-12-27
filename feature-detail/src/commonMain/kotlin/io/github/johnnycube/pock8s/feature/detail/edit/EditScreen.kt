package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.edit.EditNotice
import io.github.johnnycube.pock8s.domain.edit.GitOpsTool
import io.github.johnnycube.pock8s.domain.edit.MergeSide
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.edit_again
import io.github.johnnycube.pock8s.feature.detail.generated.edit_back
import io.github.johnnycube.pock8s.feature.detail.generated.edit_back_to_object
import io.github.johnnycube.pock8s.feature.detail.generated.edit_cause
import io.github.johnnycube.pock8s.feature.detail.generated.edit_check
import io.github.johnnycube.pock8s.feature.detail.generated.edit_checking
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_base
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_both
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_keep_mine
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_keep_theirs
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_mine
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_mine_clean
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_mine_overlaps
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_my_value
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_status_only
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_their_value
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_theirs
import io.github.johnnycube.pock8s.feature.detail.generated.edit_conflict_title
import io.github.johnnycube.pock8s.feature.detail.generated.edit_draft_gone
import io.github.johnnycube.pock8s.feature.detail.generated.edit_draft_gone_title
import io.github.johnnycube.pock8s.feature.detail.generated.edit_dry_run_again
import io.github.johnnycube.pock8s.feature.detail.generated.edit_go_to_line
import io.github.johnnycube.pock8s.feature.detail.generated.edit_keep_editing
import io.github.johnnycube.pock8s.feature.detail.generated.edit_lapsed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_lapsed_after_attempt
import io.github.johnnycube.pock8s.feature.detail.generated.edit_masked_changed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_no_changes
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_finished
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_from_server
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_sent_expired
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_sent_locked
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_sent_mismatch
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_sent_risk
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_sent_stale
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_sent_unsupported
import io.github.johnnycube.pock8s.feature.detail.generated.edit_notice_controlled
import io.github.johnnycube.pock8s.feature.detail.generated.edit_notice_gitops_argo
import io.github.johnnycube.pock8s.feature.detail.generated.edit_notice_gitops_flux
import io.github.johnnycube.pock8s.feature.detail.generated.edit_notice_gitops_source
import io.github.johnnycube.pock8s.feature.detail.generated.edit_notice_kubectl
import io.github.johnnycube.pock8s.feature.detail.generated.edit_open_current
import io.github.johnnycube.pock8s.feature.detail.generated.edit_open_failed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_opening
import io.github.johnnycube.pock8s.feature.detail.generated.edit_overwrite
import io.github.johnnycube.pock8s.feature.detail.generated.edit_overwrite_hint
import io.github.johnnycube.pock8s.feature.detail.generated.edit_owners_title
import io.github.johnnycube.pock8s.feature.detail.generated.edit_owners_unlisted
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_duplicate_key
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_identity
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_line
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_line_column
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_managed_fields
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_masked_set
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_syntax
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_token
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_type
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_unknown_field
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problem_version
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problems
import io.github.johnnycube.pock8s.feature.detail.generated.edit_problems_more
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rebase
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rebase_failed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rebase_hint
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rebased
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rebased_mine
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rebasing
import io.github.johnnycube.pock8s.feature.detail.generated.edit_refused
import io.github.johnnycube.pock8s.feature.detail.generated.edit_refused_save
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rejected
import io.github.johnnycube.pock8s.feature.detail.generated.edit_review
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rollout
import io.github.johnnycube.pock8s.feature.detail.generated.edit_save
import io.github.johnnycube.pock8s.feature.detail.generated.edit_saved
import io.github.johnnycube.pock8s.feature.detail.generated.edit_saved_differs
import io.github.johnnycube.pock8s.feature.detail.generated.edit_saved_pending
import io.github.johnnycube.pock8s.feature.detail.generated.edit_saved_title
import io.github.johnnycube.pock8s.feature.detail.generated.edit_saving
import io.github.johnnycube.pock8s.feature.detail.generated.edit_server_changed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_server_refused
import io.github.johnnycube.pock8s.feature.detail.generated.edit_server_refused_save
import io.github.johnnycube.pock8s.feature.detail.generated.edit_stale_at_prepare
import io.github.johnnycube.pock8s.feature.detail.generated.edit_title
import io.github.johnnycube.pock8s.feature.detail.generated.edit_truncated
import io.github.johnnycube.pock8s.feature.detail.generated.edit_try_again
import io.github.johnnycube.pock8s.feature.detail.generated.edit_unchanged
import io.github.johnnycube.pock8s.feature.detail.generated.edit_unknown_body
import io.github.johnnycube.pock8s.feature.detail.generated.edit_unknown_title
import io.github.johnnycube.pock8s.feature.detail.generated.edit_warnings
import io.github.johnnycube.pock8s.feature.detail.generated.edit_warnings_truncated
import io.github.johnnycube.pock8s.feature.detail.generated.edit_window_closed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_window_not_opened
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.empty.EmptyState
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.environmentName
import io.github.johnnycube.pock8s.ui.failure.failureAdvice
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.saysTheServersWords
import io.github.johnnycube.pock8s.ui.guard.DiffConfirmation
import io.github.johnnycube.pock8s.ui.guard.ReadOnlyNotice
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.guard.WriteTargetHeader
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.keyboardOpen
import io.github.johnnycube.pock8s.ui.layout.lowWindow
import io.github.johnnycube.pock8s.ui.overlay.FocusOnStep
import io.github.johnnycube.pock8s.ui.overlay.stepTitle
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val EDIT_REVIEW_TAG = "edit-review"
internal const val EDIT_CONFLICT_TAG = "edit-conflict"
internal const val EDIT_PROBLEMS_FOLDED_TAG = "edit-problems-folded"
internal const val EDIT_REFUSAL_TAG = "edit-refusal"
internal const val EDIT_TARGET_TAG = "edit-target"

/** Wide enough for two columns of YAML side by side (medium and expanded windows). */
private val SIDE_BY_SIDE_WIDTH = 600.dp

/** Whether [width] holds two texts beside each other. A phone held sideways is wide too, but stays a phone. */
@Composable
private fun sideBySide(width: Dp): Boolean = LocalLayoutClass.current != LayoutClass.COMPACT && width >= SIDE_BY_SIDE_WIDTH

/**
 * The edit screen: the editor with its notices and problems, then the dry run's diff and its confirmation, the conflict
 * view, and the outcome. [editor] is the ViewModel's, holding the draft; null until the object is open.
 */
@Composable
fun EditScreen(
    state: EditState,
    editor: YamlEditor?,
    onIntent: (EditIntent) -> Unit,
    modifier: Modifier = Modifier,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    BoxWithConstraints(modifier.fillMaxSize().aboveKeyboard(keyboard)) {
        // On a phone the keyboard leaves little room: while the user types, the target, the notices and the problems
        // fold away, and the text gets the height.
        // The field keeps the keyboard while the draft is checked, so they stay folded then too.
        val phone = !sideBySide(maxWidth) && (state.step is EditStep.Editing || state.step == EditStep.Checking)
        // On a phone held sideways the target stands in the title's row, and above the keyboard only the text and its own row
        // are left.
        val low = phone && lowWindow()
        val textOnly = low && keyboardOpen(keyboard)
        EditColumn(state, editor, typing = textOnly || (phone && editor?.editing == true), low, textOnly, onIntent)
    }
    if (state.confirmingDiscard) {
        DiscardDraftDialog(onDiscard = { onIntent(EditIntent.Discard) }, onKeepEditing = { onIntent(EditIntent.KeepEditing) })
    }
}

@Composable
private fun EditColumn(
    state: EditState,
    editor: YamlEditor?,
    typing: Boolean,
    low: Boolean,
    textOnly: Boolean,
    onIntent: (EditIntent) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        if (!textOnly) {
            TopBar(state, typing, low, onIntent)
            HorizontalDivider(color = Pock8sTheme.colors.line)
        }
        UnfoldProblems(state, typing)
        // A reader says nothing of a sentence it is on already, so the same answer again has one of its own.
        state.message?.let { key(state.attempt, state.prompts) { Message(it, state.step) } }
        FocusOnStep(state.step.shown()?.let { it to state.attempt }, fromField = (state.step as? EditStep.Editing)?.fromField == true)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val step = state.step) {
                EditStep.Opening -> Progress(stringResource(Res.string.edit_opening, "${state.ref.kind.kind}/${state.ref.name}"))
                is EditStep.OpenFailed -> Centered {
                    EmptyState(
                        Pock8sIcons.Blocked,
                        stringResource(Res.string.edit_open_failed),
                        if (step.truncated) {
                            stringResource(Res.string.edit_truncated)
                        } else {
                            step.failure?.let {
                                failureAdvice(it)
                            }.orEmpty()
                        },
                        action = if (step.truncated) {
                            null
                        } else {
                            { Button(onClick = { onIntent(EditIntent.Retry) }) { Text(stringResource(Res.string.edit_try_again)) } }
                        },
                        // A failure's sentence may carry the server's words, which are never announced.
                        announced = step.failure?.saysTheServersWords() != true,
                        textModifier = Modifier.stepTitle(),
                    )
                }
                EditStep.DraftGone -> Centered {
                    EmptyState(
                        Pock8sIcons.History,
                        stringResource(Res.string.edit_draft_gone_title),
                        stringResource(Res.string.edit_draft_gone),
                        action = {
                            Button(onClick = { onIntent(EditIntent.OpenCurrent) }) { Text(stringResource(Res.string.edit_open_current)) }
                        },
                        announced = true,
                        textModifier = Modifier.stepTitle(),
                    )
                }
                is EditStep.Editing, EditStep.Checking ->
                    Editing(state, step as? EditStep.Editing, editor, typing, low, textOnly, onIntent)
                EditStep.NeedsWindow -> Column(Modifier.verticalScroll(rememberScrollState())) {
                    state.target?.let { target ->
                        ReadOnlyNotice(
                            target,
                            WINDOW_MINUTES,
                            onOpenWindow = { onIntent(EditIntent.OpenWindow) },
                            onCancel = { onIntent(EditIntent.BackToEditor) },
                        )
                    }
                }
                is EditStep.Review -> Review(state, step, onIntent)
                EditStep.Saving -> Progress(stringResource(Res.string.edit_saving), Modifier.announced())
                is EditStep.Saved -> Centered {
                    EmptyState(
                        Pock8sIcons.Info,
                        stringResource(Res.string.edit_saved_title),
                        when {
                            step.pending -> stringResource(Res.string.edit_saved_pending)
                            step.differences > 0 -> stringResource(Res.string.edit_saved_differs, step.differences)
                            else -> stringResource(Res.string.edit_saved)
                        },
                        action = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onIntent(EditIntent.OpenCurrent) }) {
                                    Text(stringResource(Res.string.edit_again))
                                }
                                Button(onClick = { onIntent(EditIntent.CheckObject) }) {
                                    Text(stringResource(Res.string.edit_back_to_object))
                                }
                            }
                        },
                        // The reader is brought to the title: a live region would say it twice.
                        textModifier = Modifier.stepTitle(),
                    )
                }
                is EditStep.Conflict -> ConflictView(step, onIntent)
                EditStep.Unknown -> Centered {
                    EmptyState(
                        Pock8sIcons.Blocked,
                        stringResource(Res.string.edit_unknown_title),
                        stringResource(Res.string.edit_unknown_body),
                        action = { Button(onClick = { onIntent(EditIntent.CheckObject) }) { Text(stringResource(Res.string.edit_check)) } },
                        textModifier = Modifier.stepTitle(),
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBar(state: EditState, typing: Boolean, low: Boolean, onIntent: (EditIntent) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Pock8sIcons.Back, stringResource(Res.string.edit_back), onClick = { onIntent(EditIntent.Leave) })
            UntrustedText(
                stringResource(Res.string.edit_title, "${state.ref.kind.kind.lowercase()}/${state.ref.name}"),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).screenTitle(),
            )
            if (low) state.target?.let { TargetInTitle(it) }
        }
        // The confirmation and the window's notice name the target themselves; twice would push the diff down.
        val named = state.step is EditStep.Review || state.step == EditStep.NeedsWindow
        if (!named && !typing && !low) state.target?.let { WriteTargetHeader(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        if (!typing) state.notices.forEach { EditNoticeRow(it) }
    }
}

/**
 * The target in short, for a low window: the title beside it names the object, and the review shows the target whole. It has
 * at most half the row, so a long namespace is shortened and not the title.
 */
@Composable
private fun TargetInTitle(target: WriteTarget) = Row(
    Modifier.atMostHalf().padding(horizontal = 12.dp).semantics(mergeDescendants = true) {}.testTag(EDIT_TARGET_TAG),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    EnvironmentSwatch(target.environment, named = false)
    Text(target.clusterCode, style = Pock8sTheme.type.code)
    Text(environmentName(target.environment), style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
    target.namespace?.let { UntrustedText(it, Modifier.weight(1f, fill = false), style = Pock8sTheme.type.monoSmall) }
}

/** As wide as its content, up to half of the room there is. A weight would keep the half also for a short content. */
private fun Modifier.atMostHalf(): Modifier = layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth / 2))
    layout(content.width, content.height) { content.placeRelative(0, 0) }
}

/** One notice of the live object (a controller, GitOps, kubectl apply): also above the apply screen's review. */
@Composable
internal fun EditNoticeRow(notice: EditNotice) {
    val text = when (notice) {
        is EditNotice.ControlledBy -> stringResource(Res.string.edit_notice_controlled, notice.owner.kind.kind, notice.owner.name)
        is EditNotice.GitOps -> when (notice.tool) {
            GitOpsTool.FLUX -> stringResource(Res.string.edit_notice_gitops_flux)
            GitOpsTool.ARGO_CD -> stringResource(Res.string.edit_notice_gitops_argo)
        } + (notice.source?.let { " " + stringResource(Res.string.edit_notice_gitops_source, it) } ?: "")
        EditNotice.KubectlApply -> stringResource(Res.string.edit_notice_kubectl)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Pock8sIcons.Info, contentDescription = null, tint = Pock8sTheme.colors.textMuted, modifier = Modifier.size(16.dp))
        WholeUntrustedText(text, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
    }
}

/**
 * The field keeps the focus while the draft is checked, and on a phone the problems are folded and without their title while
 * it has it ([typing]). So a check that found some takes the focus from the field: they unfold, and the reader finds the title.
 */
@Composable
private fun UnfoldProblems(state: EditState, typing: Boolean) {
    val focus = LocalFocusManager.current
    val found = (state.step as? EditStep.Editing)?.let { it.problems.isNotEmpty() || it.causes.isNotEmpty() } == true
    LaunchedEffect(state.attempt, found) { if (found && typing) focus.clearFocus() }
}

/**
 * About the last [step], above it. In the editor it is the answer the reader is brought to, so it is no live region. Over a
 * review, a conflict or the window's question the reader goes to their title or stays where it is, so there it is one, and so
 * is the answer to a prompt, which begins no step.
 */
@Composable
private fun Message(message: EditMessage, step: EditStep) =
    StepMessage(message, answer = step is EditStep.Editing && message != EditMessage.WINDOW_NOT_OPENED)

/** A message above a step, said once: an [answer] is what the reader is brought to, any other a live region. Apply has it too. */
@Composable
internal fun StepMessage(message: EditMessage, answer: Boolean) {
    Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth()) {
        Text(
            editMessageText(message),
            Modifier.padding(16.dp, 8.dp).then(if (answer) Modifier.stepTitle(heading = false) else Modifier.announced()),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** The words of a message, shared with the apply screen so a lapse or a confirmation not sent reads the same there. */
@Composable
internal fun editMessageText(message: EditMessage): String = when (message) {
    EditMessage.UNCHANGED -> stringResource(Res.string.edit_unchanged)
    EditMessage.NOT_FINISHED -> stringResource(Res.string.edit_not_finished)
    EditMessage.SERVER_CHANGED -> stringResource(Res.string.edit_server_changed)
    EditMessage.STALE_AT_PREPARE -> stringResource(Res.string.edit_stale_at_prepare)
    EditMessage.LAPSED -> stringResource(Res.string.edit_lapsed)
    EditMessage.LAPSED_AFTER_ATTEMPT -> stringResource(Res.string.edit_lapsed_after_attempt)
    EditMessage.NOT_SENT_EXPIRED -> stringResource(Res.string.edit_not_sent_expired)
    EditMessage.NOT_SENT_LOCKED -> stringResource(Res.string.edit_not_sent_locked)
    EditMessage.NOT_SENT_MISMATCH -> stringResource(Res.string.edit_not_sent_mismatch)
    EditMessage.NOT_SENT_RISK_CHANGED -> stringResource(Res.string.edit_not_sent_risk)
    EditMessage.NOT_SENT_STALE -> stringResource(Res.string.edit_not_sent_stale)
    EditMessage.NOT_SENT_UNSUPPORTED -> stringResource(Res.string.edit_not_sent_unsupported)
    EditMessage.DRY_RUN_AGAIN -> stringResource(Res.string.edit_dry_run_again)
    EditMessage.WINDOW_CLOSED -> stringResource(Res.string.edit_window_closed)
    EditMessage.WINDOW_NOT_OPENED -> stringResource(Res.string.edit_window_not_opened)
    EditMessage.REBASED -> stringResource(Res.string.edit_rebased)
    EditMessage.REBASED_MINE -> stringResource(Res.string.edit_rebased_mine)
    EditMessage.REBASE_FAILED -> stringResource(Res.string.edit_rebase_failed)
}

/**
 * The editor, and in the same place while the draft is checked ([step] null): its field keeps the focus and the cursor, and
 * the Review button stays, disabled, so a screen reader that pressed it is still on it and not in the text.
 */
@Composable
private fun Editing(
    state: EditState,
    step: EditStep.Editing?,
    editor: YamlEditor?,
    typing: Boolean,
    low: Boolean,
    textOnly: Boolean,
    onIntent: (EditIntent) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        if (step == null) {
            ActivityBar(active = true, description = null)
            Text(
                stringResource(Res.string.edit_checking),
                Modifier.padding(16.dp, 8.dp).announced(),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            if (state.message == EditMessage.STALE_AT_PREPARE) {
                TextAction(onClick = { onIntent(EditIntent.OpenCurrent) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(stringResource(Res.string.edit_open_current))
                }
            }
            // A reader says nothing of a title it is on already, so the same refusal again has one of its own.
            key(state.attempt) { Problems(step, collapsed = typing, onLine = { line -> editor?.edit(line - 1) }) }
        }
        val review = { onIntent(EditIntent.Review) }
        editor?.Content(Modifier.weight(1f).reviewShortcut(onReview = review.takeIf { step != null }))
        if (textOnly) return@Column
        HorizontalDivider(color = Pock8sTheme.colors.line)
        Row(Modifier.fillMaxWidth().padding(12.dp, if (low) 2.dp else 12.dp), horizontalArrangement = Arrangement.End) {
            Button(onClick = review, enabled = step != null) { Text(stringResource(Res.string.edit_review)) }
        }
    }
}

/**
 * Ctrl+Enter, the Review button's shortcut, or Cmd+Enter as the editor's keys take Cmd for Ctrl. It runs [onReview] only
 * where the button is, on the editing step; while the draft is checked ([onReview] null) it does nothing, and in both it
 * takes the press and the release before the editor's keys, so the text field types no line break that would end the
 * check with a stray line.
 */
internal fun Modifier.reviewShortcut(onReview: (() -> Unit)?): Modifier = onPreviewKeyEvent { event ->
    event.isReviewKey().also { if (it && event.type == KeyEventType.KeyDown) onReview?.invoke() }
}

private fun KeyEvent.isReviewKey(): Boolean = (isCtrlPressed || isMetaPressed) && (key == Key.Enter || key == Key.NumPadEnter)

/**
 * The problems of the last check: local ones by line, the server's causes as untrusted text, owners never forced. A
 * problem with a line opens it in the editor ([onLine], 1-based). [collapsed] shows the first problem only, while the
 * user types on a phone.
 */
@Composable
private fun Problems(step: EditStep.Editing, collapsed: Boolean, onLine: (Int) -> Unit) {
    val any = step.problems.isNotEmpty() || step.causes.isNotEmpty() || step.owners.isNotEmpty() || step.ownersUnlisted ||
        step.refusal != null || step.rejected != null
    if (!any) return
    if (collapsed && (step.problems.isNotEmpty() || step.causes.isNotEmpty())) {
        val more = step.problems.size + step.causes.size - 1
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp).testTag(EDIT_PROBLEMS_FOLDED_TAG)) {
            val problem = step.problems.firstOrNull()
            if (problem != null) ProblemRow(problem, onLine) else CauseRow(step.causes.first(), onLine)
            if (more > 0) Text(stringResource(Res.string.edit_problems_more, more), style = MaterialTheme.typography.labelSmall)
        }
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).widthIn(max = 900.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (step.problems.isNotEmpty()) {
            ProblemsTitle(stringResource(Res.string.edit_problems))
            step.problems.take(MAX_PROBLEMS).forEach { problem -> ProblemRow(problem, onLine) }
        }
        // A refusal with causes (a webhook's) says who refused first, and lists its causes under it.
        if (step.causes.isNotEmpty() && step.refusal == null) {
            ProblemsTitle(stringResource(if (step.atSave) Res.string.edit_server_refused_save else Res.string.edit_server_refused))
            step.causes.take(MAX_PROBLEMS).forEach { located -> CauseRow(located, onLine) }
        }
        if (step.owners.isNotEmpty()) {
            Text(stringResource(Res.string.edit_owners_title), Modifier.announced(), style = MaterialTheme.typography.bodySmall)
            step.owners.take(MAX_PROBLEMS).forEach { owner ->
                WholeUntrustedText(
                    listOfNotNull(owner.field, owner.manager, owner.operation, owner.subresource).joinToString(" · "),
                    style = Pock8sTheme.type.monoSmall,
                )
            }
        }
        if (step.ownersUnlisted) {
            Text(stringResource(Res.string.edit_owners_unlisted), Modifier.announced(), style = MaterialTheme.typography.bodySmall)
        }
        step.refusal?.let {
            ProblemsTitle(
                stringResource(if (step.atSave) Res.string.edit_refused_save else Res.string.edit_refused),
                Modifier.testTag(EDIT_REFUSAL_TAG),
            )
            WholeUntrustedText(failureText(it), style = MaterialTheme.typography.bodySmall)
            step.causes.take(MAX_PROBLEMS).forEach { located -> CauseRow(located, onLine) }
        }
        step.rejected?.let {
            ProblemsTitle(stringResource(Res.string.edit_rejected))
            WholeUntrustedText(it, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The step for [FocusOnStep]; null while the object, its check or its save is on the way. */
private fun EditStep.shown(): String? = when (this) {
    EditStep.Opening, EditStep.Checking, EditStep.Saving -> null
    is EditStep.OpenFailed -> "open failed"
    EditStep.DraftGone -> "draft gone"
    is EditStep.Editing -> "editing"
    EditStep.NeedsWindow -> "needs window"
    is EditStep.Review -> "review"
    is EditStep.Saved -> "saved"
    is EditStep.Conflict -> "conflict"
    EditStep.Unknown -> "unknown"
}

/**
 * Says that the check or the save was refused, in the app's words. The reader is brought here when the check is over, so it is
 * no live region; the server's words below it are read on the way on.
 */
@Composable
private fun ProblemsTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.spokenInRow(text).stepTitle(), style = MaterialTheme.typography.titleSmall)

/** A polite live region: what answers the user's tap elsewhere on the screen, in pock8s's own words only. */
internal fun Modifier.announced(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }

@Composable
private fun ProblemRow(problem: EditProblem, onLine: (Int) -> Unit) {
    val colors = Pock8sTheme.colors
    val words = listOfNotNull(problemPlace(problem), problemText(problem.kind)).joinToString(": ")
    Text(
        words,
        style = MaterialTheme.typography.bodySmall,
        color = if (problem.kind.blocking) colors.status(HealthState.FAILED) else colors.text,
        modifier = Modifier.atLine(problem.line, onLine).spokenInRow(words),
    )
}

@Composable
private fun CauseRow(located: LocatedCause, onLine: (Int) -> Unit) {
    val place = located.line?.let { stringResource(Res.string.edit_problem_line, it) }
    val field = located.cause.field ?: located.cause.reason.orEmpty()
    val text = stringResource(Res.string.edit_cause, field, located.cause.message.orEmpty())
    val words = listOfNotNull(place, text).joinToString(" · ")
    // Text from the cluster: untrusted, never logged.
    WholeUntrustedText(
        words,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.atLine(located.line, onLine).spokenInRow(words),
    )
}

/** A row that names a line opens it in the editor: a tap, a key or TalkBack's action, at least 48 dp high. */
@Composable
private fun Modifier.atLine(line: Int?, onLine: (Int) -> Unit): Modifier {
    line ?: return this
    val label = stringResource(Res.string.edit_go_to_line, line)
    return fillMaxWidth()
        .heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClickLabel = label) { onLine(line) }
        .wrapContentHeight(Alignment.CenterVertically)
}

@Composable
private fun problemPlace(problem: EditProblem): String? = when {
    problem.line != null && problem.column != null -> stringResource(Res.string.edit_problem_line_column, problem.line!!, problem.column!!)
    problem.line != null -> stringResource(Res.string.edit_problem_line, problem.line!!)
    else -> problem.path
}

@Composable
private fun problemText(kind: EditProblem.Kind): String = when (kind) {
    EditProblem.Kind.SYNTAX -> stringResource(Res.string.edit_problem_syntax)
    EditProblem.Kind.DUPLICATE_KEY -> stringResource(Res.string.edit_problem_duplicate_key)
    EditProblem.Kind.IDENTITY_CHANGED -> stringResource(Res.string.edit_problem_identity)
    EditProblem.Kind.VERSION_CHANGED -> stringResource(Res.string.edit_problem_version)
    EditProblem.Kind.MANAGED_FIELDS -> stringResource(Res.string.edit_problem_managed_fields)
    EditProblem.Kind.TOKEN_MISPLACED -> stringResource(Res.string.edit_problem_token)
    EditProblem.Kind.MASKED_VALUE_SET -> stringResource(Res.string.edit_problem_masked_set)
    EditProblem.Kind.UNKNOWN_FIELD -> stringResource(Res.string.edit_problem_unknown_field)
    EditProblem.Kind.TYPE_MISMATCH -> stringResource(Res.string.edit_problem_type)
}

/** The dry run's answer and its confirmation: warnings above, the diff in the chosen view, the confirmation below it. */
@Composable
private fun Review(state: EditState, step: EditStep.Review, onIntent: (EditIntent) -> Unit) {
    val preview = step.preview
    val target = state.target ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = sideBySide(maxWidth)
        run {
            DiffConfirmation(
                target = target,
                action = stringResource(Res.string.edit_save, state.ref.kind.kind.lowercase(), state.ref.name),
                friction = preview.friction,
                receipt = preview.receipt,
                onConfirm = { onIntent(EditIntent.Confirm(it)) },
                onCancel = { onIntent(EditIntent.BackToEditor) },
                modifier = Modifier.fillMaxSize().testTag(EDIT_REVIEW_TAG),
                destructive = false,
                // Cancelling keeps the draft: the button says where it goes.
                cancelLabel = stringResource(Res.string.edit_keep_editing),
                lead = {
                    if (step.windowClosed) {
                        ReadOnlyNotice(
                            target,
                            WINDOW_MINUTES,
                            onOpenWindow = { onIntent(EditIntent.OpenWindow) },
                            onCancel = { onIntent(EditIntent.BackToEditor) },
                        )
                    }
                },
            ) {
                val colors = Pock8sTheme.colors
                if (preview.warnings.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                stringResource(Res.string.edit_warnings),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.status(HealthState.WARNING),
                            )
                            // Text from the cluster: untrusted, never logged.
                            preview.warnings.forEach { WholeUntrustedText(it, style = MaterialTheme.typography.bodySmall) }
                            if (preview.warningsTruncated) {
                                Text(stringResource(Res.string.edit_warnings_truncated), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                step.hints.take(MAX_PROBLEMS).forEach { hint ->
                    Text(
                        listOfNotNull(problemPlace(hint), problemText(hint.kind)).joinToString(": "),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                }
                if (preview.diff.startsRollout) Text(stringResource(Res.string.edit_rollout), style = MaterialTheme.typography.bodyMedium)
                if (!preview.fromServer) {
                    Text(
                        stringResource(Res.string.edit_not_from_server),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                }
                DiffViewChooser(state.diffView, wide) { onIntent(EditIntent.ShowDiff(it)) }
                when {
                    state.diffView == DiffView.LIST -> if (preview.diff.isEmpty) {
                        Text(stringResource(Res.string.edit_no_changes), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        ChangeList(preview.diff.entries)
                    }
                    state.diffView == DiffView.SIDE_BY_SIDE && wide -> SideBySideDiff(step.diff.sideBySide, step.diff.truncated)
                    else -> UnifiedDiff(step.diff.lines, step.diff.truncated)
                }
            }
        }
    }
}

/** The conflict view: theirs, mine, the overlaps with a choice each, and Rebase, Overwrite, Cancel. */
@Composable
private fun ConflictView(step: EditStep.Conflict, onIntent: (EditIntent) -> Unit) {
    val conflict = step.conflict
    val colors = Pock8sTheme.colors
    val mono = Pock8sTheme.type.monoSmall
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag(EDIT_CONFLICT_TAG),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(Res.string.edit_conflict_title),
            Modifier.stepTitle(),
            style = MaterialTheme.typography.titleLarge,
        )
        if (conflict.statusOnly) Text(stringResource(Res.string.edit_conflict_status_only), style = MaterialTheme.typography.bodyMedium)
        if (conflict.theirChanges.isNotEmpty()) {
            Section(stringResource(Res.string.edit_conflict_theirs)) {
                conflict.theirChanges.forEach { change ->
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        UntrustedText(change.path.text, style = mono.copy(color = colors.text), maxLines = 3)
                        BeforeAfter(valueText(change.before), valueText(change.after))
                        ownersText(change.owners)?.let {
                            UntrustedText(it, style = MaterialTheme.typography.labelSmall, color = colors.textMuted, maxLines = 2)
                        }
                    }
                }
            }
        }
        if (conflict.myChanges.isNotEmpty()) {
            Section(stringResource(Res.string.edit_conflict_mine)) {
                conflict.myChanges.forEach { change ->
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        UntrustedText(change.path.text, style = mono.copy(color = colors.text), maxLines = 3)
                        BeforeAfter(valueText(change.before), valueText(change.after))
                        if (change.clean) {
                            Text(
                                stringResource(Res.string.edit_conflict_mine_clean),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted,
                            )
                        } else {
                            // The warning's glyph carries the colour; the words stay in the text's colour, which reads
                            // at 4.5:1 and more in both themes.
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                StatusGlyph(HealthState.WARNING, size = 12.dp)
                                Text(
                                    stringResource(Res.string.edit_conflict_mine_overlaps),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.text,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (conflict.overlaps.isNotEmpty()) {
            Section(stringResource(Res.string.edit_conflict_both)) {
                conflict.overlaps.forEach { overlap ->
                    val chosen = step.choices[overlap.path] ?: MergeSide.THEIRS
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            UntrustedText(overlap.path.text, style = mono.copy(color = colors.text), maxLines = 3)
                            Labelled(stringResource(Res.string.edit_conflict_base), valueText(overlap.base))
                            Labelled(stringResource(Res.string.edit_conflict_their_value), valueText(overlap.theirs))
                            Labelled(stringResource(Res.string.edit_conflict_my_value), valueText(overlap.mine))
                        }
                        // One choice of two: a radio group, read as such by TalkBack.
                        Column(Modifier.selectableGroup()) {
                            SideChoice(stringResource(Res.string.edit_conflict_keep_theirs), chosen == MergeSide.THEIRS) {
                                onIntent(EditIntent.Choose(overlap.path, MergeSide.THEIRS))
                            }
                            SideChoice(stringResource(Res.string.edit_conflict_keep_mine), chosen == MergeSide.MINE) {
                                onIntent(EditIntent.Choose(overlap.path, MergeSide.MINE))
                            }
                        }
                    }
                }
            }
        }
        if (step.maskedChanged.isNotEmpty()) {
            Text(
                stringResource(Res.string.edit_masked_changed),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.status(HealthState.FAILED),
            )
            step.maskedChanged.forEach { UntrustedText(it.text, style = mono, maxLines = 2) }
            Button(onClick = { onIntent(EditIntent.OpenCurrent) }) { Text(stringResource(Res.string.edit_open_current)) }
        }
        if (step.rebasing) ActivityBar(active = true, description = stringResource(Res.string.edit_rebasing))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                onClick = { onIntent(EditIntent.Rebase) },
                enabled = !step.rebasing && step.maskedChanged.isEmpty(),
                modifier = Modifier.focusBackAfter(step.rebasing),
            ) {
                Text(stringResource(Res.string.edit_rebase))
            }
            Text(stringResource(Res.string.edit_rebase_hint), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
        }
        if (conflict.overlaps.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Their version is lost: the danger colour and a warning's glyph, and the typed name before the save.
                val danger = colors.status(HealthState.FAILED)
                val enabled = !step.rebasing && step.maskedChanged.isEmpty()
                OutlinedButton(
                    onClick = { onIntent(EditIntent.Overwrite) },
                    enabled = enabled,
                    modifier = Modifier.focusBackAfter(step.rebasing),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = danger),
                    border = BorderStroke(1.dp, if (enabled) danger else colors.line),
                ) {
                    StatusGlyph(HealthState.WARNING, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.edit_overwrite))
                }
                Text(stringResource(Res.string.edit_overwrite_hint), style = MaterialTheme.typography.bodySmall, color = colors.text)
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(onClick = { onIntent(EditIntent.CancelConflict) }) { Text(stringResource(Res.string.edit_keep_editing)) }
        }
    }
}

@Composable
private fun SideChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 4.dp))
        if (selected) {
            Spacer(Modifier.width(8.dp))
            StatusGlyph(HealthState.HEALTHY, size = 14.dp)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        content()
    }
}

@Composable
private fun Labelled(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = Pock8sTheme.colors.textMuted,
            modifier = Modifier.widthIn(min = 56.dp),
        )
        UntrustedText(value, style = Pock8sTheme.type.monoSmall, maxLines = 3)
    }
}

@Composable
private fun Progress(text: String, modifier: Modifier = Modifier) {
    Column(Modifier.fillMaxWidth()) {
        ActivityBar(active = true, description = null)
        UntrustedText(text, modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

private const val WINDOW_MINUTES = 10
private const val MAX_PROBLEMS = 20
