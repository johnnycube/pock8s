package io.github.johnnycube.pock8s.feature.clusters.credential

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.SingleFlight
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

@Immutable
data class ConfirmIdentityState(
    val cluster: ClusterSummary? = null,
    val loaded: Boolean = false,
    val busy: Boolean = false,
    /** Why the last prompt did not pass. A cancel shows nothing: the button is there to ask again. */
    val failure: KubeFailure? = null,
)

sealed interface ConfirmIdentityIntent {
    data object Confirm : ConfirmIdentityIntent

    data object Back : ConfirmIdentityIntent
}

/**
 * The phone's prompt for a client certificate whose key no longer signs (decision 0001: 15 minutes after the last
 * authentication). It asks as soon as the user opened it, once: not again after a rotation or the end of the process, when
 * nobody tapped. Once it passed, it returns to the screen before, which asks the server anew by itself.
 */
class ConfirmIdentityViewModel(
    private val cluster: ClusterId,
    savedState: SavedStateHandle,
    private val useCases: ClustersUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private data class Local(val busy: Boolean = false, val failure: KubeFailure? = null)

    private val local = MutableStateFlow(Local())
    private val prompt = SingleFlight()

    val state: StateFlow<ConfirmIdentityState> =
        combine(local, useCases.observeClusters().catch { emit(emptyList()) }) { local, all ->
            val summary = all.firstOrNull { it.id == cluster }?.let(ClusterSummary::of)
            ConfirmIdentityState(summary, loaded = true, busy = local.busy, failure = local.failure)
        }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ConfirmIdentityState())

    init {
        if (savedState.get<Boolean>(ASKED) != true) {
            savedState[ASKED] = true
            confirm()
        }
    }

    fun onIntent(intent: ConfirmIdentityIntent) {
        when (intent) {
            ConfirmIdentityIntent.Confirm -> confirm()
            ConfirmIdentityIntent.Back -> leave()
        }
    }

    private fun confirm() {
        prompt.start(viewModelScope) {
            local.update { Local(busy = true) }
            val outcome = useCases.confirmIdentity(cluster)
            val failure = (outcome as? Outcome.Failure)?.failure
            local.update { Local(failure = failure.takeUnless { it == KubeFailure.AuthenticationCancelled }) }
            if (outcome is Outcome.Success && navigator.stack.value.top == Route.ConfirmIdentity(cluster)) leave()
        }
    }

    private fun leave() {
        if (!navigator.back()) navigator.navigate(Route.ClusterSettings(cluster))
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val ASKED = "asked"
    }
}
