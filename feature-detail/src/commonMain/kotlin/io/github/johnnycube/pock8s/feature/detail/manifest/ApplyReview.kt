package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.edit.ControlNotice
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.edit.ChangeList
import io.github.johnnycube.pock8s.feature.detail.edit.DiffView
import io.github.johnnycube.pock8s.feature.detail.edit.DiffViewChooser
import io.github.johnnycube.pock8s.feature.detail.edit.EditNoticeRow
import io.github.johnnycube.pock8s.feature.detail.edit.LocatedCause
import io.github.johnnycube.pock8s.feature.detail.edit.SideBySideDiff
import io.github.johnnycube.pock8s.feature.detail.edit.StepMessage
import io.github.johnnycube.pock8s.feature.detail.edit.UnifiedDiff
import io.github.johnnycube.pock8s.feature.detail.edit.announced
import io.github.johnnycube.pock8s.feature.detail.edit.reviewShortcut
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.apply_applied
import io.github.johnnycube.pock8s.feature.detail.generated.apply_applied_appeared
import io.github.johnnycube.pock8s.feature.detail.generated.apply_applied_pending
import io.github.johnnycube.pock8s.feature.detail.generated.apply_applying
import io.github.johnnycube.pock8s.feature.detail.generated.apply_back_to_manifest
import io.github.johnnycube.pock8s.feature.detail.generated.apply_checking_object
import io.github.johnnycube.pock8s.feature.detail.generated.apply_confirm
import io.github.johnnycube.pock8s.feature.detail.generated.apply_conflict_body
import io.github.johnnycube.pock8s.feature.detail.generated.apply_conflict_owner
import io.github.johnnycube.pock8s.feature.detail.generated.apply_conflict_title
import io.github.johnnycube.pock8s.feature.detail.generated.apply_conflict_unknown_field
import io.github.johnnycube.pock8s.feature.detail.generated.apply_conflict_unknown_manager
import io.github.johnnycube.pock8s.feature.detail.generated.apply_control_api_service
import io.github.johnnycube.pock8s.feature.detail.generated.apply_control_crd
import io.github.johnnycube.pock8s.feature.detail.generated.apply_control_grant
import io.github.johnnycube.pock8s.feature.detail.generated.apply_control_policy
import io.github.johnnycube.pock8s.feature.detail.generated.apply_control_webhook
import io.github.johnnycube.pock8s.feature.detail.generated.apply_dry_run_again
import io.github.johnnycube.pock8s.feature.detail.generated.apply_exists_now
import io.github.johnnycube.pock8s.feature.detail.generated.apply_fields_left
import io.github.johnnycube.pock8s.feature.detail.generated.apply_fields_unplaced
import io.github.johnnycube.pock8s.feature.detail.generated.apply_force
import io.github.johnnycube.pock8s.feature.detail.generated.apply_force_hint
import io.github.johnnycube.pock8s.feature.detail.generated.apply_go_to_line
import io.github.johnnycube.pock8s.feature.detail.generated.apply_go_to_object
import io.github.johnnycube.pock8s.feature.detail.generated.apply_invalid
import io.github.johnnycube.pock8s.feature.detail.generated.apply_leave
import io.github.johnnycube.pock8s.feature.detail.generated.apply_leave_failed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_leave_hint
import io.github.johnnycube.pock8s.feature.detail.generated.apply_leaving
import io.github.johnnycube.pock8s.feature.detail.generated.apply_line
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_absent
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_missing
import io.github.johnnycube.pock8s.feature.detail.generated.apply_needs_get
import io.github.johnnycube.pock8s.feature.detail.generated.apply_needs_get_to_show
import io.github.johnnycube.pock8s.feature.detail.generated.apply_no_change
import io.github.johnnycube.pock8s.feature.detail.generated.apply_preview_again
import io.github.johnnycube.pock8s.feature.detail.generated.apply_refused_apply
import io.github.johnnycube.pock8s.feature.detail.generated.apply_refused_dry_run
import io.github.johnnycube.pock8s.feature.detail.generated.apply_review
import io.github.johnnycube.pock8s.feature.detail.generated.apply_review_header
import io.github.johnnycube.pock8s.feature.detail.generated.apply_review_label
import io.github.johnnycube.pock8s.feature.detail.generated.apply_review_new
import io.github.johnnycube.pock8s.feature.detail.generated.apply_review_next
import io.github.johnnycube.pock8s.feature.detail.generated.apply_review_not_from_server
import io.github.johnnycube.pock8s.feature.detail.generated.apply_stale
import io.github.johnnycube.pock8s.feature.detail.generated.apply_takes_over
import io.github.johnnycube.pock8s.feature.detail.generated.apply_unknown_body
import io.github.johnnycube.pock8s.feature.detail.generated.apply_unknown_title
import io.github.johnnycube.pock8s.feature.detail.generated.apply_unlisted
import io.github.johnnycube.pock8s.feature.detail.generated.edit_cause
import io.github.johnnycube.pock8s.feature.detail.generated.edit_keep_editing
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_finished
import io.github.johnnycube.pock8s.feature.detail.generated.edit_not_sent_unsupported
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rejected
import io.github.johnnycube.pock8s.feature.detail.generated.edit_rollout
import io.github.johnnycube.pock8s.feature.detail.generated.edit_server_changed
import io.github.johnnycube.pock8s.feature.detail.generated.edit_warnings
import io.github.johnnycube.pock8s.feature.detail.generated.edit_warnings_truncated
import io.github.johnnycube.pock8s.feature.detail.generated.edit_window_not_opened
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.empty.EmptyState
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.guard.DiffConfirmation
import io.github.johnnycube.pock8s.ui.guard.ReadOnlyNotice
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.overlay.stepTitle
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val APPLY_REVIEW_TAG = "apply-review"
internal const val APPLY_REVIEW_BUTTON_TAG = "apply-review-button"
internal const val APPLY_CONFLICT_TAG = "apply-conflict"
internal const val APPLY_OUTCOME_TAG = "apply-outcome"
internal const val APPLY_LEAVE_TAG = "apply-leave"
internal const val APPLY_FORCE_TAG = "apply-force"

/** Wide enough for two columns of YAML side by side, as on the edit screen. */
private val SIDE_BY_SIDE_WIDTH = 600.dp

/** How long a window the read-only notice offers, as on the edit screen. */
private const val WINDOW_MINUTES = 10
private const val MAX_ROWS = 50
private const val OUTCOME_SHARE = 0.5f

/**
 * The part of the screen beside the object list: the editor with the last outcome of the selected object and the Review
 * button, or, while one object is reviewed, its check, the window's question, its review, its conflict, its apply or
 * its unknown outcome. Ctrl+Enter reviews, as on the edit screen.
 */
@Composable
internal fun Work(
    state: ApplyState,
    editor: io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor?,
    onIntent: (ApplyIntent) -> Unit,
    modifier: Modifier = Modifier,
    /** False while the user types on a phone held sideways, where its row would take the text's last line. */
    reviewBar: Boolean = true,
    /** Drawn before the Review button, in its row. */
    besideReview: (@Composable RowScope.() -> Unit)? = null,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    Box(modifier) {
        when (val step = state.step) {
            is ApplyStep.NeedsWindow -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                writeTarget(state, step.index)?.let { target ->
                    ReadOnlyNotice(
                        target,
                        WINDOW_MINUTES,
                        onOpenWindow = { onIntent(ApplyIntent.OpenWindow) },
                        onCancel = { onIntent(ApplyIntent.BackToEditor) },
                    )
                }
            }
            is ApplyStep.Review -> Review(state, step, onIntent)
            is ApplyStep.Conflict -> ConflictView(step, onIntent)
            is ApplyStep.Applying -> Column(Modifier.fillMaxWidth()) {
                ActivityBar(active = true, description = null)
                Text(stringResource(Res.string.apply_applying), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            is ApplyStep.Unknown -> Box(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.TopCenter,
            ) {
                // The list's sign for an unknown outcome. The reader is brought to its title, so it is no live region.
                EmptyState(
                    Pock8sIcons.Info,
                    stringResource(Res.string.apply_unknown_title),
                    stringResource(Res.string.apply_unknown_body),
                    textModifier = Modifier.stepTitle(),
                    action = {
                        Button(onClick = { onIntent(ApplyIntent.DismissUnknown) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(Res.string.apply_back_to_manifest))
                        }
                    },
                )
            }
            // The editor is in the same place while an object is checked: its field keeps the focus and the cursor. The
            // Review button stays too, disabled, so a screen reader that pressed it is still on it and not in the text.
            else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val checking = step is ApplyStep.Checking
                // At most about half of the height, so the editor stays in view; it scrolls beyond, at any font size.
                val outcomeHeight = maxHeight * OUTCOME_SHARE
                Column(Modifier.fillMaxSize()) {
                    if (checking) {
                        ActivityBar(active = true, description = null)
                        Text(
                            stringResource(Res.string.apply_checking_object),
                            Modifier.padding(16.dp, 8.dp).announced(),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        state.outcome?.takeIf { it.index == state.selected }?.let {
                            // A reader says nothing of a text it is on already, so the same result again has one of its own.
                            key(state.attempt) { OutcomeView(state, it, onIntent, outcomeHeight) }
                        }
                    }
                    val review = { if (state.canReview) onIntent(ApplyIntent.Review) }
                    // Without an object there is no Review button, and the text goes down to the end of the screen.
                    val end = if (state.selected == null) listEndRoom(keyboard = keyboard) else 0.dp
                    editor?.Content(Modifier.weight(1f).reviewShortcut(onReview = review.takeIf { !checking }), end)
                    if (reviewBar) ReviewBar(state, onIntent, besideReview)
                }
            }
        }
    }
}

/** Esc in a review, the window's question or a conflict goes back to the text; with the list's sheet open, closes it. */
internal fun Modifier.applyEscape(
    state: ApplyState,
    sheet: Boolean,
    onIntent: (ApplyIntent) -> Unit,
): Modifier = onPreviewKeyEvent { event ->
    if (event.key != Key.Escape || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    val step = state.step
    when {
        sheet && state.listOpen && step == ApplyStep.Objects -> true.also { onIntent(ApplyIntent.ShowList(false)) }
        step is ApplyStep.Review || step is ApplyStep.NeedsWindow || step is ApplyStep.Conflict -> true.also {
            onIntent(ApplyIntent.BackToEditor)
        }
        else -> false
    }
}.onKeyEvent { event ->
    // After the editor had it (it closes an open block first): Esc from the text is Back, which asks before the
    // manifest is dropped; from a check or an unknown outcome it returns to the text as Back does.
    if (event.key != Key.Escape || event.type != KeyEventType.KeyDown) return@onKeyEvent false
    val step = state.step
    (step == ApplyStep.Objects || step is ApplyStep.Checking || step is ApplyStep.Unknown).also { if (it) onIntent(ApplyIntent.Leave) }
}

/** The Review button for the selected object, at the bottom where a thumb reaches it. */
@Composable
private fun ReviewBar(state: ApplyState, onIntent: (ApplyIntent) -> Unit, beside: (@Composable RowScope.() -> Unit)?) {
    val current = state.selected?.let { state.objects.getOrNull(it) } ?: return
    HorizontalDivider(color = Pock8sTheme.colors.line)
    Row(
        // The object's line has its own space at the start.
        if (beside == null) {
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        } else {
            Modifier.fillMaxWidth().padding(end = 16.dp, top = 4.dp, bottom = 4.dp)
        },
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        beside?.invoke(this)
        val label = stringResource(Res.string.apply_review_label, current.kind.orEmpty(), spoken(current.name.orEmpty()))
        Button(
            onClick = { onIntent(ApplyIntent.Review) },
            enabled = state.canReview,
            modifier = Modifier.heightIn(min = 48.dp).testTag(APPLY_REVIEW_BUTTON_TAG),
        ) { Text(stringResource(Res.string.apply_review), Modifier.spokenAs(label)) }
    }
}

/** The target the confirmation names: the cluster with its colour and code, and the object as the list shows it. */
internal fun writeTarget(state: ApplyState, index: Int): WriteTarget? {
    val target = state.target ?: return null
    val item = state.objects.getOrNull(index) ?: return null
    return WriteTarget(target.code, target.name, target.environment, item.namespace, item.kind.orEmpty(), listOfNotNull(item.name))
}

@Composable
private fun Review(state: ApplyState, step: ApplyStep.Review, onIntent: (ApplyIntent) -> Unit) {
    val preview = step.preview
    val ref = preview.manifest.ref
    val cluster = state.target ?: return
    // The object as the server validated it in the dry run: the typed name is the manifest's name.
    val target = WriteTarget(cluster.code, cluster.name, cluster.environment, ref.namespace, ref.kind.kind, listOf(ref.name))
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // A phone held sideways is wide and stays a phone.
        val wide = LocalLayoutClass.current != LayoutClass.COMPACT && maxWidth >= SIDE_BY_SIDE_WIDTH
        DiffConfirmation(
            target = target,
            action = stringResource(Res.string.apply_confirm, ref.kind.kind.lowercase(), ref.name),
            friction = preview.friction,
            receipt = preview.receipt,
            onConfirm = { onIntent(ApplyIntent.Confirm(it)) },
            onCancel = { onIntent(ApplyIntent.BackToEditor) },
            modifier = Modifier.fillMaxSize().testTag(APPLY_REVIEW_TAG),
            // Cancelling keeps the text: the button says where it goes, as on the edit screen.
            cancelLabel = stringResource(Res.string.edit_keep_editing),
            lead = {
                // The reader goes to the review's title or stays where it is, so the message is said from where it stands.
                state.message?.let { key(state.attempt, state.prompts) { StepMessage(it, answer = false) } }
                if (step.windowClosed) {
                    ReadOnlyNotice(target, WINDOW_MINUTES, onOpenWindow = {
                        onIntent(ApplyIntent.OpenWindow)
                    }, onCancel = { onIntent(ApplyIntent.BackToEditor) })
                }
            },
        ) {
            val colors = Pock8sTheme.colors
            Text(stringResource(Res.string.apply_review_header), style = MaterialTheme.typography.bodyMedium)
            if (preview.manifest.isNew) Text(stringResource(Res.string.apply_review_new), style = MaterialTheme.typography.bodyMedium)
            preview.control?.let { ControlNoticeRow(it) }
            preview.notices.forEach { EditNoticeRow(it) }
            if (preview.takesOver.isNotEmpty()) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(Res.string.apply_takes_over),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.status(HealthState.WARNING),
                        )
                        preview.takesOver.take(MAX_ROWS).forEach { OwnedField(it) }
                    }
                }
            }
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
                            Text(
                                stringResource(Res.string.edit_warnings_truncated),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            step.hints.take(MAX_ROWS).forEach { hint ->
                Text(
                    listOfNotNull(
                        hint.line?.let { stringResource(Res.string.apply_line, it) },
                        problemText(hint, hint.document?.let { document -> state.objects.firstOrNull { it.index == document }?.name }),
                    ).joinToString(": "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
            if (preview.diff.startsRollout) Text(stringResource(Res.string.edit_rollout), style = MaterialTheme.typography.bodyMedium)
            if (!preview.fromServer) {
                Text(
                    stringResource(Res.string.apply_review_not_from_server),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
            DiffViewChooser(state.diffView, wide) { onIntent(ApplyIntent.ShowDiff(it)) }
            when {
                state.diffView == DiffView.LIST -> ChangeList(preview.diff.entries)
                state.diffView == DiffView.SIDE_BY_SIDE && wide -> SideBySideDiff(step.diff.sideBySide, step.diff.truncated)
                else -> UnifiedDiff(step.diff.lines, step.diff.truncated)
            }
        }
    }
}

/** What a kind that controls the cluster controls: said above its review, with no more friction. */
@Composable
private fun ControlNoticeRow(notice: ControlNotice) {
    val text = when (notice) {
        ControlNotice.WEBHOOK -> stringResource(Res.string.apply_control_webhook)
        ControlNotice.ADMISSION_POLICY -> stringResource(Res.string.apply_control_policy)
        ControlNotice.API_SERVICE -> stringResource(Res.string.apply_control_api_service)
        ControlNotice.CUSTOM_RESOURCE_DEFINITION -> stringResource(Res.string.apply_control_crd)
        ControlNotice.CLUSTER_WIDE_GRANT -> stringResource(Res.string.apply_control_grant)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
        Icon(
            Pock8sIcons.Info,
            contentDescription = null,
            tint = Pock8sTheme.colors.status(HealthState.WARNING),
            modifier = Modifier.size(18.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** One field of a conflict with its owner: the server's words, as untrusted text. */
@Composable
private fun OwnedField(owned: FieldManagerConflict) {
    val manager = listOfNotNull(
        owned.manager ?: stringResource(Res.string.apply_conflict_unknown_manager),
        owned.operation,
        owned.apiVersion,
        owned.subresource,
    ).joinToString(", ")
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        UntrustedText(
            owned.field ?: stringResource(Res.string.apply_conflict_unknown_field),
            style = Pock8sTheme.type.monoSmall,
            maxLines = 3,
        )
        WholeUntrustedText(
            stringResource(Res.string.apply_conflict_owner, manager),
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
        )
    }
}

/** The conflict view: the fields and their owners, then Leave, Force (as its own T3 step) and Cancel. */
@Composable
private fun ConflictView(step: ApplyStep.Conflict, onIntent: (ApplyIntent) -> Unit) {
    Column(Modifier.fillMaxSize().testTag(APPLY_CONFLICT_TAG)) {
        if (step.leaving) {
            ActivityBar(active = true, description = null)
            Text(stringResource(Res.string.apply_leaving), Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(Res.string.apply_conflict_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.stepTitle(),
            )
            Text(stringResource(Res.string.apply_conflict_body), style = MaterialTheme.typography.bodyMedium)
            step.owned.take(MAX_ROWS).forEach { OwnedField(it) }
            Text(
                stringResource(Res.string.apply_leave_hint),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
            Text(
                stringResource(Res.string.apply_force_hint),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
        }
        HorizontalDivider(color = Pock8sTheme.colors.line)
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextAction(onClick = {
                onIntent(ApplyIntent.BackToEditor)
            }, enabled = !step.leaving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.edit_keep_editing))
            }
            OutlinedButton(
                onClick = { onIntent(ApplyIntent.Force) },
                enabled = !step.leaving,
                modifier = Modifier.heightIn(min = 48.dp).testTag(APPLY_FORCE_TAG),
            ) { Text(stringResource(Res.string.apply_force)) }
            Button(
                onClick = { onIntent(ApplyIntent.LeaveToOwners) },
                enabled = !step.leaving,
                modifier = Modifier.heightIn(min = 48.dp).testTag(APPLY_LEAVE_TAG),
            ) { Text(stringResource(Res.string.apply_leave)) }
        }
    }
}

/**
 * How the selected object's last review or apply ended, above the editor: the words for it, the server's reasons at
 * their lines, and the way on (Preview again, the object that makes a missing namespace, the next object).
 */
@Composable
private fun OutcomeView(state: ApplyState, outcome: ObjectOutcome, onIntent: (ApplyIntent) -> Unit, maxHeight: Dp) {
    val refusal = outcome.kind in setOf(
        ObjectOutcome.Kind.REFUSED,
        ObjectOutcome.Kind.INVALID,
        ObjectOutcome.Kind.REJECTED,
        ObjectOutcome.Kind.NEEDS_GET,
        ObjectOutcome.Kind.NEEDS_GET_TO_SHOW,
        ObjectOutcome.Kind.NAMESPACE_MISSING,
        ObjectOutcome.Kind.LEAVE_FAILED,
        ObjectOutcome.Kind.UNKNOWN,
    )
    val colour = if (refusal) MaterialTheme.colorScheme.errorContainer else Pock8sTheme.colors.raised
    Surface(color = colour, modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).testTag(APPLY_OUTCOME_TAG)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutcomeWords(outcome)
            outcome.causes.take(MAX_ROWS).forEach { CauseRow(it, onIntent) }
            outcome.problems.take(MAX_ROWS).forEach { problem ->
                val place = problem.line?.let { stringResource(Res.string.apply_line, it) }
                Text(listOfNotNull(place, problemText(problem)).joinToString(": "), style = MaterialTheme.typography.bodySmall)
            }
            outcome.unplacedFields.take(MAX_ROWS).forEach { OwnedField(it) }
            val next = nextToReview(state, outcome)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (outcome.previewAgain) {
                    TextAction(onClick = {
                        onIntent(ApplyIntent.Review)
                    }, enabled = state.canReview, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(Res.string.apply_preview_again))
                    }
                }
                outcome.namespaceDocument?.takeIf { outcome.kind == ObjectOutcome.Kind.NAMESPACE_MISSING }?.let { document ->
                    TextAction(onClick = { onIntent(ApplyIntent.Select(document)) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(Res.string.apply_go_to_object, document + 1))
                    }
                }
                if (next != null) {
                    TextAction(onClick = { onIntent(ApplyIntent.Select(next)) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(Res.string.apply_review_next))
                    }
                }
            }
        }
    }
}

/** After an apply, the next object that is neither applied nor blocked; null when there is none. */
private fun nextToReview(state: ApplyState, outcome: ObjectOutcome): Int? {
    val applied = outcome.kind == ObjectOutcome.Kind.APPLIED || outcome.kind == ObjectOutcome.Kind.APPLIED_APPEARED ||
        outcome.kind == ObjectOutcome.Kind.APPLIED_PENDING || outcome.kind == ObjectOutcome.Kind.NO_CHANGE
    if (!applied) return null
    return state.objects.drop(outcome.index + 1).firstOrNull { item ->
        item.status !is ObjectStatus.Problems && item.status != ObjectStatus.Applied && item.status != ObjectStatus.NoChange
    }?.index
}

@Composable
private fun OutcomeWords(outcome: ObjectOutcome) {
    val body = MaterialTheme.typography.bodyMedium
    // The first sentence is pock8s's own, and a screen reader is brought to it when the check or the apply is over: a live
    // region would say it twice. The server's words after it are read on the way on, so none is read out unasked.
    val words = Modifier.stepTitle(heading = false)
    when (outcome.kind) {
        ObjectOutcome.Kind.APPLIED -> Text(stringResource(Res.string.apply_applied), style = body, modifier = words)
        ObjectOutcome.Kind.APPLIED_APPEARED -> Text(stringResource(Res.string.apply_applied_appeared), style = body, modifier = words)
        ObjectOutcome.Kind.APPLIED_PENDING -> Text(stringResource(Res.string.apply_applied_pending), style = body, modifier = words)
        ObjectOutcome.Kind.NO_CHANGE -> Text(stringResource(Res.string.apply_no_change), style = body, modifier = words)
        ObjectOutcome.Kind.STALE -> Text(stringResource(Res.string.apply_stale), style = body, modifier = words)
        ObjectOutcome.Kind.EXISTS_NOW -> Text(stringResource(Res.string.apply_exists_now), style = body, modifier = words)
        ObjectOutcome.Kind.UNLISTED -> Text(stringResource(Res.string.apply_unlisted), style = body, modifier = words)
        ObjectOutcome.Kind.NOT_FINISHED -> Text(stringResource(Res.string.edit_not_finished), style = body, modifier = words)
        ObjectOutcome.Kind.DRY_RUN_AGAIN -> Text(stringResource(Res.string.apply_dry_run_again), style = body, modifier = words)
        ObjectOutcome.Kind.SERVER_CHANGED -> Text(stringResource(Res.string.edit_server_changed), style = body, modifier = words)
        ObjectOutcome.Kind.NOT_SENT_UNSUPPORTED -> Text(
            stringResource(Res.string.edit_not_sent_unsupported),
            style = body,
            modifier = words,
        )
        ObjectOutcome.Kind.WINDOW_NOT_OPENED -> Text(stringResource(Res.string.edit_window_not_opened), style = body, modifier = words)
        ObjectOutcome.Kind.REFUSED -> {
            Text(
                stringResource(if (outcome.atApply) Res.string.apply_refused_apply else Res.string.apply_refused_dry_run),
                style = MaterialTheme.typography.titleSmall,
                modifier = words,
            )
            outcome.failure?.let { WholeUntrustedText(failureText(it), style = body) }
        }
        ObjectOutcome.Kind.INVALID -> Text(
            stringResource(Res.string.apply_invalid),
            style = MaterialTheme.typography.titleSmall,
            modifier = words,
        )
        ObjectOutcome.Kind.REJECTED -> {
            Text(stringResource(Res.string.edit_rejected), style = MaterialTheme.typography.titleSmall, modifier = words)
            outcome.rejected?.let { WholeUntrustedText(it, style = body) }
        }
        ObjectOutcome.Kind.NEEDS_GET, ObjectOutcome.Kind.NEEDS_GET_TO_SHOW -> {
            val failure = outcome.failure as? KubeFailure.Forbidden
            val missing = if (outcome.kind ==
                ObjectOutcome.Kind.NEEDS_GET
            ) {
                Res.string.apply_needs_get
            } else {
                Res.string.apply_needs_get_to_show
            }
            WholeUntrustedText(stringResource(missing, failure?.missingPermission().orEmpty()), style = body, modifier = words)
        }
        ObjectOutcome.Kind.NAMESPACE_MISSING -> {
            val document = outcome.namespaceDocument
            // The namespace is the manifest's own word, never the server's: "The object does not exist" would be wrong.
            val namespace = ((outcome.failure as? KubeFailure.NotFound)?.ref?.takeIf { it.kind == GroupKind.NAMESPACE })?.name
            if (document != null) {
                Text(stringResource(Res.string.apply_namespace_missing, document + 1), style = body, modifier = words)
            } else {
                val absent = stringResource(Res.string.apply_namespace_absent, namespace.orEmpty())
                WholeUntrustedText(absent, style = body, modifier = words)
            }
        }
        ObjectOutcome.Kind.FIELDS_LEFT -> {
            Text(stringResource(Res.string.apply_fields_left), style = body, modifier = words)
            if (outcome.unplacedFields.isNotEmpty()) {
                Text(
                    stringResource(Res.string.apply_fields_unplaced),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        ObjectOutcome.Kind.LEAVE_FAILED -> Text(stringResource(Res.string.apply_leave_failed), style = body, modifier = words)
        ObjectOutcome.Kind.UNKNOWN -> {
            Text(stringResource(Res.string.apply_unknown_title), style = MaterialTheme.typography.titleSmall, modifier = words)
            Text(stringResource(Res.string.apply_unknown_body), style = body)
        }
    }
}

/** A reason the server gave, at its line of the text when it named a field there: a tap opens that line. */
@Composable
private fun CauseRow(located: LocatedCause, onIntent: (ApplyIntent) -> Unit) {
    val cause = located.cause
    val text = stringResource(Res.string.edit_cause, cause.field ?: cause.reason.orEmpty(), cause.message ?: cause.reason.orEmpty())
    val line = located.line
    if (line == null) {
        WholeUntrustedText(text, style = MaterialTheme.typography.bodySmall)
    } else {
        // A row, not a text button: a long reason wraps over several lines, which a button's rounded shape clips.
        Box(
            Modifier.fillMaxWidth().widthIn(max = 900.dp).heightIn(min = 48.dp)
                .clickable(role = Role.Button) { onIntent(ApplyIntent.OpenLine(line)) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            WholeUntrustedText(
                stringResource(Res.string.apply_go_to_line, line) + " · " + text,
                style = MaterialTheme.typography.bodySmall.copy(textDecoration = TextDecoration.Underline),
            )
        }
    }
}
