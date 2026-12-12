package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.manifest.ReadManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.RemoveServerFields
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDiagnostic
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditorFactory
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlMatch
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.ui.input.FilePick
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.IntakeText
import io.github.johnnycube.pock8s.ui.input.TextCheck
import io.github.johnnycube.pock8s.ui.input.TextFilePicker
import io.github.johnnycube.pock8s.ui.input.TextIntake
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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** The use cases of the apply screen, provided by the app graph like the edit screen's. */
class ApplyUseCases(
    val readManifest: ReadManifest,
    val removeServerFields: RemoveServerFields,
    val observeClusters: ObserveClusters,
    val observeNamespaces: ObserveNamespaces,
    val observeVaultState: ObserveVaultState,
) {
    fun viewModel(
        args: ApplyArgs,
        navigator: Navigator,
        savedState: SavedStateHandle = SavedStateHandle(),
        editors: YamlEditorFactory = YamlEditorFactory.Sections,
        debounce: Duration = ApplyViewModel.DEBOUNCE,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): ApplyViewModel = ApplyViewModel(args, this, navigator, savedState, editors, debounce, scope)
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
}

/**
 * The apply screen of M4-8 up to "ready for review" (step A4a): the text comes in through the Paste button, Open file or
 * Start empty, all through [intake]; the read gateway reads it into its objects and problems through [ReadManifest],
 * again after every change, debounced, on the cluster and default namespace of the screen; "Remove the server's fields"
 * runs [RemoveServerFields] and puts the result into the editor as one change the user can undo.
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
) : ViewModel(scope) {
    private val cluster: ClusterId get() = args.cluster

    private val mutable = MutableStateFlow(
        ApplyState(
            defaultNamespace = if (savedState.contains(NAMESPACE_KEY)) savedState.get<String>(NAMESPACE_KEY) else args.namespace,
            listOpen = savedState.get<Boolean>(LIST_KEY) == true,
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
            ApplyIntent.Leave -> if (editor?.text?.isNotEmpty() == true && state.value.step == ApplyStep.Objects) {
                mutable.update { it.copy(confirmingLeave = true) }
            } else {
                navigator.back()
            }
            ApplyIntent.Discard -> {
                mutable.update { it.copy(confirmingLeave = false) }
                dropText()
                navigator.back()
            }
            ApplyIntent.KeepEditing -> mutable.update { it.copy(confirmingLeave = false, confirmingReplace = null) }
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
            )
        }
        read(Duration.ZERO)
    }

    /** The user changed the text: what is on screen is no longer its reading. */
    private fun changed() {
        savedState[OPEN_KEY] = editor?.text?.isNotEmpty() == true
        mutable.update { it.copy(unplaced = emptyList(), removedRuns = 0, notice = it.notice.takeUnless { n -> n is ApplyNotice.ServerFieldsRemoved }) }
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
                status = if (blocking > 0) ObjectStatus.Problems(blocking) else ObjectStatus.NotPreviewed,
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

    /** A new default reads the text again: objects that name no namespace now go to it. */
    private fun setNamespace(namespace: String?) {
        namespaceJob?.cancel()
        val chosen = namespace?.trim()?.ifEmpty { null }
        savedState[NAMESPACE_KEY] = chosen
        val changed = chosen != state.value.defaultNamespace
        mutable.update { it.copy(defaultNamespace = chosen, choosingNamespace = false) }
        if (changed && editor != null) read(Duration.ZERO)
    }

    /** The text is gone, not only off screen: no undo into it, should this ViewModel be shown again. */
    private fun dropText() {
        readJob?.cancel()
        removing?.cancel()
        editor?.replaceText("")
        savedState[OPEN_KEY] = false
    }

    companion object {
        /** How long typing may pause before the text is read again; a read on every keystroke would cost the cluster. */
        val DEBOUNCE: Duration = 600.milliseconds

        internal const val OPEN_KEY = "apply.open"
        internal const val NAMESPACE_KEY = "apply.namespace"
        internal const val LIST_KEY = "apply.list"

        private val EMPTY: IntakeText = (TextIntake.check("") as TextCheck.Accepted).text
    }
}
