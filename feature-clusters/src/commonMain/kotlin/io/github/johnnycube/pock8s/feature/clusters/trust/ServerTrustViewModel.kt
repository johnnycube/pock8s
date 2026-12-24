package io.github.johnnycube.pock8s.feature.clusters.trust

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.TrustVerdict
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.feature.clusters.common.SettingsChanges
import io.github.johnnycube.pock8s.navigation.FailurePrompt
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The server-trust screen of one cluster (decision 0001, "Trust on first use"): an unauthenticated probe shows the CA
 * fingerprint the server presents and its version. A first fingerprint is pinned only when the user confirms it; a
 * changed one keeps the cluster blocked until the user accepts it with re-authentication, or leaves it blocked.
 *
 * Nothing here is worth saving: the probe runs again after a restart.
 */
class ServerTrustViewModel(
    private val cluster: ClusterId,
    private val useCases: ClustersUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val local = MutableStateFlow(ServerTrustState())

    val state: StateFlow<ServerTrustState> = combine(
        local,
        useCases.observeClusters().map { all -> all.firstOrNull { it.id == cluster }?.let(ClusterSummary::of) },
    ) { local, summary -> local.copy(cluster = summary) }
        .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ServerTrustState())

    init {
        check()
    }

    fun onIntent(intent: ServerTrustIntent) {
        when (intent) {
            ServerTrustIntent.Check -> check()
            ServerTrustIntent.Pin -> pin()
            ServerTrustIntent.AcceptChange -> acceptChange()
            ServerTrustIntent.GrantLocalNetwork -> grantLocalNetwork()
            ServerTrustIntent.Back -> if (!navigator.back()) navigator.navigate(Route.ClusterSettings(cluster))
            ServerTrustIntent.DismissNotice -> local.update { it.copy(notice = null) }
        }
    }

    private fun check() {
        local.update { it.copy(phase = TrustPhase.Checking, busy = true) }
        viewModelScope.launch {
            val phase = when (val probed = useCases.probeServer(cluster)) {
                is Outcome.Success -> TrustPhase.Checked(probed.value)
                is Outcome.Failure -> TrustPhase.Failed(probed.failure)
            }
            local.update { it.copy(phase = phase, busy = false) }
        }
    }

    private fun grantLocalNetwork() {
        if ((local.value.phase as? TrustPhase.Failed)?.failure !is KubeFailure.LocalNetworkDenied || local.value.busy) return
        local.update { it.copy(busy = true) }
        viewModelScope.launch {
            useCases.requestLocalNetworkAccess(cluster)
            check()
        }
    }

    private fun pin() {
        val check = (local.value.phase as? TrustPhase.Checked)?.check ?: return
        val presented = check.presented ?: return
        if (check.verdict != TrustVerdict.FIRST_USE || local.value.busy) return
        local.update { it.copy(busy = true) }
        viewModelScope.launch {
            when (val pinned = useCases.pinServerCa(cluster, presented)) {
                is Outcome.Success -> {
                    local.update {
                        it.copy(
                            busy = false,
                            notice = TrustNotice.PINNED,
                            phase = TrustPhase.Checked(check.copy(pinned = presented, verdict = TrustVerdict.MATCHES_PIN)),
                        )
                    }
                    returnToTheScreenThatAsked()
                }
                is Outcome.Failure -> {
                    // Someone pinned another CA in the meantime: show the change instead of overwriting it.
                    val changed = pinned.failure as? KubeFailure.CaChanged
                    local.update {
                        if (changed != null) {
                            it.copy(
                                busy = false,
                                phase = TrustPhase.Checked(check.copy(pinned = changed.pinned, verdict = TrustVerdict.CA_CHANGED)),
                            )
                        } else {
                            it.copy(busy = false, notice = TrustNotice.FAILED)
                        }
                    }
                }
            }
        }
    }

    /**
     * After a first pin, the user goes on where they were: when this screen was opened by a screen of this cluster
     * ([FailurePrompt]), Back returns to it, and the renewed cluster connects there by itself. Opened from Home, the
     * search or the cluster's settings, it stays with its notice.
     */
    private fun returnToTheScreenThatAsked() {
        val routes = navigator.stack.value.routes
        if (routes.lastOrNull() != Route.ServerTrust(cluster)) return
        val below = routes.getOrNull(routes.size - 2) ?: return
        if (FailurePrompt.showsCluster(below, cluster)) navigator.back()
    }

    private fun acceptChange() {
        val check = (local.value.phase as? TrustPhase.Checked)?.check ?: return
        val presented = check.presented ?: return
        if (check.verdict != TrustVerdict.CA_CHANGED || local.value.busy) return
        local.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = SettingsChanges.withReauth(useCases.reauthenticate) { proof -> useCases.acceptCaChange(cluster, presented, proof) }
            local.update {
                when (result) {
                    SettingsChanges.Result.Saved -> it.copy(
                        busy = false,
                        notice = TrustNotice.CHANGE_ACCEPTED,
                        phase = TrustPhase.Checked(check.copy(pinned = presented, verdict = TrustVerdict.MATCHES_PIN)),
                    )
                    SettingsChanges.Result.Cancelled -> it.copy(busy = false, notice = TrustNotice.CANCELLED)
                    is SettingsChanges.Result.Refused -> it.copy(busy = false, notice = TrustNotice.REFUSED)
                    is SettingsChanges.Result.Failed -> it.copy(busy = false, notice = TrustNotice.FAILED)
                }
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
