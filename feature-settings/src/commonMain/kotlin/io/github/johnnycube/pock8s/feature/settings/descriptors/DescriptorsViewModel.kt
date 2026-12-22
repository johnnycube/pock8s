package io.github.johnnycube.pock8s.feature.settings.descriptors

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorReview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ImportOutcome
import io.github.johnnycube.pock8s.domain.usecase.descriptor.StoredReview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.TrustOutcome
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptors
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.input.FilePick
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.TextFilePicker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Descriptors (M6-4). The list comes from the store; the screen's own state is the open sheet, the removal
 * waiting for its confirmation and the last notice, all in memory only. A picked file goes to `ImportDescriptorFile`,
 * which stores it as not trusted when it passes, and the trust prompt opens on it; only "Use descriptor" makes it apply,
 * with the review the user saw. A new process has no prompt open, and its pending file is listed as not trusted with
 * Review, never in use.
 */
class DescriptorsViewModel(
    private val useCases: DescriptorsUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope,
) : ViewModel(scope) {
    private val local = MutableStateFlow(DescriptorsState())
    private val vault = useCases.observeVaultState()
    private var picking: Job? = null

    val state: StateFlow<DescriptorsState> = combine(useCases.observeUserDescriptors(), local) { list, local ->
        local.copy(
            list = list,
            removing = local.removing?.let { removing ->
                (list as? UserDescriptors.Listed)?.files?.firstOrNull {
                    it.id ==
                        removing.id
                }
            },
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DescriptorsState())

    fun onIntent(intent: DescriptorsIntent) {
        when (intent) {
            is DescriptorsIntent.Import -> import(intent.picker)
            is DescriptorsIntent.Review -> review(intent.id)
            DescriptorsIntent.Trust -> trust()
            DescriptorsIntent.Discard -> discard()
            DescriptorsIntent.ClosePrompt -> local.update { it.copy(prompt = null) }
            is DescriptorsIntent.AskRemove -> askRemove(intent.id)
            DescriptorsIntent.ConfirmRemove -> confirmRemove()
            DescriptorsIntent.CancelRemove -> local.update { it.copy(removing = null) }
            DescriptorsIntent.DismissNotice -> local.update { it.copy(notice = null) }
            DescriptorsIntent.Back -> back()
        }
    }

    /** Back closes the sheet first, then leaves the screen. */
    private fun back() {
        val now = local.value
        when {
            now.prompt != null -> local.update { it.copy(prompt = null) }
            now.removing != null -> local.update { it.copy(removing = null) }
            !navigator.back() -> navigator.navigate(Route.Settings)
        }
    }

    private fun import(picker: TextFilePicker) {
        if (picking?.isActive == true || local.value.busy) return
        local.update { it.copy(notice = null) }
        picking = viewModelScope.launch {
            val pick = try {
                picker.pick(reading = { local.update { it.copy(readingFile = true) } })
            } finally {
                local.update { it.copy(readingFile = false) }
            }
            // As on Apply and Add cluster: what the picker hands back counts only while the app is unlocked.
            if (vault.value != VaultState.Unlocked && pick != FilePick.Failed(FilePickFailure.INTERRUPTED)) return@launch
            when (pick) {
                is FilePick.Picked -> busy { importText(pick.text.value) }
                FilePick.Cancelled -> Unit
                is FilePick.Refused -> local.update { it.copy(notice = DescriptorsNotice.FileRefused(pick.reason)) }
                is FilePick.Failed -> local.update { it.copy(notice = DescriptorsNotice.FileFailed(pick.reason)) }
            }
        }
    }

    private suspend fun importText(text: String) {
        val outcome = withContext(useCases.computation) { useCases.importDescriptorFile(text) }
        local.update {
            when (outcome) {
                is ImportOutcome.Review -> it.copy(prompt = DescriptorPrompt.Trust(outcome.review))
                is ImportOutcome.Refused -> it.copy(prompt = DescriptorPrompt.Refused(outcome.issues))
                is ImportOutcome.AlreadyTrusted -> it.copy(notice = DescriptorsNotice.AlreadyInUse(outcome.label))
                is ImportOutcome.TooMany -> it.copy(notice = DescriptorsNotice.TooMany(outcome.limit))
                ImportOutcome.Failed -> it.copy(notice = DescriptorsNotice.Failed)
            }
        }
    }

    private fun review(id: Long) {
        if (local.value.busy) return
        busy {
            val review = withContext(useCases.computation) { useCases.reviewStoredDescriptor(id) }
            local.update {
                when (review) {
                    is StoredReview.Review -> it.copy(prompt = DescriptorPrompt.Trust(review.review), notice = null)
                    is StoredReview.Refused -> {
                        val file = (state.value.list as? UserDescriptors.Listed)?.files?.firstOrNull { file -> file.id == id }
                        file?.let { listed -> it.copy(prompt = DescriptorPrompt.NoLongerValid(listed, review.issues)) }
                            ?: it.copy(notice = DescriptorsNotice.Gone)
                    }
                    StoredReview.Trusted, StoredReview.Gone -> it.copy(notice = DescriptorsNotice.Gone)
                    StoredReview.Failed -> it.copy(notice = DescriptorsNotice.Failed)
                }
            }
        }
    }

    private fun trust() {
        val prompt = local.value.prompt as? DescriptorPrompt.Trust ?: return
        if (local.value.busy || prompt.settling) return
        busy {
            val outcome = withContext(useCases.computation) { useCases.trustDescriptor(prompt.review) }
            if (outcome is TrustOutcome.Changed) settle(outcome.review)
            local.update {
                when (outcome) {
                    TrustOutcome.Trusted -> it.copy(prompt = null, notice = DescriptorsNotice.Trusted(prompt.review.label))
                    // What the file would do changed since the prompt opened: the prompt shows it anew, and asks again.
                    is TrustOutcome.Changed -> it.copy(prompt = DescriptorPrompt.Trust(outcome.review, changed = true, settling = true))
                    TrustOutcome.Gone -> it.copy(prompt = null, notice = DescriptorsNotice.Gone)
                    TrustOutcome.Failed -> it.copy(notice = DescriptorsNotice.Failed)
                }
            }
        }
    }

    private fun discard() {
        val id = when (val prompt = local.value.prompt) {
            is DescriptorPrompt.Trust -> prompt.review.id
            is DescriptorPrompt.NoLongerValid -> prompt.file.id
            is DescriptorPrompt.Refused, null -> {
                local.update { it.copy(prompt = null) }
                return
            }
        }
        if (local.value.busy) return
        busy {
            val removed = useCases.removeDescriptor(id)
            local.update { if (removed) it.copy(prompt = null) else it.copy(notice = DescriptorsNotice.Failed) }
        }
    }

    private fun askRemove(id: Long) {
        val file = (state.value.list as? UserDescriptors.Listed)?.files?.firstOrNull { it.id == id } ?: return
        local.update { it.copy(removing = file) }
    }

    private fun confirmRemove() {
        val file = local.value.removing ?: return
        if (local.value.busy) return
        busy {
            val removed = useCases.removeDescriptor(file.id)
            local.update {
                it.copy(removing = null, notice = if (removed) DescriptorsNotice.Removed(file.label) else DescriptorsNotice.Failed)
            }
        }
    }

    /** "Use descriptor" takes taps again [SETTLE_MILLIS] after the prompt of [review] changed, if it is still open. */
    private fun settle(review: DescriptorReview) {
        viewModelScope.launch {
            delay(SETTLE_MILLIS)
            local.update { state ->
                val prompt = state.prompt
                if (prompt is DescriptorPrompt.Trust &&
                    prompt.review == review
                ) {
                    state.copy(prompt = prompt.copy(settling = false))
                } else {
                    state
                }
            }
        }
    }

    private fun busy(block: suspend () -> Unit) {
        local.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                local.update { it.copy(busy = false) }
            }
        }
    }

    internal companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /** Long enough that a second tap meant for the old prompt lands while the button waits. */
        const val SETTLE_MILLIS = 1_000L
    }
}
