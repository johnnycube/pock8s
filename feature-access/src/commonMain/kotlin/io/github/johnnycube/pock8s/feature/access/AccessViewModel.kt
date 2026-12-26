package io.github.johnnycube.pock8s.feature.access

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.usecase.access.AccessReviewState
import io.github.johnnycube.pock8s.domain.usecase.access.InvalidateAccess
import io.github.johnnycube.pock8s.domain.usecase.access.ObserveAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.navigation.FailurePrompt
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AccessArgs(val cluster: ClusterId, val namespace: String, val clusterLabel: String? = null) {
    companion object {
        fun of(route: Route.Access, clusterLabel: String? = null): AccessArgs =
            AccessArgs(route.cluster, route.namespace, clusterLabel)
    }
}

/**
 * My Access of one cluster and namespace. The rules come from the permission cache of the cluster's session, the review
 * the kind picker and the action checks already made, so opening the screen usually costs no request. Refresh forgets
 * that review, which also makes the next action check ask the server.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccessViewModel(
    private val args: AccessArgs,
    observeAccess: ObserveAccess,
    private val invalidateAccess: InvalidateAccess,
    private val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    private val navigator: Navigator,
    computation: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** The cluster's short code, followed as the cluster list loads and changes; null while it is not known. */
    clusterCode: Flow<String?> = flowOf(args.clusterLabel),
) : ViewModel(scope) {
    private val retries = MutableStateFlow(0)
    private val prompt = FailurePrompt(navigator)
    private val initial = AccessScreenState(args.clusterLabel, args.namespace)

    val state: StateFlow<AccessScreenState> = retries
        .flatMapLatest { observeAccess(args.cluster, args.namespace) }
        .scan(initial) { shown, review ->
            when (review) {
                // A refresh keeps the rules on screen until the new ones replace them.
                AccessReviewState.Loading -> shown.copy(phase = AccessPhase.Loading)
                is AccessReviewState.Ready -> initial.copy(
                    phase = AccessPhase.Ready,
                    subject = review.subject,
                    rows = review.rows,
                    incomplete = review.incomplete,
                    evaluationError = review.evaluationError,
                    reviewed = true,
                )
                is AccessReviewState.Failed -> initial.copy(phase = AccessPhase.Failed(review.failure))
            }
        }
        .flowOn(computation)
        // A failure only the user can resolve opens the login or the server trust once (FailurePrompt).
        .onEach { shown ->
            when (val phase = shown.phase) {
                is AccessPhase.Failed -> prompt.failed(args.cluster, phase.failure)
                AccessPhase.Ready -> prompt.recovered()
                AccessPhase.Loading -> Unit
            }
        }
        .combine(clusterCode) { shown, code -> shown.copy(cluster = code) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initial)

    fun onIntent(intent: AccessIntent) {
        when (intent) {
            // The observed review follows the invalidation by itself.
            AccessIntent.Refresh -> viewModelScope.launch { invalidateAccess(args.cluster, args.namespace) }
            // A failed review is cached for a moment and a session that did not open has no cache: forget, then ask again.
            AccessIntent.Retry -> viewModelScope.launch {
                invalidateAccess(args.cluster, args.namespace)
                retries.update { it + 1 }
            }
            AccessIntent.Resolve -> (state.value.phase as? AccessPhase.Failed)?.let { resolve(it.failure) }
        }
    }

    /** The login or server trust screen, or local network access in place; the screen loads by itself after it. */
    private fun resolve(failure: KubeFailure) {
        if (failure.resolution == FailureResolution.LOCAL_NETWORK) {
            viewModelScope.launch { requestLocalNetworkAccess(args.cluster) }
        } else {
            Route.resolving(args.cluster, failure)?.let(navigator::drill)
        }
    }

    private companion object {
        /** Keeps the state through a rotation or a short trip to another app. */
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
