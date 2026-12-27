package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.edit.EditNotices
import io.github.johnnycube.pock8s.domain.edit.LineDiff
import io.github.johnnycube.pock8s.domain.edit.MergeSide
import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.edit.ObjectDiff
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PreparedEdit
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.edit.ApplyEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.EditConflict
import io.github.johnnycube.pock8s.domain.usecase.edit.EditOpening
import io.github.johnnycube.pock8s.domain.usecase.edit.EditPreview
import io.github.johnnycube.pock8s.domain.usecase.edit.OpenEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.PrepareEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.PreviewEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.ReadEditConflict
import io.github.johnnycube.pock8s.domain.usecase.edit.RebaseEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.RebaseOutcome
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.WindowRequest
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDiagnostic
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditorFactory
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The use cases of the edit screen, provided by the app graph like the detail's. */
class EditUseCases(
    val openEdit: OpenEdit,
    val prepareEdit: PrepareEdit,
    val previewEdit: PreviewEdit,
    val applyEdit: ApplyEdit,
    val readEditConflict: ReadEditConflict,
    val rebaseEdit: RebaseEdit,
    val requestWriteWindow: RequestWriteWindow,
    val observeClusters: ObserveClusters,
) {
    fun viewModel(
        args: EditArgs,
        navigator: Navigator,
        savedState: SavedStateHandle = SavedStateHandle(),
        editors: YamlEditorFactory = YamlEditorFactory.Sections,
        computation: CoroutineDispatcher = Dispatchers.Default,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): EditViewModel = EditViewModel(args, this, navigator, savedState, editors, computation, scope)
}

sealed interface EditIntent {
    data object Review : EditIntent

    data object OpenWindow : EditIntent

    /** The confirmation the sheet made for the diff on screen. */
    class Confirm(val confirmation: Confirmation) : EditIntent

    /** Back from the diff to the editor; the draft is kept. */
    data object BackToEditor : EditIntent

    data class ShowDiff(val view: DiffView) : EditIntent

    data class Choose(val path: ObjectPath, val side: MergeSide) : EditIntent

    data object Rebase : EditIntent

    data object Overwrite : EditIntent

    data object CancelConflict : EditIntent

    /** Starts again from the object as it is now; asks first when that drops a changed draft. */
    data object OpenCurrent : EditIntent

    data object Retry : EditIntent

    data object Leave : EditIntent

    data object Discard : EditIntent

    data object KeepEditing : EditIntent

    /** After an unknown outcome or a save: back to the object's detail, which shows it live. */
    data object CheckObject : EditIntent
}

/**
 * The edit screen: open, edit, check, dry run, diff, confirm, save, and the conflict view. Every step goes through the
 * domain's use cases; the save through [ApplyEdit] with the preview the user confirmed, which the guard accepts only
 * with that preview's receipt.
 *
 * The draft is in [editor], in memory only, never in saved state: it may hold a Secret's keys. A rotation keeps the
 * ViewModel, so the draft, the diff and the conflict choices stay; after the process died the saved state says only
 * that an edit was open, and the screen says the draft is gone. The diff's view is the one saved choice.
 */
class EditViewModel(
    private val args: EditArgs,
    private val useCases: EditUseCases,
    private val navigator: Navigator,
    private val savedState: SavedStateHandle,
    private val editors: YamlEditorFactory,
    private val computation: CoroutineDispatcher,
    scope: CoroutineScope,
) : ViewModel(scope) {
    private val cluster: ClusterId get() = args.cluster
    private val ref: ObjectRef get() = args.ref

    private val mutable = MutableStateFlow(
        EditState(
            ref,
            diffView = savedState.get<String>(VIEW_KEY)?.let { saved ->
                DiffView.entries.firstOrNull { it.name == saved }
            } ?: DiffView.LIST,
        ),
    )
    val state: StateFlow<EditState> = mutable.asStateFlow()

    /** The draft; null until the object is open. */
    var editor: YamlEditor? = null
        private set

    private var base: EditBase? = null
    private var prepared: PreparedEdit? = null
    private var work: Job? = null

    init {
        scope.launch {
            useCases.observeClusters().collect { clusters ->
                val profile = clusters.firstOrNull { it.profile.id == cluster }?.profile ?: return@collect
                mutable.update {
                    val target =
                        WriteTarget(profile.code, profile.name, profile.environment, ref.namespace, ref.kind.kind, listOf(ref.name))
                    it.copy(target = target)
                }
            }
        }
        if (savedState.get<Boolean>(OPENED_KEY) == true) mutable.update { it.copy(step = EditStep.DraftGone) } else open()
    }

    fun onIntent(intent: EditIntent) {
        when (intent) {
            EditIntent.Review -> review()
            EditIntent.OpenWindow -> openWindow()
            is EditIntent.Confirm -> confirm(intent.confirmation)
            EditIntent.BackToEditor -> toEditor()
            is EditIntent.ShowDiff -> {
                savedState[VIEW_KEY] = intent.view.name
                mutable.update { it.copy(diffView = intent.view) }
            }
            is EditIntent.Choose -> mutable.update { state ->
                val step = state.step as? EditStep.Conflict ?: return@update state
                state.copy(step = step.copy(choices = step.choices + (intent.path to intent.side)))
            }
            EditIntent.Rebase -> rebase(overwrite = false)
            EditIntent.Overwrite -> rebase(overwrite = true)
            EditIntent.CancelConflict -> toEditor()
            EditIntent.OpenCurrent -> if (state.value.dirty) ask(reopen = true) else open()
            EditIntent.Retry -> open()
            // Back from the diff, the window's question or the conflict view returns to the draft.
            EditIntent.Leave -> when {
                state.value.step.let { it is EditStep.Review || it == EditStep.NeedsWindow || it is EditStep.Conflict } -> toEditor()
                state.value.dirty && state.value.step !is EditStep.Saved -> ask(reopen = false)
                else -> navigator.back()
            }
            EditIntent.Discard -> {
                val reopen = discardReopens
                mutable.update { it.copy(confirmingDiscard = false) }
                if (reopen) {
                    open()
                } else {
                    dropDraft()
                    navigator.back()
                }
            }
            EditIntent.KeepEditing -> mutable.update { it.copy(confirmingDiscard = false) }
            EditIntent.CheckObject -> navigator.back()
        }
    }

    private var discardReopens = false

    /**
     * A discarded draft is gone, not only off screen: the editor goes back to the object as it was opened, with no undo
     * into the draft, should this ViewModel ever be shown again. The app clears it with its route; this holds without
     * that.
     */
    private fun dropDraft() {
        work?.cancel()
        prepared = null
        base?.let { editor?.replaceText(it.text) }
        mutable.update { it.copy(step = EditStep.Editing(), dirty = false, message = null) }
    }

    private fun ask(reopen: Boolean) {
        discardReopens = reopen
        mutable.update { it.copy(confirmingDiscard = true) }
    }

    private fun open() {
        work?.cancel()
        work = viewModelScope.launch {
            mutable.update { it.copy(step = EditStep.Opening, attempt = it.attempt + 1, message = null, dirty = false) }
            when (val opened = useCases.openEdit(cluster, ref)) {
                is EditOpening.Opened -> {
                    base = opened.base
                    prepared = null
                    val existing = editor
                    if (existing == null) editor = editors.create(opened.base.text, ::changed) else existing.replaceText(opened.base.text)
                    savedState[OPENED_KEY] = true
                    mutable.update { it.copy(step = EditStep.Editing(), notices = EditNotices.of(opened.base), dirty = false) }
                }
                EditOpening.Truncated -> mutable.update { it.copy(step = EditStep.OpenFailed(null, truncated = true)) }
                is EditOpening.Failed -> mutable.update { it.copy(step = EditStep.OpenFailed(opened.failure)) }
            }
        }
    }

    /** The user changed the draft: a diff on screen is no longer the draft's, so it goes, and its receipt with it. */
    private fun changed() {
        val text = editor?.text ?: return
        // A check still running is for the text before this change: its answer would not be the draft's.
        if (state.value.step == EditStep.Checking) {
            work?.cancel()
            mutable.update { it.copy(step = EditStep.Editing(fromField = true)) }
        }
        val dirty = text != base?.text
        mutable.update { state ->
            val step = when (state.step) {
                is EditStep.Review, EditStep.NeedsWindow -> EditStep.Editing()
                else -> state.step
            }
            state.copy(step = step, dirty = dirty, message = if (step is EditStep.Editing) null else state.message)
        }
        if (state.value.step is EditStep.Editing) prepared = null
    }

    private fun review() {
        val base = base ?: return
        val editor = editor ?: return
        if (work?.isActive == true) return
        val text = editor.text
        work = viewModelScope.launch {
            // The problems of the last check go from the screen, and their marks in the text with them.
            editor.diagnostics = emptyList()
            mutable.update { it.copy(step = EditStep.Checking, attempt = it.attempt + 1, message = null) }
            when (val preparation = useCases.prepareEdit(cluster, base, text)) {
                is EditPreparation.Ready -> {
                    prepared = preparation.edit
                    editor.diagnostics = diagnostics(preparation.edit.hints)
                    preview(preparation.edit)
                }
                EditPreparation.Unchanged -> editing(message = EditMessage.UNCHANGED)
                is EditPreparation.Invalid -> {
                    editor.diagnostics = diagnostics(preparation.problems)
                    editing(EditStep.Editing(problems = preparation.problems))
                }
                is EditPreparation.Failed -> {
                    val failure = preparation.failure
                    if (failure is KubeFailure.Conflict && failure.reason == ConflictReason.Stale) {
                        editing(message = EditMessage.STALE_AT_PREPARE)
                    } else {
                        refused(failure)
                    }
                }
            }
        }
    }

    private suspend fun preview(edit: PreparedEdit) {
        mutable.update { it.copy(step = EditStep.Checking, attempt = it.attempt + 1) }
        when (val preview = useCases.previewEdit(cluster, edit)) {
            is EditPreview.Ready -> {
                val diff = withContext(computation) { diffOf(preview) }
                mutable.update { it.copy(step = EditStep.Review(preview, diff, hints = edit.hints)) }
            }
            EditPreview.RequiresWriteWindow -> mutable.update { it.copy(step = EditStep.NeedsWindow) }
            EditPreview.Stale -> conflict(edit)
            is EditPreview.Invalid -> refused(KubeFailure.Invalid(preview.causes))
            is EditPreview.Refused -> refused(preview.failure)
            is EditPreview.Rejected -> editing(EditStep.Editing(rejected = preview.reason))
            is EditPreview.NotFinished -> editing(message = EditMessage.NOT_FINISHED)
        }
    }

    private suspend fun conflict(edit: PreparedEdit) {
        when (val read = useCases.readEditConflict(cluster, edit)) {
            is Outcome.Success -> mutable.update {
                it.copy(step = EditStep.Conflict(read.value, read.value.overlaps.associate { overlap -> overlap.path to MergeSide.THEIRS }))
            }
            is Outcome.Failure -> refused(read.failure)
        }
    }

    /** Each cause at its line of the draft; a walk of the whole text, so off the main thread. */
    private suspend fun located(causes: List<InvalidCause>): List<LocatedCause> {
        val text = editor?.text.orEmpty()
        return withContext(computation) { causes.map { LocatedCause(it, YamlLocator.lineOf(text, it.field)) } }
    }

    /**
     * A refusal of the dry run or, [atSave], of the save. Field managers are listed and never forced: no force offered.
     * A webhook's or a policy's refusal is one refusal with its words and its causes below them, whatever its code, and
     * a 422 that names no field says so: never back in the editor without a word.
     */
    private suspend fun refused(failure: KubeFailure, atSave: Boolean = false) {
        val reason = (failure as? KubeFailure.Conflict)?.reason
        val step = when {
            reason is ConflictReason.FieldManagers -> {
                // Destructured: the architecture scan reads a `.fields` access as reflection.
                val (owners) = reason
                EditStep.Editing(owners = owners, atSave = atSave)
            }
            reason == ConflictReason.Unlisted -> EditStep.Editing(ownersUnlisted = true, atSave = atSave)
            failure is KubeFailure.Invalid && failure.causes.isNotEmpty() -> EditStep.Editing(
                causes = located(failure.causes),
                atSave = atSave,
            )
            failure is KubeFailure.AdmissionDenied -> EditStep.Editing(causes = located(failure.causes), refusal = failure, atSave = atSave)
            else -> EditStep.Editing(refusal = failure, atSave = atSave)
        }
        if (step.causes.isNotEmpty()) editor?.diagnostics = step.causes.mapNotNull { cause -> cause.line?.let { YamlDiagnostic(it) } }
        editing(step)
    }

    private fun editing(step: EditStep.Editing = EditStep.Editing(), message: EditMessage? = null) {
        mutable.update { it.copy(step = step, message = message) }
    }

    private fun openWindow() {
        val edit = prepared ?: return
        val inReview = state.value.step as? EditStep.Review
        if (work?.isActive == true) return
        work = viewModelScope.launch {
            when (useCases.requestWriteWindow(cluster)) {
                is WindowRequest.Opened -> if (inReview != null) {
                    // The same receipt confirms while it holds: back to the diff, no new dry run.
                    mutable.update { it.copy(step = inReview.copy(windowClosed = false), message = null) }
                } else {
                    preview(edit)
                }
                WindowRequest.Cancelled -> Unit
                WindowRequest.ProofRejected, is WindowRequest.Failed ->
                    mutable.update { it.copy(message = EditMessage.WINDOW_NOT_OPENED, prompts = it.prompts + 1) }
            }
        }
    }

    private fun confirm(confirmation: Confirmation) {
        val review = state.value.step as? EditStep.Review ?: return
        if (work?.isActive == true) return
        work = viewModelScope.launch {
            mutable.update { it.copy(step = EditStep.Saving, attempt = it.attempt + 1, message = null) }
            useCases.applyEdit(cluster, review.preview, confirmation).collect { progress ->
                when (progress) {
                    is WriteProgress.Confirmed, WriteProgress.Sending -> Unit
                    is WriteProgress.Finished -> finished(review, progress.result)
                    WriteProgress.RequiresWriteWindow ->
                        mutable.update { it.copy(step = review.copy(windowClosed = true), message = EditMessage.WINDOW_CLOSED) }
                    is WriteProgress.Rejected -> if (progress.reason == ActionGuard.DRY_RUN_AGAIN) {
                        prepared = null
                        editing(message = EditMessage.DRY_RUN_AGAIN)
                    } else {
                        editing(EditStep.Editing(rejected = progress.reason))
                    }
                    is WriteProgress.Refused -> if (progress.reason == Redemption.Reason.WINDOW_CLOSED) {
                        mutable.update { it.copy(step = review.copy(windowClosed = true), message = EditMessage.WINDOW_CLOSED) }
                    } else {
                        mutable.update { it.copy(step = review, message = notSentMessage(progress.reason)) }
                    }
                }
            }
        }
    }

    private suspend fun finished(review: EditStep.Review, result: WriteResult) {
        when (result) {
            is WriteResult.Accepted -> {
                val answer = result.answer
                val differences = if (answer == null) {
                    0
                } else {
                    withContext(computation) {
                        val base = review.preview.base
                        ObjectDiff.changes(review.preview.stored, answer.content, base.listKeys, Noise(base.statusSubresource))
                            .count { change -> change.path.steps.firstOrNull() != METADATA }
                    }
                }
                prepared = null
                mutable.update { it.copy(step = EditStep.Saved(differences, result.pending), dirty = false) }
            }
            is WriteResult.Failed -> when (val failure = result.failure) {
                is KubeFailure.Conflict -> if (failure.reason == ConflictReason.Stale) {
                    val edit = prepared
                    if (edit == null) editing(message = EditMessage.NOT_SENT_STALE) else conflict(edit)
                } else {
                    refused(failure, atSave = true)
                }
                else -> refused(failure, atSave = true)
            }
            is WriteResult.Unknown -> mutable.update { it.copy(step = EditStep.Unknown) }
            WriteResult.Lapsed -> mutable.update { it.copy(step = review, message = EditMessage.LAPSED) }
            WriteResult.LapsedAfterAttempt -> mutable.update { it.copy(step = review, message = EditMessage.LAPSED_AFTER_ATTEMPT) }
            WriteResult.TicketRefused -> mutable.update { it.copy(step = review, message = EditMessage.NOT_SENT_MISMATCH) }
            WriteResult.ServerChanged -> {
                prepared = null
                editing(message = EditMessage.SERVER_CHANGED)
            }
            is WriteResult.Unsupported -> editing(message = EditMessage.NOT_SENT_UNSUPPORTED)
        }
    }

    private fun rebase(overwrite: Boolean) {
        val step = state.value.step as? EditStep.Conflict ?: return
        if (work?.isActive == true) return
        val choices = if (overwrite) step.conflict.keepingMine() else step.choices
        work = viewModelScope.launch {
            mutable.update { it.copy(step = step.copy(rebasing = true)) }
            when (val outcome = useCases.rebaseEdit(cluster, step.conflict, choices)) {
                is RebaseOutcome.Rebased -> {
                    base = outcome.base
                    prepared = null
                    editor?.replaceText(outcome.text)
                    mutable.update {
                        it.copy(
                            step = EditStep.Editing(),
                            notices = EditNotices.of(outcome.base),
                            dirty = outcome.text != outcome.base.text,
                            message = if (outcome.keptMine) EditMessage.REBASED_MINE else EditMessage.REBASED,
                        )
                    }
                }
                is RebaseOutcome.MaskedValueChanged -> mutable.update { it.copy(step = step.copy(maskedChanged = outcome.paths)) }
                is RebaseOutcome.Failed -> mutable.update { it.copy(step = step, message = EditMessage.REBASE_FAILED) }
            }
        }
    }

    private fun toEditor() {
        mutable.update { it.copy(step = EditStep.Editing(), message = null) }
    }

    private fun diagnostics(problems: List<EditProblem>): List<YamlDiagnostic> =
        problems.mapNotNull { problem -> problem.line?.let { YamlDiagnostic(it, problem.column, blocking = problem.kind.blocking) } }

    private fun diffOf(preview: EditPreview.Ready): DiffModel {
        val noise = Noise(preview.base.statusSubresource)
        // A marker the screen draws as its masked-value label (MaskedLabel); a text value with it is quoted, so never alike.
        val masked: (Int?) -> String = { length -> MaskedLabel.marker(length) }
        val before = TreeText.lines(preview.base.content, noise, masked)
        val after = TreeText.lines(preview.stored, noise, masked)
        val all = LineDiff.folded(LineDiff.of(before, after))
        val shown = all.take(MAX_DIFF_LINES)
        return DiffModel(shown, LineDiff.sideBySide(shown), all.size - shown.size)
    }

    private companion object {
        const val OPENED_KEY = "edit.opened"
        const val VIEW_KEY = "edit.diffView"
        const val MAX_DIFF_LINES = 3_000
        val METADATA = ObjectPath.Step.Key("metadata")
    }
}

/** Why a confirmed save was not sent, in the user's words: each reason of the guard says what to do next. */
internal fun notSentMessage(reason: Redemption.Reason): EditMessage = when (reason) {
    Redemption.Reason.UNKNOWN_OR_USED, Redemption.Reason.NOT_YET_SENDABLE, Redemption.Reason.EXPIRED -> EditMessage.NOT_SENT_EXPIRED
    Redemption.Reason.CANCELLED -> EditMessage.NOT_SENT_LOCKED
    Redemption.Reason.MISMATCH -> EditMessage.NOT_SENT_MISMATCH
    Redemption.Reason.RISK_CHANGED -> EditMessage.NOT_SENT_RISK_CHANGED
    Redemption.Reason.WINDOW_CLOSED -> EditMessage.WINDOW_CLOSED
}
