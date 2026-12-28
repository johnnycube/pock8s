package io.github.johnnycube.pock8s.feature.clusters.add

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ImportRejection
import io.github.johnnycube.pock8s.domain.model.ImportResult
import io.github.johnnycube.pock8s.domain.model.ImportReview
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigLimits
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigPickers
import io.github.johnnycube.pock8s.feature.clusters.PickFailure
import io.github.johnnycube.pock8s.feature.clusters.PickResult
import io.github.johnnycube.pock8s.feature.clusters.SecretText
import io.github.johnnycube.pock8s.feature.clusters.SingleFlight
import io.github.johnnycube.pock8s.feature.clusters.common.DemoEntry
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The add-cluster flow: choose a source, load a kubeconfig from a file, a paste or a QR code, or type a cluster by
 * hand; review what the file holds; import; then confirm each server's CA and log in where needed.
 *
 * Secrets stay in memory: the domain's [ImportReview] (it holds the file's tokens and keys), the pasted text, the typed
 * token, key and client secret. None of them enters the [SavedStateHandle], a route or a log, and all of them are dropped
 * when the import is done, when the user leaves the flow and when the vault locks, because this ViewModel outlives the
 * lock screen. The saved state keeps the step, the plain fields of the manual form and the choices per context, so a
 * recreated screen or a restarted process keeps what the user typed and chose; a review lost with the process says so.
 *
 * The file and the QR code come from [pickers], which hand over a text only while the app is unlocked: a file picked
 * across a lock is read after the unlock, a code scanned at a lock is dropped. What they hand back reaches the state
 * only while the vault is unlocked, a second gate; a reading of the text that ends after the vault locked is dropped
 * here too, so no review of it waits behind the lock screen. One pick or scan runs at a time ([sources]).
 */
class AddClusterViewModel(
    private val savedState: SavedStateHandle,
    private val useCases: ClustersUseCases,
    private val navigator: Navigator,
    private val pickers: KubeconfigPickers = KubeconfigPickers.Unavailable,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private data class Model(
        val step: AddStep,
        val source: SourceKind?,
        val busy: Boolean = false,
        val notice: AddNotice? = null,
        val paste: PasteState = PasteState(),
        val manual: ManualForm,
        val showManualErrors: Boolean = false,
        val review: ImportReview? = null,
        val choices: Map<String, ContextChoice> = emptyMap(),
        val imported: List<ClusterId> = emptyList(),
        val rejected: Map<String, ImportRejection> = emptyMap(),
        val dropped: Int = 0,
        /** The last change of a text field that this model has heard. Never goes back, or the fields would wait for it. */
        val typed: Int = 0,
    ) {
        fun heard(edit: Int): Model = copy(typed = maxOf(typed, edit))
    }

    private val model = MutableStateFlow(restore())

    /** The file pick and the QR scan: a second tap while one runs starts nothing. */
    private val sources = SingleFlight()

    private val demo = DemoEntry(useCases, scope)

    /** The vault's last state, as this ViewModel heard it. */
    private var vaultLocked = false

    /** Only for the hint that a name is taken. A database that cannot be read must not end the app: the import reports it. */
    private val clusters = useCases.observeClusters().catch { emit(emptyList()) }

    /** The clusters were read and the demo is not one of them. */
    private val demoMissing = useCases.observeClusters()
        .map { all -> all.none { it.id.isDemo } }
        .catch { emit(false) }
        .onStart { emit(false) }

    val state: StateFlow<AddClusterState> = combine(
        model,
        clusters.onStart { emit(emptyList()) },
        demoMissing,
        demo.failed,
    ) { model, clusters, demoOffered, demoFailed ->
        AddClusterState(
            step = model.step,
            source = model.source,
            busy = model.busy,
            notice = model.notice,
            paste = model.paste,
            manual = model.manual,
            manualErrors = if (model.showManualErrors) model.manual.errors() else emptySet(),
            review = model.review?.let { ReviewRows.build(it, model.choices, names(clusters)) },
            result = resultRows(model, clusters),
            dropped = model.dropped,
            typed = model.typed,
            demoOffered = demoOffered,
            demoFailed = demoFailed,
        )
    }.stateIn(
        scope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        AddClusterState(step = model.value.step, typed = model.value.typed),
    )

    init {
        // Leaving the flow by any way (the dock, Home, system Back) drops what it holds.
        scope.launch {
            var wasInFlow = false
            navigator.stack.map { stack -> Route.ImportCluster in stack.routes }.distinctUntilChanged().collect { inFlow ->
                if (wasInFlow && !inFlow) reset()
                wasInFlow = inFlow
            }
        }
        scope.launch {
            useCases.observeVaultState().collect { vault ->
                vaultLocked = vault == VaultState.Locked
                if (vaultLocked) dropSecrets()
            }
        }
    }

    fun onIntent(intent: AddClusterIntent) {
        when (intent) {
            is AddClusterIntent.Choose -> choose(intent.source)
            AddClusterIntent.TryDemo -> demo.tapped()
            is AddClusterIntent.Picked -> picked(intent.source, intent.result)
            is AddClusterIntent.Paste -> {
                val paste = PasteState.of(intent.text)
                // Choices belong to the text they were made for: another kubeconfig starts from the suggestions again.
                if (paste.text != model.value.paste.text) clearChoices()
                update { it.copy(paste = paste, notice = null).heard(intent.edit) }
            }
            AddClusterIntent.SubmitPaste -> {
                val paste = model.value.paste
                if (paste.tooLarge) update { it.copy(notice = AddNotice.TooLarge) } else preview(paste.text.toSecret(), SourceKind.PASTE)
            }
            is AddClusterIntent.EditManual -> editManual(intent.edit) { it.with(intent.field, intent.value) }
            is AddClusterIntent.EditSecret -> editManual(intent.edit) { form ->
                form.copy(secrets = form.secrets.typed(intent.field, intent.value))
            }
            is AddClusterIntent.ManualEnvironment -> editManual { it.copy(environment = intent.environment).normalised() }
            is AddClusterIntent.ManualTlsChoice -> editManual { form ->
                val chosen = form.copy(tls = intent.tls, homelabAcknowledged = false)
                if (chosen.normalised() == chosen) chosen else form
            }
            is AddClusterIntent.ManualAuthChoice -> editManual { it.copy(auth = intent.auth).normalised() }
            is AddClusterIntent.AcknowledgeHomelab -> editManual { form ->
                form.copy(homelabAcknowledged = intent.acknowledged && form.tls != ManualTls.VERIFIED)
            }
            AddClusterIntent.SubmitManual -> submitManual()
            is AddClusterIntent.Select -> choice(intent.contextName) { it.copy(selected = intent.selected) }
            is AddClusterIntent.Rename -> choice(intent.contextName, intent.edit) { it.copy(name = ManualField.NAME.clean(intent.name)) }
            is AddClusterIntent.Recode -> choice(intent.contextName, intent.edit) { it.copy(code = ManualField.CODE.clean(intent.code)) }
            is AddClusterIntent.SetEnvironment -> choice(intent.contextName) { choice ->
                val row = row(intent.contextName)
                choice.copy(
                    environment = intent.environment,
                    optIns = HomelabRules.keep(choice.optIns, intent.environment, row?.sendsCredentials == true, row?.login == true),
                )
            }
            is AddClusterIntent.SetOptIn -> choice(intent.contextName) { choice ->
                val row = row(intent.contextName) ?: return@choice choice
                when {
                    !intent.enabled -> choice.copy(optIns = choice.optIns - intent.optIn)
                    intent.optIn !in row.requiredOptIns || row.optInBlock(intent.optIn) != null -> choice
                    // Opting in is choosing the context: there is nothing else to opt in for.
                    else -> choice.copy(optIns = choice.optIns + intent.optIn, selected = true)
                }
            }
            is AddClusterIntent.Share -> choice(intent.contextName) { it.copy(share = intent.share) }
            AddClusterIntent.Import -> import()
            is AddClusterIntent.OpenTrust -> navigator.drill(Route.ServerTrust(intent.id))
            is AddClusterIntent.OpenLogin -> navigator.drill(Route.ClusterLogin(intent.id))
            AddClusterIntent.Finish -> leave()
            AddClusterIntent.Back -> back()
            AddClusterIntent.DismissNotice -> update { it.copy(notice = null) }
            AddClusterIntent.OpenCameraSettings -> viewModelScope.launch {
                // Back from the settings with the camera allowed: the refusal no longer holds.
                if (pickers.openCameraSettings()) {
                    update { if (it.notice in CAMERA_REFUSED) it.copy(notice = null) else it }
                }
            }
        }
    }

    private fun choose(source: SourceKind) {
        when (source) {
            SourceKind.PASTE -> setStep(AddStep.PASTE, source)
            SourceKind.MANUAL -> setStep(AddStep.MANUAL, source)
            // The picker runs in this ViewModel's scope, so a rotation while it is open does not lose the result. One at a
            // time: a second tap while the picker, the camera's question or the scanner is open starts nothing.
            SourceKind.FILE, SourceKind.QR -> {
                if (model.value.busy) return
                sources.start(viewModelScope) {
                    clearChoices()
                    update { it.copy(notice = null) }
                    val result = try {
                        // "Reading" while the provider delivers the file: a slow one shows, and the sources wait for it.
                        if (source == SourceKind.FILE) pickers.pickFile(reading = { update { it.copy(busy = true) } }) else pickers.scanQr()
                    } finally {
                        update { it.copy(busy = false) }
                    }
                    picked(source, result)
                }
            }
        }
    }

    private fun picked(source: SourceKind, result: PickResult) {
        // A second gate after the pickers': what they hand back reaches this state only while the vault is unlocked, as
        // poctos's import takes it only inside `WhileUnlocked`. The notice that a lock cut a read off holds nothing of
        // the file and is what a lock gives, so it passes, to be read after the unlock.
        if (vaultLocked && result != PickResult.Failed(PickFailure.INTERRUPTED)) return
        when (result) {
            PickResult.Cancelled -> Unit
            is PickResult.Failed -> update { it.copy(notice = noticeOf(result.reason)) }
            is PickResult.Picked -> preview(result.content, source)
        }
    }

    private fun preview(content: SecretValue, source: SourceKind) {
        val text = content.reveal()
        // A QR code that breaks the text rules or does not read as a kubeconfig gets the scan's own reason.
        val scanned = source == SourceKind.QR
        val refused = when {
            text.length > KubeconfigLimits.MAX_CHARS -> AddNotice.TooLarge
            !KubeconfigLimits.isText(text) -> AddNotice.NotText
            else -> null
        }
        if (refused != null) return update { it.copy(notice = if (scanned) AddNotice.ScanNotKubeconfig else refused) }
        update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            val preview = useCases.previewKubeconfig(KubeconfigSource(content))
            // The vault locked while the text was read: its review must not wait behind the lock screen.
            if (vaultLocked) return@launch update { it.copy(busy = false, notice = AddNotice.ReviewLost) }
            when (preview) {
                is Outcome.Failure -> update {
                    val failure = preview.failure
                    val notice = when {
                        failure !is KubeFailure.InvalidKubeconfig -> AddNotice.Failed(failure)
                        scanned -> AddNotice.ScanNotKubeconfig
                        else -> AddNotice.NotKubeconfig
                    }
                    it.copy(busy = false, notice = notice)
                }
                is Outcome.Success -> {
                    val review = preview.value
                    if (review.candidates.isEmpty()) return@launch update { it.copy(busy = false, notice = AddNotice.NoContexts) }
                    val choices = review.candidates.associate { candidate ->
                        val name = candidate.context.contextName
                        name to (ContextChoice.fromSaved(savedState.get<List<String>>(choiceKey(name))) ?: ContextChoice.default(candidate))
                    }
                    update { it.copy(busy = false, review = review, choices = choices) }
                    setStep(AddStep.REVIEW, source)
                }
            }
        }
    }

    private fun row(contextName: String): ReviewRow? =
        model.value.review?.let { review ->
            ReviewRows.build(review, model.value.choices, emptySet()).rows.firstOrNull { it.contextName == contextName }
        }

    private fun choice(contextName: String, edit: Int = 0, change: (ContextChoice) -> ContextChoice) {
        val updated = model.value.choices[contextName]?.let(change)
        if (updated != null) savedState[choiceKey(contextName)] = updated.toSaved()
        update { now -> (if (updated == null) now else now.copy(choices = now.choices + (contextName to updated))).heard(edit) }
    }

    private fun import() {
        val current = model.value
        val review = current.review ?: return
        if (current.busy) return
        update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            val reviewState = ReviewRows.build(review, current.choices, names(clusters.first()))
            if (!reviewState.canImport) return@launch update { it.copy(busy = false) }
            when (val outcome = useCases.importKubeconfig(review, ReviewRows.decisions(reviewState))) {
                is Outcome.Failure -> update { it.copy(busy = false, notice = AddNotice.Failed(outcome.failure)) }
                is Outcome.Success -> done(outcome.value, dropped = reviewState.droppedCount)
            }
        }
    }

    private fun submitManual() {
        val form = model.value.manual
        if (form.errors().isNotEmpty()) return update { it.copy(showManualErrors = true) }
        if (model.value.busy) return
        update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            when (val outcome = useCases.addCluster(form.toDraft())) {
                is Outcome.Failure -> update { it.copy(busy = false, notice = AddNotice.Failed(outcome.failure)) }
                is Outcome.Success -> {
                    val rejection = outcome.value.rejected.values.firstOrNull()
                    if (rejection != null) {
                        update { it.copy(busy = false, notice = AddNotice.Rejected(rejection)) }
                    } else {
                        clearManual()
                        done(outcome.value, dropped = 0)
                    }
                }
            }
        }
    }

    private fun done(result: ImportResult, dropped: Int) {
        clearChoices()
        savedState[KEY_IMPORTED] = ArrayList(result.imported.map { it.value })
        update {
            it.copy(
                busy = false,
                review = null,
                choices = emptyMap(),
                paste = PasteState(),
                imported = result.imported,
                rejected = result.rejected,
                dropped = dropped,
            )
        }
        setStep(AddStep.DONE, model.value.source)
    }

    /**
     * One step back without losing the draft: the pasted text, the manual form and, for an unchanged paste, the review's
     * choices stay. A file or QR review goes back to the sources and its choices go with it. The first step and the
     * result leave the flow; going back from the result would offer to import the same clusters twice.
     */
    private fun back() {
        when (model.value.step) {
            AddStep.CHOOSE -> leave()
            AddStep.PASTE, AddStep.MANUAL -> setStep(AddStep.CHOOSE, null)
            AddStep.REVIEW -> {
                val pasted = model.value.source == SourceKind.PASTE
                update { it.copy(review = null, choices = emptyMap(), notice = null) }
                if (pasted) {
                    setStep(AddStep.PASTE, SourceKind.PASTE)
                } else {
                    clearChoices()
                    setStep(AddStep.CHOOSE, null)
                }
            }
            AddStep.DONE -> leave()
        }
    }

    private fun leave() {
        reset()
        if (!navigator.back()) navigator.navigate(Route.Home)
    }

    /** Back to the first step with nothing kept, in memory or in the saved state. */
    private fun reset() {
        demo.forget()
        savedState.keys().filter { it.startsWith(PREFIX) }.forEach { savedState.remove<Any>(it) }
        model.value = Model(step = AddStep.CHOOSE, source = null, manual = ManualForm(), typed = model.value.typed)
    }

    private fun dropSecrets() {
        update { current ->
            val manual = current.manual.copy(
                secrets = ManualSecrets(),
                values = current.manual.values.filterKeys { it.saved },
            )
            val lost = current.review != null
            current.copy(
                review = null,
                choices = emptyMap(),
                paste = PasteState(),
                manual = manual,
                step = if (lost) AddStep.CHOOSE else current.step,
                notice = if (lost) AddNotice.ReviewLost else current.notice,
            )
        }
        savedState[KEY_STEP] = model.value.step.name
    }

    private fun clearManual() {
        ManualField.entries.forEach { savedState.remove<String>(manualKey(it)) }
        update { it.copy(manual = ManualForm(), showManualErrors = false) }
    }

    private fun clearChoices() {
        savedState.keys().filter { it.startsWith(CHOICE_PREFIX) }.forEach { savedState.remove<Any>(it) }
    }

    private fun editManual(edit: Int = 0, change: (ManualForm) -> ManualForm) {
        update { it.copy(manual = change(it.manual), notice = null).heard(edit) }
        save(model.value.manual)
    }

    private fun setStep(step: AddStep, source: SourceKind?) {
        update { it.copy(step = step, source = source, notice = if (step == it.step) it.notice else null) }
        savedState[KEY_STEP] = step.name
        savedState[KEY_SOURCE] = source?.name
    }

    private inline fun update(change: (Model) -> Model) = model.update(change)

    private fun save(form: ManualForm) {
        ManualField.entries.filter { it.saved }.forEach { field -> savedState[manualKey(field)] = form.values[field] }
        savedState[KEY_CODE_EDITED] = form.codeEdited
        savedState[KEY_ENVIRONMENT] = form.environment.name
        savedState[KEY_TLS] = form.tls.name
        savedState[KEY_AUTH] = form.auth.name
        savedState[KEY_ACKNOWLEDGED] = form.homelabAcknowledged
    }

    private fun restore(): Model {
        val manual = ManualForm(
            values = ManualField.entries.filter { it.saved }
                .mapNotNull { field -> savedState.get<String>(manualKey(field))?.let { field to it } }
                .toMap()
                .let { if (ManualField.SCOPES in it) it else it + (ManualField.SCOPES to ManualForm.DEFAULT_SCOPES) },
            codeEdited = savedState.get<Boolean>(KEY_CODE_EDITED) ?: false,
            environment = savedState.get<String>(KEY_ENVIRONMENT)?.let { name -> Environment.entries.firstOrNull { it.name == name } }
                ?: Environment.LAB,
            tls = savedState.get<String>(KEY_TLS)?.let { name -> ManualTls.entries.firstOrNull { it.name == name } } ?: ManualTls.VERIFIED,
            auth = savedState.get<String>(KEY_AUTH)?.let { name -> ManualAuth.entries.firstOrNull { it.name == name } } ?: ManualAuth.TOKEN,
            homelabAcknowledged = savedState.get<Boolean>(KEY_ACKNOWLEDGED) ?: false,
        )
        val step = savedState.get<String>(KEY_STEP)?.let { name -> AddStep.entries.firstOrNull { it.name == name } } ?: AddStep.CHOOSE
        val source = savedState.get<String>(KEY_SOURCE)?.let { name -> SourceKind.entries.firstOrNull { it.name == name } }
        val imported = savedState.get<List<String>>(KEY_IMPORTED).orEmpty().map(::ClusterId)
        // The review held the file's secrets and was never saved: after a restart the file has to be loaded again.
        return if (step == AddStep.REVIEW) {
            Model(step = AddStep.CHOOSE, source = null, manual = manual, notice = AddNotice.ReviewLost)
        } else {
            Model(step = step, source = source, manual = manual, imported = imported)
        }
    }

    private fun names(clusters: List<ClusterConfig>): Set<String> = clusters.map { it.name.lowercase() }.toSet()

    private fun resultRows(model: Model, clusters: List<ClusterConfig>): List<ResultRow> {
        if (model.step != AddStep.DONE) return emptyList()
        val byId = clusters.associateBy { it.id }
        val imported = model.imported.mapNotNull { byId[it] }.map { config ->
            ResultRow.Imported(
                id = config.id,
                name = config.name,
                code = config.profile.code,
                environment = config.profile.environment,
                server = config.endpoint.server.url,
                needsTrust = (config.endpoint.tls as? TlsMode.Verified)?.let { it.pin == null } == true,
                needsLogin = config.auth is AuthRef.Oidc,
                insecure = config.insecure,
            )
        }
        return imported + model.rejected.map { (context, rejection) -> ResultRow.Rejected(context, rejection) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        val CAMERA_REFUSED: Set<AddNotice> = setOf(AddNotice.CameraDenied, AddNotice.CameraSettings)
        const val PREFIX = "add."
        const val CHOICE_PREFIX = "add.choice."
        const val KEY_STEP = "add.step"
        const val KEY_SOURCE = "add.source"
        const val KEY_IMPORTED = "add.imported"
        const val KEY_CODE_EDITED = "add.manual.codeEdited"
        const val KEY_ENVIRONMENT = "add.manual.environment"
        const val KEY_TLS = "add.manual.tls"
        const val KEY_AUTH = "add.manual.auth"
        const val KEY_ACKNOWLEDGED = "add.manual.acknowledged"

        fun manualKey(field: ManualField): String = "add.manual.${field.name}"

        fun choiceKey(contextName: String): String = "$CHOICE_PREFIX$contextName"
    }
}

/** What the screens say about a source that gave no text. */
internal fun noticeOf(reason: PickFailure): AddNotice = when (reason) {
    PickFailure.TOO_LARGE -> AddNotice.TooLarge
    PickFailure.NOT_TEXT -> AddNotice.NotText
    PickFailure.UNREADABLE -> AddNotice.Unreadable
    PickFailure.TIMED_OUT -> AddNotice.FileTimedOut
    PickFailure.BUSY -> AddNotice.FileBusy
    PickFailure.INTERRUPTED -> AddNotice.FileInterrupted
    PickFailure.CAMERA_DENIED -> AddNotice.CameraDenied
    PickFailure.CAMERA_SETTINGS -> AddNotice.CameraSettings
    PickFailure.CAMERA_UNAVAILABLE -> AddNotice.CameraUnavailable
    PickFailure.UNAVAILABLE -> AddNotice.SourceUnavailable
    PickFailure.SCAN_TOO_LARGE -> AddNotice.ScanTooLarge
    PickFailure.SCAN_NOT_KUBECONFIG -> AddNotice.ScanNotKubeconfig
}
