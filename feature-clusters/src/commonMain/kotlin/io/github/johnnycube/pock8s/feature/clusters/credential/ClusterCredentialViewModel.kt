package io.github.johnnycube.pock8s.feature.clusters.credential

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.usecase.cluster.RestoreCredential
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigLimits
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigPickers
import io.github.johnnycube.pock8s.feature.clusters.PickFailure
import io.github.johnnycube.pock8s.feature.clusters.PickResult
import io.github.johnnycube.pock8s.feature.clusters.SecretText
import io.github.johnnycube.pock8s.feature.clusters.SingleFlight
import io.github.johnnycube.pock8s.feature.clusters.add.AddNotice
import io.github.johnnycube.pock8s.feature.clusters.add.MAX_SECRET
import io.github.johnnycube.pock8s.feature.clusters.add.PasteState
import io.github.johnnycube.pock8s.feature.clusters.add.noticeOf
import io.github.johnnycube.pock8s.feature.clusters.common.AuthKind
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class ClusterCredentialState(
    val cluster: ClusterSummary? = null,
    val loaded: Boolean = false,
    val busy: Boolean = false,
    val notice: AddNotice? = null,
    val paste: PasteState = PasteState(),
    val token: SecretText = SecretText(),
    /** What was put into the token's field was over the limit; nothing of it is kept. */
    val tokenTooLarge: Boolean = false,
    /** The contexts of the kubeconfig to choose from, when none is the one the cluster came from. */
    val contexts: List<String> = emptyList(),
    /** The last change of the two text fields that this state knows of (`rememberFieldText`). */
    val typed: Int = 0,
) {
    /** A cluster whose credential is typed or imported; an OIDC cluster logs in, one over http has none. */
    val applies: Boolean get() = cluster?.auth == AuthKind.TOKEN || cluster?.auth == AuthKind.CLIENT_CERTIFICATE
}

sealed interface ClusterCredentialIntent {
    data object OpenFile : ClusterCredentialIntent

    data object ScanQr : ClusterCredentialIntent

    /** [edit] is the field's number of the change, here and in [EditToken]. */
    data class Paste(val text: String, val edit: Int = 0) : ClusterCredentialIntent {
        override fun toString(): String = "Paste(***)"
    }

    data object SubmitPaste : ClusterCredentialIntent

    data class EditToken(val text: String, val edit: Int = 0) : ClusterCredentialIntent {
        override fun toString(): String = "EditToken(***)"
    }

    data object SubmitToken : ClusterCredentialIntent

    /** The answer to [ClusterCredentialState.contexts]. */
    data class ChooseContext(val name: String) : ClusterCredentialIntent

    data object OpenCameraSettings : ClusterCredentialIntent

    data object DismissNotice : ClusterCredentialIntent

    data object Back : ClusterCredentialIntent
}

/**
 * Gives a cluster the token or client certificate its vault entry lost (`RestoreCredential`), from a kubeconfig or typed in.
 * What is pasted, picked and typed is secret: held in memory only, never in saved state, and dropped when the vault locks,
 * as the add flow does. Once stored it returns to the screen before, which connects by itself.
 */
class ClusterCredentialViewModel(
    private val cluster: ClusterId,
    private val useCases: ClustersUseCases,
    private val navigator: Navigator,
    private val pickers: KubeconfigPickers = KubeconfigPickers.Unavailable,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private data class Local(
        val busy: Boolean = false,
        val notice: AddNotice? = null,
        val paste: PasteState = PasteState(),
        val token: SecretText = SecretText(),
        val tokenTooLarge: Boolean = false,
        val contexts: List<String> = emptyList(),
        /** The kubeconfig that [contexts] come from. */
        val source: KubeconfigSource? = null,
        /** Never goes back, or the fields would wait for it: also not when what they hold is dropped. */
        val typed: Int = 0,
    ) {
        fun heard(edit: Int): Local = copy(typed = maxOf(typed, edit))
    }

    private val local = MutableStateFlow(Local())

    /** One pick, scan or save at a time. */
    private val work = SingleFlight()
    private var vaultLocked = false

    val state: StateFlow<ClusterCredentialState> =
        combine(local, useCases.observeClusters().catch { emit(emptyList()) }) { local, all ->
            ClusterCredentialState(
                cluster = all.firstOrNull { it.id == cluster }?.let(ClusterSummary::of),
                loaded = true,
                busy = local.busy,
                notice = local.notice,
                paste = local.paste,
                token = local.token,
                tokenTooLarge = local.tokenTooLarge,
                contexts = local.contexts,
                typed = local.typed,
            )
        }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ClusterCredentialState())

    init {
        scope.launch {
            useCases.observeVaultState().collect { vault ->
                vaultLocked = vault == VaultState.Locked
                if (vaultLocked) local.update { Local(busy = it.busy, notice = it.notice, typed = it.typed) }
            }
        }
    }

    fun onIntent(intent: ClusterCredentialIntent) {
        when (intent) {
            ClusterCredentialIntent.OpenFile ->
                pick(scanned = false) { pickers.pickFile(reading = { local.update { it.copy(busy = true) } }) }
            ClusterCredentialIntent.ScanQr -> pick(scanned = true) { pickers.scanQr() }
            is ClusterCredentialIntent.Paste -> {
                val paste = PasteState.of(intent.text)
                local.update { it.copy(paste = paste, contexts = emptyList(), source = null).heard(intent.edit) }
            }
            ClusterCredentialIntent.SubmitPaste -> {
                val paste = local.value.paste
                if (paste.text.isBlank || paste.tooLarge) return
                work.start(viewModelScope) { read(paste.text.toSecret(), scanned = false) }
            }
            is ClusterCredentialIntent.EditToken -> {
                val tooLarge = intent.text.length > MAX_SECRET
                val token = if (tooLarge) SecretText() else SecretText(intent.text)
                local.update { it.copy(token = token, tokenTooLarge = tooLarge).heard(intent.edit) }
            }
            ClusterCredentialIntent.SubmitToken -> {
                // A copied token often brings a line break along.
                val token = local.value.token.value.trim()
                if (token.isEmpty()) return
                work.start(viewModelScope) { store { useCases.restoreCredential.token(cluster, SecretValue(token)) } }
            }
            is ClusterCredentialIntent.ChooseContext -> {
                val source = local.value.source ?: return
                work.start(viewModelScope) { store(source) { useCases.restoreCredential.fromKubeconfig(cluster, source, intent.name) } }
            }
            ClusterCredentialIntent.OpenCameraSettings -> viewModelScope.launch {
                // Back from the settings with the camera allowed: the refusal no longer holds.
                if (pickers.openCameraSettings()) local.update { it.copy(notice = null) }
            }
            ClusterCredentialIntent.DismissNotice -> local.update { it.copy(notice = null) }
            ClusterCredentialIntent.Back -> leave()
        }
    }

    private fun pick(scanned: Boolean, source: suspend () -> PickResult) {
        work.start(viewModelScope) {
            local.update { it.copy(notice = null, contexts = emptyList(), source = null) }
            val result = try {
                source()
            } finally {
                local.update { it.copy(busy = false) }
            }
            // As in the add flow: a content reaches this state only while the vault is unlocked; that a lock cut the read off
            // is told after the unlock.
            if (vaultLocked && result != PickResult.Failed(PickFailure.INTERRUPTED)) return@start
            when (result) {
                PickResult.Cancelled -> Unit
                is PickResult.Failed -> local.update { it.copy(notice = noticeOf(result.reason)) }
                is PickResult.Picked -> read(result.content, scanned)
            }
        }
    }

    private suspend fun read(content: SecretValue, scanned: Boolean) {
        val text = content.reveal()
        val refused = when {
            text.length > KubeconfigLimits.MAX_CHARS -> AddNotice.TooLarge
            !KubeconfigLimits.isText(text) -> AddNotice.NotText
            else -> null
        }
        if (refused != null) return local.update { it.copy(notice = if (scanned) AddNotice.ScanNotKubeconfig else refused) }
        val source = KubeconfigSource(content)
        store(source, scanned) { useCases.restoreCredential.fromKubeconfig(cluster, source) }
    }

    private suspend fun store(source: KubeconfigSource? = null, scanned: Boolean = false, save: suspend () -> RestoreCredential.Result) {
        local.update { it.copy(busy = true, notice = null) }
        val result = try {
            save()
        } finally {
            local.update { it.copy(busy = false) }
        }
        when (result) {
            RestoreCredential.Result.Restored -> {
                local.update { Local(typed = it.typed) }
                if (navigator.stack.value.top == Route.ClusterCredential(cluster)) leave()
            }
            RestoreCredential.Result.StillThere -> local.update { Local(notice = AddNotice.CredentialStillThere, typed = it.typed) }
            RestoreCredential.Result.NoMatch -> local.update { it.copy(notice = AddNotice.NoMatchingContext) }
            is RestoreCredential.Result.Choose ->
                if (!vaultLocked) local.update { it.copy(contexts = result.contexts, source = source) }
            is RestoreCredential.Result.Failed -> local.update { it.copy(notice = noticeOf(result.failure, scanned)) }
        }
    }

    private fun noticeOf(failure: KubeFailure, scanned: Boolean): AddNotice = when {
        failure !is KubeFailure.InvalidKubeconfig -> AddNotice.Failed(failure)
        scanned -> AddNotice.ScanNotKubeconfig
        else -> AddNotice.NotKubeconfig
    }

    private fun leave() {
        if (!navigator.back()) navigator.navigate(Route.ClusterSettings(cluster))
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
