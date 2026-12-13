package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PreparedManifest
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.manifest.ApplyManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.ForceManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.LeaveFieldsToOwners
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestApplying
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestPreview
import io.github.johnnycube.pock8s.domain.usecase.manifest.PrepareManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.PreviewManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.ReadManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.RemoveServerFields
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.WindowRequest
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import io.github.johnnycube.pock8s.feature.detail.edit.DiffModel
import io.github.johnnycube.pock8s.feature.detail.edit.DiffView
import io.github.johnnycube.pock8s.feature.detail.edit.EditMessage
import io.github.johnnycube.pock8s.feature.detail.edit.LineDiff
import io.github.johnnycube.pock8s.feature.detail.edit.LocatedCause
import io.github.johnnycube.pock8s.feature.detail.edit.MaskedLabel
import io.github.johnnycube.pock8s.feature.detail.edit.TreeText
import io.github.johnnycube.pock8s.feature.detail.edit.YamlLocator
import io.github.johnnycube.pock8s.feature.detail.edit.notSentMessage
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDiagnostic
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditorFactory
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlMatch
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.input.FilePick
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.IntakeText
import io.github.johnnycube.pock8s.ui.input.TextCheck
import io.github.johnnycube.pock8s.ui.input.TextFilePicker
import io.github.johnnycube.pock8s.ui.input.TextIntake
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The use cases of the apply screen, provided by the app graph like the edit screen's. Every write goes through
 * [applyManifest] with a preview of [previewManifest] or [forceManifest] and the confirmation the sheet made for it;
 * [forceManifest] takes nothing but a conflict the domain made from a real 409.
 */
class ApplyUseCases(
    val readManifest: ReadManifest,
    val removeServerFields: RemoveServerFields,
    val observeClusters: ObserveClusters,
    val observeNamespaces: ObserveNamespaces,
    val observeVaultState: ObserveVaultState,
    val prepareManifest: PrepareManifest,
    val previewManifest: PreviewManifest,
    val forceManifest: ForceManifest,
    val leaveFieldsToOwners: LeaveFieldsToOwners,
    val applyManifest: ApplyManifest,
    val requestWriteWindow: RequestWriteWindow,
) {
    fun viewModel(
        args: ApplyArgs,
        navigator: Navigator,
        savedState: SavedStateHandle = SavedStateHandle(),
        editors: YamlEditorFactory = YamlEditorFactory.Sections,
        debounce: Duration = ApplyViewModel.DEBOUNCE,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        computation: CoroutineDispatcher = Dispatchers.Default,
    ): ApplyViewModel = ApplyViewModel(args, this, navigator, savedState, editors, debounce, scope, computation)
}

sealed interface ApplyIntent {
    /** The Paste button: [text] is what the clipboard held at the tap, null when it held no text. */
    class Paste(val text: String?) : ApplyIntent {
        override fun toString(): String = "Paste(${text?.length} chars)"
    }

    /** The Open file button, with the picker the app provides. */
    class OpenFile(val picker: TextFilePicker) : ApplyIntent

    data object StartEmpty : ApplyIntent

    data class Select(val index: Int) : ApplyIntent

    data object Previous : ApplyIntent

    data object Next : ApplyIntent

    /** A problem's row: its line (from 1) opens in the editor. */
    data class OpenLine(val line: Int) : ApplyIntent

    data object RemoveServerFields : ApplyIntent

    /** Reads the text again after a failed read. */
    data object Retry : ApplyIntent

    data class ChooseNamespace(val open: Boolean) : ApplyIntent

    /** The default namespace for objects that name none; null for none. */
    data class SetNamespace(val namespace: String?) : ApplyIntent

    data class ShowList(val open: Boolean) : ApplyIntent

    data object DismissNotice : ApplyIntent

    /**
     * Replace from clipboard or Replace from file, in the Objects step's menu: with text in the editor the screen asks
     * first; the confirmation's tap then reads the source (Paste or OpenFile) and the new text goes through the intake.
     */
    data class AskReplace(val source: ReplaceSource) : ApplyIntent

    data object Leave : ApplyIntent

    data object Discard : ApplyIntent

    data object KeepEditing : ApplyIntent

    /** Review the selected object: its check, its dry run and its diff; also "Preview again" and Ctrl+Enter. */
    data object Review : ApplyIntent

    data object OpenWindow : ApplyIntent

    /** The confirmation the sheet made for the diff on screen. */
    class Confirm(val confirmation: Confirmation) : ApplyIntent {
        override fun toString(): String = "Confirm"
    }

    /** Back from the review, the window's question or the conflict to the editor; the text is kept. */
    data object BackToEditor : ApplyIntent

    data class ShowDiff(val view: DiffView) : ApplyIntent

    /** The conflict's "Leave those fields to their owners": they go out of the text, visibly, and undo brings them back. */
    data object LeaveToOwners : ApplyIntent

    /** The conflict's "Take them over": a dry run with `force`, T3, whose review asks for the object's name. */
    data object Force : ApplyIntent

    /** After an unknown outcome: back to the editor, the object marked failed; nothing is sent again by itself. */
    data object DismissUnknown : ApplyIntent

    /** After process death: Settings, whose action log says which objects were applied before. */
    data object OpenSettings : ApplyIntent
}

/**
 * The apply screen of M4-8: the text comes in through the Paste button, Open file or Start empty, all through [intake];
 * the read gateway reads it into its objects and problems through [ReadManifest], again after every change, debounced,
 * on the cluster and default namespace of the screen; "Remove the server's fields" runs [RemoveServerFields] and puts
 * the result into the editor as one change the user can undo (step A4a).
 *
 * Review (A4b, design 4 and 5) takes one object at a time: [PrepareManifest] reads it and renders its body,
 * [PreviewManifest] dry-runs it and gives the diff and the receipt, and [ApplyManifest] sends exactly that preview with
 * the confirmation the sheet made for it. A field-manager conflict offers Leave ([LeaveFieldsToOwners]) and Force
 * ([ForceManifest], from the conflict only). Any change of the text drops the review and its receipt; a lapse, a closed
 * window or a confirmation that ran out returns to the same review, as on the edit screen. Each object's status holds
 * for its text as it was reviewed, so applied objects stay "applied" while the user goes on with the next one.
 *
 * The text is in [editor], in memory only, never in saved state: until step A6 seals them, a Secret's values
 * stand in it. Saved state says only that a manifest was open, the default namespace the user chose and whether the
 * object list is open; after the process died the screen says the manifest was not stored. A rotation keeps the
 * ViewModel and with it the text, its undo, the reading and the selection.
 *
 * A reading is shown only for the text it was made of: a change makes every object "not previewed" until the next
 * reading is in, and a read that a newer text overtook is dropped. A lock closes the cluster's session: a read stops
 * there and waits, and runs again by itself after the unlock, so its failure never shows.
 */
class ApplyViewModel(
    private val args: ApplyArgs,
    private val useCases: ApplyUseCases,
    private val navigator: Navigator,
    private val savedState: SavedStateHandle,
    private val editors: YamlEditorFactory,
    private val debounce: Duration,
    scope: CoroutineScope,
    private val computation: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel(scope) {
    private val cluster: ClusterId get() = args.cluster

    private val mutable = MutableStateFlow(
        ApplyState(
            defaultNamespace = if (savedState.contains(NAMESPACE_KEY)) savedState.get<String>(NAMESPACE_KEY) else args.namespace,
            listOpen = savedState.get<Boolean>(LIST_KEY) == true,
            diffView = savedState.get<String>(VIEW_KEY)?.let { saved -> DiffView.entries.firstOrNull { it.name == saved } } ?: DiffView.LIST,
            step = if (savedState.get<Boolean>(OPEN_KEY) == true) ApplyStep.NotStored else ApplyStep.Start,
        ),
    )
    val state: StateFlow<ApplyState> = mutable.asStateFlow()

    /** The manifest's text; null until a text entered. */
    var editor: YamlEditor? = null
        private set

    private var readJob: Job? = null
    private var namespaceJob: Job? = null
    private var removing: Job? = null
    private val vault = useCases.observeVaultState()

    /** The reading on screen, in memory only like the text it was made of; its documents are what a review prepares. */
    private var reading: ManifestReading? = null

    /** The review's work: the check, the dry run, the window, the apply, the leave. One at a time. */
    private var work: Job? = null

    /** What the window's question runs again once the window opened: the dry run that asked for it, and its manifest. */
    private var afterWindow: Pair<PreparedManifest, suspend () -> ManifestPreview>? = null

    /**
     * Each reviewed object's status, by its document's text and namespace, so a re-read keeps it while that document is
     * as it was reviewed. Memory only: the keys are text of the manifest.
     */
    private val statuses = HashMap<String, ObjectStatus>()

    init {
        viewModelScope.launch {
            useCases.observeClusters().collect { clusters ->
                val profile = clusters.firstOrNull { it.profile.id == cluster }?.profile ?: return@collect
                mutable.update { it.copy(target = ApplyTarget(profile.code, profile.name, profile.environment)) }
            }
        }
        viewModelScope.launch {
            var locked = vault.value == VaultState.Locked
            vault.collect { now ->
                when {
                    now == VaultState.Locked -> {
                        locked = true
                        // The sessions close with the lock: a running check or dry run ends as not finished; an apply
                        // already sent runs to its answer, which the gate gives.
                        val step = state.value.step
                        if (work?.isActive == true && (step is ApplyStep.Checking || step is ApplyStep.Conflict)) {
                            work?.cancel()
                            step.index?.let { outcome(ObjectOutcome(it, ObjectOutcome.Kind.NOT_FINISHED)) }
                        }
                        // The session closes with the lock, maybe a moment before the vault says so: the read stops, the
                        // text stays, and its failure is not shown; the unlock reads again.
                        if (readJob?.isActive == true || state.value.reading == Reading.FAILED) {
                            readJob?.cancel()
                            pending()
                        }
                    }
                    locked -> {
                        locked = false
                        if (editor != null && state.value.reading != Reading.CURRENT) read(Duration.ZERO)
                    }
                }
            }
        }
    }

    fun onIntent(intent: ApplyIntent) {
        when (intent) {
            is ApplyIntent.Paste -> {
                mutable.update { it.copy(confirmingReplace = null) }
                paste(intent.text)
            }
            is ApplyIntent.OpenFile -> {
                mutable.update { it.copy(confirmingReplace = null) }
                openFile(intent.picker)
            }
            is ApplyIntent.AskReplace -> mutable.update { it.copy(confirmingReplace = intent.source) }
            ApplyIntent.StartEmpty -> intake(EMPTY)
            is ApplyIntent.Select -> select(intent.index)
            ApplyIntent.Previous -> state.value.selected?.let { select(it - 1) }
            ApplyIntent.Next -> state.value.selected?.let { select(it + 1) }
            is ApplyIntent.OpenLine -> editor?.edit(intent.line - 1)
            ApplyIntent.RemoveServerFields -> removeServerFields()
            ApplyIntent.Retry -> if (editor != null) read(Duration.ZERO)
            is ApplyIntent.ChooseNamespace -> chooseNamespace(intent.open)
            is ApplyIntent.SetNamespace -> setNamespace(intent.namespace)
            is ApplyIntent.ShowList -> {
                savedState[LIST_KEY] = intent.open
                mutable.update { it.copy(listOpen = intent.open) }
            }
            ApplyIntent.DismissNotice -> mutable.update { it.copy(notice = null) }
            ApplyIntent.Leave -> when {
                // Back from the review, the window's question or the conflict returns to the text, as on the edit screen.
                // Back during the check ends it (review L7); an apply on its way cannot be called back.
                state.value.step.let {
                    it is ApplyStep.Review || it is ApplyStep.NeedsWindow || it is ApplyStep.Conflict || it is ApplyStep.Checking
                } -> toEditor()
                state.value.step is ApplyStep.Applying -> Unit
                state.value.step is ApplyStep.Unknown -> dismissUnknown()
                editor?.text?.isNotEmpty() == true && state.value.step != ApplyStep.Start && state.value.step != ApplyStep.NotStored ->
                    mutable.update { it.copy(confirmingLeave = true) }
                else -> navigator.back()
            }
            ApplyIntent.Discard -> {
                mutable.update { it.copy(confirmingLeave = false) }
                dropText()
                navigator.back()
            }
            ApplyIntent.KeepEditing -> mutable.update { it.copy(confirmingLeave = false, confirmingReplace = null) }
            ApplyIntent.Review -> review()
            ApplyIntent.OpenWindow -> openWindow()
            is ApplyIntent.Confirm -> confirm(intent.confirmation)
            ApplyIntent.BackToEditor -> toEditor()
            is ApplyIntent.ShowDiff -> {
                savedState[VIEW_KEY] = intent.view.name
                mutable.update { it.copy(diffView = intent.view) }
            }
            ApplyIntent.LeaveToOwners -> leaveToOwners()
            ApplyIntent.Force -> force()
            ApplyIntent.DismissUnknown -> dismissUnknown()
            ApplyIntent.OpenSettings -> navigator.navigate(Route.Settings)
        }
    }

    private fun paste(text: String?) {
        if (text.isNullOrEmpty()) {
            mutable.update { it.copy(notice = ApplyNotice.ClipboardEmpty) }
            return
        }
        when (val check = TextIntake.check(text)) {
            is TextCheck.Accepted -> intake(check.text)
            is TextCheck.Refused -> mutable.update { it.copy(notice = ApplyNotice.Refused(check.reason)) }
        }
    }

    private fun openFile(picker: TextFilePicker) {
        viewModelScope.launch {
            when (val pick = picker.pick()) {
                is FilePick.Picked -> intake(pick.text)
                FilePick.Cancelled -> Unit
                is FilePick.Refused -> mutable.update { it.copy(notice = ApplyNotice.Refused(pick.reason)) }
                is FilePick.Failed -> mutable.update {
                    it.copy(
                        notice = when (pick.reason) {
                            FilePickFailure.UNREADABLE -> ApplyNotice.FileUnreadable
                            FilePickFailure.UNAVAILABLE -> ApplyNotice.FileUnavailable
                            FilePickFailure.TIMED_OUT -> ApplyNotice.FileTimedOut
                            FilePickFailure.BUSY -> ApplyNotice.FileBusy
                            FilePickFailure.INTERRUPTED -> ApplyNotice.FileInterrupted
                        },
                    )
                }
            }
        }
    }

    /**
     * The one way a text enters the screen, from the clipboard, a file or as an empty document: checked by [TextIntake]
     * already. Step A6 seals a Secret's values here, before the text reaches the editor.
     */
    private fun intake(text: IntakeText) {
        work?.cancel()
        afterWindow = null
        statuses.clear()
        val existing = editor
        if (existing == null) editor = editors.create(text.value, ::changed) else existing.replaceText(text.value)
        // Only a manifest that holds text can be lost: an empty document after Start empty is not worth a notice.
        savedState[OPEN_KEY] = text.value.isNotEmpty()
        mutable.update {
            it.copy(
                step = ApplyStep.Objects,
                objects = emptyList(),
                textProblems = emptyList(),
                selected = null,
                unplaced = emptyList(),
                removedRuns = 0,
                notice = null,
                outcome = null,
                message = null,
            )
        }
        read(Duration.ZERO)
    }

    /**
     * The user changed the text: what is on screen is no longer its reading, and a review on screen is no longer the
     * text's, so it goes, and its receipt with it (design 5.3, S21). A check still running is for the text before.
     */
    private fun changed() {
        savedState[OPEN_KEY] = editor?.text?.isNotEmpty() == true
        val step = state.value.step
        if (step.index != null && step !is ApplyStep.Applying) {
            work?.cancel()
            afterWindow = null
        }
        mutable.update {
            it.copy(
                step = if (step.index != null && step !is ApplyStep.Applying) ApplyStep.Objects else step,
                unplaced = emptyList(),
                removedRuns = 0,
                notice = it.notice.takeUnless { n -> n is ApplyNotice.ServerFieldsRemoved },
                message = null,
                outcome = it.outcome?.takeIf { outcome -> outcome.kind == ObjectOutcome.Kind.FIELDS_LEFT },
            )
        }
        read(debounce)
    }

    /** Every object "not previewed", no problem shown as current, until the reading of the text as it is now comes in. */
    private fun pending() {
        editor?.diagnostics = emptyList()
        mutable.update { state ->
            state.copy(
                reading = Reading.PENDING,
                readFailure = null,
                objects = state.objects.map { it.copy(status = ObjectStatus.NotPreviewed, problems = emptyList()) },
                textProblems = emptyList(),
            )
        }
    }

    /** Reads the text as it stands after [wait], unless a newer change or a lock comes first; a read still running is dropped. */
    private fun read(wait: Duration) {
        val editor = editor ?: return
        readJob?.cancel()
        pending()
        // Started after it is stored: on an immediate dispatcher the body runs at once, and a change it sees (the user
        // typing while the read runs) must cancel this job, not the one before it.
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            delay(wait)
            // Nothing is read while the app is locked; the unlock reads again.
            vault.first { it == VaultState.Unlocked }
            val text = editor.text
            val namespace = state.value.defaultNamespace
            mutable.update { it.copy(reading = Reading.PENDING) }
            val result = useCases.readManifest(cluster, text, namespace)
            // A newer text or default overtook it, or the app locked while it ran: its answer is not the text's.
            if (editor.text != text || state.value.defaultNamespace != namespace || vault.value != VaultState.Unlocked) return@launch
            when (result) {
                is Outcome.Success -> show(result.value)
                is Outcome.Failure -> mutable.update { it.copy(reading = Reading.FAILED, readFailure = result.failure) }
            }
        }
        readJob = job
        job.start()
    }

    private fun show(reading: ManifestReading) {
        this.reading = reading
        val default = reading.defaultNamespace
        val objects = reading.documents.map { document ->
            val target = document.target
            val blocking = document.problems.count { it.kind.blocking }
            ManifestObject(
                index = document.index,
                kind = target?.kind?.kind,
                name = target?.name,
                namespace = target?.namespace,
                fromDefault = document.namespaceFromDefault,
                otherThanDefault = !document.namespaceFromDefault && target?.namespace != null && default != null &&
                    target.namespace != default,
                lines = document.lines,
                status = if (blocking > 0) ObjectStatus.Problems(blocking) else statuses[key(document)] ?: ObjectStatus.NotPreviewed,
                problems = document.problems,
            )
        }
        editor?.diagnostics = (reading.problems + reading.documents.flatMap { it.problems }).mapNotNull { problem ->
            problem.line?.let { YamlDiagnostic(it, problem.column, blocking = problem.kind.blocking) }
        }
        mutable.update { state ->
            state.copy(
                reading = Reading.CURRENT,
                readFailure = null,
                objects = objects,
                textProblems = reading.problems,
                selected = when {
                    objects.isEmpty() -> null
                    else -> state.selected?.coerceIn(0, objects.lastIndex) ?: 0
                },
            )
        }
    }

    /** Selects an object and brings its first line into view; also the jump from a problem to the object it names. */
    private fun select(index: Int) {
        val objects = state.value.objects
        if (index !in objects.indices) return
        // The list stays in view during a review, but the review is of one object: choosing another goes back to the text.
        if (state.value.step.index.let { it != null && it != index && state.value.step !is ApplyStep.Applying }) toEditor()
        mutable.update { it.copy(selected = index) }
        editor?.reveal(YamlMatch(objects[index].lines.first - 1, 0, 0))
    }

    private fun removeServerFields() {
        val editor = editor ?: return
        if (removing?.isActive == true || !state.value.serverFieldsFound) return
        val text = editor.text
        removing = viewModelScope.launch {
            when (val removed = useCases.removeServerFields(cluster, text)) {
                is Outcome.Success -> {
                    if (editor.text != text) return@launch
                    val done = removed.value
                    // One change the user can undo; the editor's callback reads the new text.
                    editor.removeLines(done.text, done.removed)
                    mutable.update {
                        it.copy(
                            unplaced = done.unplaced,
                            removedRuns = done.removed.size,
                            notice = ApplyNotice.ServerFieldsRemoved(done.removed.size),
                        )
                    }
                }
                is Outcome.Failure -> mutable.update { it.copy(notice = ApplyNotice.RemoveFailed(removed.failure)) }
            }
        }
    }

    /** The picker lists what the dock's picker lists, while it is open. */
    private fun chooseNamespace(open: Boolean) {
        namespaceJob?.cancel()
        mutable.update { it.copy(choosingNamespace = open) }
        if (open) {
            namespaceJob = viewModelScope.launch {
                useCases.observeNamespaces(cluster).collect { choices -> mutable.update { it.copy(namespaces = choices) } }
            }
        }
    }

    /**
     * A new default reads the text again: objects that name no namespace now go to it. A review, its window's question
     * or its conflict is of the object in the old default, so it goes (review M1), and so does the outcome above the text
     * (re-review L-b); while an apply is out, or its outcome is unknown, the default stays: the screen shows where that
     * object went. A typed name that is no namespace name, or the default the screen has, changes nothing.
     */
    private fun setNamespace(namespace: String?) {
        val step = state.value.step
        if (step is ApplyStep.Applying || step is ApplyStep.Unknown) {
            namespaceJob?.cancel()
            mutable.update { it.copy(choosingNamespace = false) }
            return
        }
        val chosen = namespace?.trim()?.ifEmpty { null }
        // A typed name the cluster could never hold is no default: the picker stays open and says why.
        if (chosen != null && !isNamespaceName(chosen)) return
        namespaceJob?.cancel()
        if (chosen == state.value.defaultNamespace) {
            mutable.update { it.copy(choosingNamespace = false) }
            return
        }
        if (step.index != null) {
            work?.cancel()
            afterWindow = null
        }
        savedState[NAMESPACE_KEY] = chosen
        val reviewing = step.index != null
        mutable.update {
            it.copy(
                defaultNamespace = chosen,
                choosingNamespace = false,
                step = if (reviewing) ApplyStep.Objects else it.step,
                outcome = null,
                message = if (reviewing) null else it.message,
            )
        }
        if (editor != null) read(Duration.ZERO)
    }

    /** The text is gone, not only off screen: no undo into it, should this ViewModel be shown again. */
    private fun dropText() {
        readJob?.cancel()
        removing?.cancel()
        work?.cancel()
        afterWindow = null
        statuses.clear()
        reading = null
        editor?.replaceText("")
        savedState[OPEN_KEY] = false
    }

    // The review (A4b) ---------------------------------------------------------------------------------------------

    /** The document's own lines and the namespace it goes to: what a status holds for. */
    private fun key(document: ManifestDocument): String {
        val lines = document.text.split('\n')
        val own = lines.subList((document.lines.first - 1).coerceIn(0, lines.size), document.lines.last.coerceIn(0, lines.size))
        return own.joinToString("\n") + "\u0000" + document.target?.namespace
    }

    private fun document(index: Int): ManifestDocument? {
        val reading = reading ?: return null
        // Only the reading of the text as it stands: a review of an older reading would prepare text no longer there.
        if (state.value.reading != Reading.CURRENT || reading.text != editor?.text) return null
        return reading.documents.getOrNull(index)
    }

    /**
     * [status] for [document], the one the preview or the apply was of (review M1): kept under its text and namespace, and
     * shown only while the reading on screen holds that same document. A default changed or text typed meanwhile is
     * another object, which keeps its own status.
     */
    private fun status(index: Int, status: ObjectStatus?, document: ManifestDocument) {
        val key = key(document)
        if (status == null) statuses.remove(key) else statuses[key] = status
        val current = reading?.documents?.getOrNull(index)
        if (state.value.reading != Reading.CURRENT || current == null || key(current) != key) return
        mutable.update { state ->
            state.copy(
                objects = state.objects.map { item ->
                    if (item.index != index || item.status is ObjectStatus.Problems) item else item.copy(status = status ?: ObjectStatus.NotPreviewed)
                },
            )
        }
    }

    private fun outcome(outcome: ObjectOutcome) {
        mutable.update { it.copy(step = ApplyStep.Objects, outcome = outcome, message = null) }
    }

    /** Back to the text from the unknown outcome; its words stay above the text, and its status in the list (review L1). */
    private fun dismissUnknown() {
        val step = state.value.step as? ApplyStep.Unknown ?: return
        outcome(ObjectOutcome(step.index, ObjectOutcome.Kind.UNKNOWN))
    }

    private fun toEditor() {
        if (state.value.step is ApplyStep.Applying || state.value.step is ApplyStep.Unknown) return
        work?.cancel()
        afterWindow = null
        mutable.update { it.copy(step = ApplyStep.Objects, message = null) }
    }

    private fun review() {
        val index = state.value.reviewing ?: state.value.selected ?: return
        val step = state.value.step
        // From the editor, or "Preview again" over a review, its window or its conflict; never twice at once.
        if (work?.isActive == true || step is ApplyStep.Applying || step is ApplyStep.Unknown) return
        if (step == ApplyStep.Objects && !state.value.canReview) return
        val document = document(index) ?: return
        work = viewModelScope.launch {
            mutable.update { it.copy(step = ApplyStep.Checking(index), outcome = null, message = null, selected = index) }
            when (val preparation = useCases.prepareManifest(cluster, document)) {
                is ManifestPreparation.Ready -> {
                    val manifest = preparation.manifest
                    preview(index, manifest) { useCases.previewManifest(cluster, manifest) }
                }
                is ManifestPreparation.Invalid -> {
                    status(index, null, document)
                    outcome(ObjectOutcome(index, ObjectOutcome.Kind.INVALID, problems = preparation.problems))
                }
                is ManifestPreparation.Failed -> {
                    val failure = preparation.failure
                    if (failure is KubeFailure.Conflict && failure.reason == ConflictReason.Stale) {
                        outcome(ObjectOutcome(index, ObjectOutcome.Kind.STALE))
                    } else {
                        refused(index, failure, document, preparing = true)
                    }
                }
            }
        }
    }

    /** Runs [dryRun] (a preview or a forced one) and shows what it gave; the window's question runs it again. */
    private suspend fun preview(index: Int, manifest: PreparedManifest, dryRun: suspend () -> ManifestPreview) {
        mutable.update { it.copy(step = ApplyStep.Checking(index)) }
        val document = manifest.document
        val preview = dryRun()
        // The app locked while the dry run ran: its sessions closed, and its receipt died with the lock (design 8).
        if (vault.value == VaultState.Locked) return outcome(ObjectOutcome(index, ObjectOutcome.Kind.NOT_FINISHED))
        when (preview) {
            is ManifestPreview.Ready -> {
                val diff = withContext(computation) { diffOf(preview) }
                afterWindow = null
                status(index, if (preview.manifest.isNew) ObjectStatus.New else ObjectStatus.Changes(preview.diff.entries.size), document)
                mutable.update { it.copy(step = ApplyStep.Review(index, preview, diff, manifest.hints), outcome = null, message = null) }
            }
            ManifestPreview.NoChange -> {
                status(index, ObjectStatus.NoChange, document)
                outcome(ObjectOutcome(index, ObjectOutcome.Kind.NO_CHANGE))
            }
            ManifestPreview.RequiresWriteWindow -> {
                afterWindow = manifest to dryRun
                mutable.update { it.copy(step = ApplyStep.NeedsWindow(index)) }
            }
            ManifestPreview.Stale -> outcome(ObjectOutcome(index, ObjectOutcome.Kind.STALE))
            ManifestPreview.ExistsNow -> outcome(ObjectOutcome(index, ObjectOutcome.Kind.EXISTS_NOW))
            is ManifestPreview.Conflict -> {
                status(index, ObjectStatus.Conflict, document)
                mutable.update { it.copy(step = ApplyStep.Conflict(index, preview.conflict), outcome = null, message = null) }
            }
            is ManifestPreview.Invalid -> refused(index, KubeFailure.Invalid(preview.causes), document)
            is ManifestPreview.Refused -> refused(index, preview.failure, document)
            is ManifestPreview.Rejected -> {
                status(index, ObjectStatus.Failed, document)
                outcome(ObjectOutcome(index, ObjectOutcome.Kind.REJECTED, rejected = preview.reason))
            }
            is ManifestPreview.NotFinished -> outcome(ObjectOutcome(index, ObjectOutcome.Kind.NOT_FINISHED))
        }
    }

    /**
     * A refusal of the dry run or, [atApply], of the apply. A 409 that names no field is no conflict to force; a
     * webhook's or a policy's refusal is one refusal, whatever its code; a 403 of the channel's `get` before an apply of a
     * new object says it needs that `get`; a missing namespace that the manifest makes says which document makes it.
     */
    private suspend fun refused(
        index: Int,
        failure: KubeFailure,
        document: ManifestDocument,
        atApply: Boolean = false,
        preparing: Boolean = false,
    ) {
        val reason = (failure as? KubeFailure.Conflict)?.reason
        if (reason == ConflictReason.Unlisted || reason is ConflictReason.FieldManagers) {
            status(index, ObjectStatus.Conflict, document)
            outcome(ObjectOutcome(index, ObjectOutcome.Kind.UNLISTED, atApply = atApply))
            return
        }
        status(index, ObjectStatus.Failed, document)
        val kind = when {
            // The gateway's read for the diff, or the channel's check that a new object is still new (review L4).
            failure is KubeFailure.Forbidden && failure.query.verb == "get" ->
                if (preparing) ObjectOutcome.Kind.NEEDS_GET_TO_SHOW else ObjectOutcome.Kind.NEEDS_GET
            // An apply creates a missing object, so its 404 is the namespace's; the channel names it (M4-8 A5).
            failure is KubeFailure.NotFound && (document.namespaceDocument != null || failure.ref?.kind == GroupKind.NAMESPACE) ->
                ObjectOutcome.Kind.NAMESPACE_MISSING
            else -> ObjectOutcome.Kind.REFUSED
        }
        val causes = when (failure) {
            is KubeFailure.Invalid -> located(failure.causes, document)
            is KubeFailure.AdmissionDenied -> located(failure.causes, document)
            else -> emptyList()
        }
        outcome(ObjectOutcome(index, kind, failure = failure, causes = causes, atApply = atApply, namespaceDocument = document.namespaceDocument))
    }

    /** Each cause at its line of the whole text; a walk of the document, so off the main thread. */
    private suspend fun located(causes: List<InvalidCause>, document: ManifestDocument): List<LocatedCause> {
        val lines = document.text.split('\n')
        val first = (document.lines.first - 1).coerceIn(0, lines.size)
        val own = lines.subList(first, document.lines.last.coerceIn(first, lines.size)).joinToString("\n")
        return withContext(computation) {
            causes.map { cause -> LocatedCause(cause, YamlLocator.lineOf(own, cause.field)?.let { it + first }) }
        }
    }

    private fun openWindow() {
        val step = state.value.step
        val index = step.index ?: return
        if (work?.isActive == true) return
        val review = step as? ApplyStep.Review
        val again = afterWindow
        if (review == null && (step !is ApplyStep.NeedsWindow || again == null)) return
        work = viewModelScope.launch {
            when (useCases.requestWriteWindow(cluster)) {
                is WindowRequest.Opened -> if (review != null) {
                    // The same receipt confirms while it holds (design 5.3): back to the diff, no new dry run.
                    mutable.update { it.copy(step = review.closed(false), message = null) }
                } else if (again != null) {
                    // The dry run that asked for the window, again, unless the text changed meanwhile.
                    if (document(index) == null) toEditor() else preview(index, again.first, again.second)
                }
                WindowRequest.Cancelled -> Unit
                WindowRequest.ProofRejected, is WindowRequest.Failed -> if (review != null) {
                    mutable.update { it.copy(message = EditMessage.WINDOW_NOT_OPENED) }
                } else {
                    outcome(ObjectOutcome(index, ObjectOutcome.Kind.WINDOW_NOT_OPENED))
                }
            }
        }
    }

    /** Sends exactly the preview on screen with the confirmation the sheet made for it; one send per review. */
    private fun confirm(confirmation: Confirmation) {
        val review = state.value.step as? ApplyStep.Review ?: return
        if (work?.isActive == true) return
        val index = review.index
        val document = review.preview.manifest.document
        work = viewModelScope.launch {
            mutable.update { it.copy(step = ApplyStep.Applying(index), message = null, outcome = null) }
            useCases.applyManifest(cluster, review.preview, confirmation).collect { applying ->
                when (applying) {
                    is ManifestApplying.Sending -> Unit
                    is ManifestApplying.Applied -> applied(index, review, applying)
                    ManifestApplying.Stale -> outcome(ObjectOutcome(index, ObjectOutcome.Kind.STALE, atApply = true))
                    ManifestApplying.ExistsNow -> outcome(ObjectOutcome(index, ObjectOutcome.Kind.EXISTS_NOW, atApply = true))
                    is ManifestApplying.Conflict -> {
                        status(index, ObjectStatus.Conflict, document)
                        mutable.update { it.copy(step = ApplyStep.Conflict(index, applying.conflict)) }
                    }
                    is ManifestApplying.Ended -> ended(index, review, document, applying.progress)
                }
            }
        }
    }

    private fun applied(index: Int, review: ApplyStep.Review, applied: ManifestApplying.Applied) {
        status(index, ObjectStatus.Applied, review.preview.manifest.document)
        val kind = when {
            applied.appearedSincePreview -> ObjectOutcome.Kind.APPLIED_APPEARED
            applied.result.pending -> ObjectOutcome.Kind.APPLIED_PENDING
            else -> ObjectOutcome.Kind.APPLIED
        }
        outcome(ObjectOutcome(index, kind))
        // A definition applied may serve a kind the text uses: read the text again, so objects not yet checked are
        // checked against it (the gateway refreshes discovery for it). Applied objects keep their status.
        if (review.preview.manifest.ref.kind == GroupKind.CUSTOM_RESOURCE_DEFINITION) read(Duration.ZERO)
    }

    private suspend fun ended(index: Int, review: ApplyStep.Review, document: ManifestDocument, progress: WriteProgress) {
        when (progress) {
            is WriteProgress.Finished -> when (val result = progress.result) {
                is WriteResult.Accepted -> Unit
                is WriteResult.Failed -> refused(index, result.failure, document, atApply = true)
                is WriteResult.Unknown -> {
                    status(index, ObjectStatus.Unknown, document)
                    mutable.update { it.copy(step = ApplyStep.Unknown(index)) }
                }
                WriteResult.Lapsed -> mutable.update { it.copy(step = review, message = EditMessage.LAPSED) }
                WriteResult.TicketRefused -> mutable.update { it.copy(step = review, message = EditMessage.NOT_SENT_MISMATCH) }
                WriteResult.ServerChanged -> outcome(ObjectOutcome(index, ObjectOutcome.Kind.SERVER_CHANGED))
                is WriteResult.Unsupported -> outcome(ObjectOutcome(index, ObjectOutcome.Kind.NOT_SENT_UNSUPPORTED))
            }
            WriteProgress.RequiresWriteWindow ->
                mutable.update { it.copy(step = review.closed(true), message = EditMessage.WINDOW_CLOSED) }
            is WriteProgress.Rejected -> if (progress.reason == ActionGuard.DRY_RUN_AGAIN) {
                outcome(ObjectOutcome(index, ObjectOutcome.Kind.DRY_RUN_AGAIN))
            } else {
                status(index, ObjectStatus.Failed, document)
                outcome(ObjectOutcome(index, ObjectOutcome.Kind.REJECTED, rejected = progress.reason))
            }
            is WriteProgress.Refused -> if (progress.reason == Redemption.Reason.WINDOW_CLOSED) {
                mutable.update { it.copy(step = review.closed(true), message = EditMessage.WINDOW_CLOSED) }
            } else {
                mutable.update { it.copy(step = review, message = notSentMessage(progress.reason)) }
            }
            is WriteProgress.Confirmed, WriteProgress.Sending -> Unit
        }
    }

    /** Takes the conflict's fields out of the text as one change the user can undo; the text is then reviewed again. */
    private fun leaveToOwners() {
        val step = state.value.step as? ApplyStep.Conflict ?: return
        val editor = editor ?: return
        if (work?.isActive == true) return
        val text = editor.text
        work = viewModelScope.launch {
            mutable.update { it.copy(step = ApplyStep.Conflict(step.index, step.conflict, leaving = true)) }
            when (val left = useCases.leaveFieldsToOwners(cluster, step.conflict)) {
                is Outcome.Success -> {
                    if (editor.text != text) return@launch toEditor()
                    val done = left.value
                    mutable.update { it.copy(step = ApplyStep.Objects) }
                    // One change the user can undo; the editor's callback drops what was on screen and reads the new text.
                    editor.removeLines(done.text, done.removed)
                    mutable.update {
                        it.copy(
                            removedRuns = done.removed.size,
                            outcome = ObjectOutcome(step.index, ObjectOutcome.Kind.FIELDS_LEFT, unplacedFields = done.unplaced),
                        )
                    }
                }
                is Outcome.Failure -> mutable.update {
                    it.copy(step = ApplyStep.Objects, outcome = ObjectOutcome(step.index, ObjectOutcome.Kind.LEAVE_FAILED, failure = left.failure))
                }
            }
        }
    }

    /** A dry run with `force`, from the conflict on screen only: its review names the fields and asks the name. */
    private fun force() {
        val step = state.value.step as? ApplyStep.Conflict ?: return
        if (work?.isActive == true || step.leaving) return
        val conflict = step.conflict
        work = viewModelScope.launch {
            preview(step.index, conflict.manifest) { useCases.forceManifest(cluster, conflict) }
        }
    }

    /** The diff's lines: the live object (an empty one for a new object) against what the server will store. */
    private fun diffOf(preview: ManifestPreview.Ready): DiffModel {
        val manifest = preview.manifest
        val live = manifest.live
        val noise = Noise(manifest.statusSubresource || live?.statusSubresource == true, newObject = live == null)
        val masked: (Int?) -> String = { length -> MaskedLabel.marker(length) }
        val before = live?.content?.let { TreeText.lines(it, noise, masked) }.orEmpty()
        val after = TreeText.lines(preview.stored, noise, masked)
        val all = LineDiff.folded(LineDiff.of(before, after))
        val shown = all.take(MAX_DIFF_LINES)
        return DiffModel(shown, LineDiff.sideBySide(shown), all.size - shown.size)
    }

    companion object {
        /** How long typing may pause before the text is read again; a read on every keystroke would cost the cluster. */
        val DEBOUNCE: Duration = 600.milliseconds

        internal const val OPEN_KEY = "apply.open"
        internal const val NAMESPACE_KEY = "apply.namespace"
        internal const val LIST_KEY = "apply.list"
        internal const val VIEW_KEY = "apply.diffView"
        private const val MAX_DIFF_LINES = 3_000

        private val EMPTY: IntakeText = (TextIntake.check("") as TextCheck.Accepted).text

        private val NAMESPACE_NAME = Regex("[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?")

        /** Whether [name] can name a namespace: a DNS label of RFC 1123, at most 63 characters, as the API server checks. */
        internal fun isNamespaceName(name: String): Boolean = NAMESPACE_NAME.matches(name)
    }
}
