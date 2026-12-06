package io.github.johnnycube.pock8s.feature.clusters.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Sign-in and server consent for one cluster's OIDC identity (backlog M2-4, UI part; decision 0001, "consent per new
 * server").
 *
 * The login opens the authorization URL in Custom Tabs through the login adapter and waits for the loopback redirect;
 * the user can cancel the wait. Consent names the identity (issuer and account) and the server before any token is sent
 * to it; the session gate refuses the server until it is granted.
 *
 * Cluster screens open this one when they need a login or a consent. Once the identity is logged in and the server
 * allowed, it returns to that screen, which reconnects by itself (the use cases renew the cluster's session). A login
 * that a lock interrupted (the tokens arrived after the vault locked) says so after the unlock and offers the login
 * again, instead of a "vault locked" failure that no longer applies.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ClusterLoginViewModel(
    private val cluster: ClusterId,
    private val useCases: ClustersUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private data class Local(
        val phase: LoginPhase = LoginPhase.Idle,
        val lastFailure: KubeFailure? = null,
        val consentBusy: Boolean = false,
        val interrupted: Boolean = false,
    )

    private val local = MutableStateFlow(Local())

    /** The consent store has no flow; a grant bumps this so the identity is read again. */
    private val revision = MutableStateFlow(0)
    private var login: Job? = null

    val state: StateFlow<ClusterLoginState> = combine(
        local,
        revision.flatMapLatest { useCases.observeClusterIdentity(cluster) },
        useCases.observeClusters().map { all -> all.firstOrNull { it.id == cluster }?.let(ClusterSummary::of) },
    ) { local, identity, summary ->
        ClusterLoginState(
            cluster = summary,
            identity = identity,
            loaded = true,
            phase = local.phase,
            // A session that became active since the failure answers it.
            lastFailure = local.lastFailure.takeIf { identity?.session !is IdentitySession.Active },
            consentBusy = local.consentBusy,
            interrupted = local.interrupted,
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ClusterLoginState())

    fun onIntent(intent: ClusterLoginIntent) {
        when (intent) {
            ClusterLoginIntent.Login -> startLogin()
            ClusterLoginIntent.CancelLogin -> {
                login?.cancel()
                login = null
                local.update { it.copy(phase = LoginPhase.Idle) }
            }
            ClusterLoginIntent.AllowServer -> allow()
            ClusterLoginIntent.DenyServer, ClusterLoginIntent.Back -> {
                login?.cancel()
                if (!navigator.back()) navigator.navigate(Route.ClusterSettings(cluster))
            }
        }
    }

    private fun startLogin() {
        if (login?.isActive == true) return
        val identity = state.value.identity?.identity?.id ?: return
        local.update { it.copy(phase = LoginPhase.Waiting, lastFailure = null, interrupted = false) }
        login = viewModelScope.launch {
            val outcome = useCases.loginIdentity(identity)
            val failure = (outcome as? Outcome.Failure)?.failure
            val interrupted = failure == KubeFailure.VaultLocked
            local.update {
                it.copy(
                    phase = LoginPhase.Idle,
                    lastFailure = failure.takeUnless { interrupted || failure == KubeFailure.AuthenticationCancelled },
                    interrupted = interrupted,
                )
            }
            if (outcome is Outcome.Success) returnToCaller()
        }
    }

    private fun allow() {
        if (local.value.consentBusy) return
        local.update { it.copy(consentBusy = true) }
        viewModelScope.launch {
            val outcome = useCases.grantServerConsent(cluster)
            local.update { it.copy(consentBusy = false, lastFailure = (outcome as? Outcome.Failure)?.failure) }
            revision.update { it + 1 }
            val loggedIn = useCases.observeClusterIdentity(cluster).first()?.session is IdentitySession.Active
            if (outcome is Outcome.Success && loggedIn) returnToCaller()
        }
    }

    /** Back to the screen that needed the login, if this screen is still the one on top. */
    private fun returnToCaller() {
        if (navigator.stack.value.top != Route.ClusterLogin(cluster)) return
        if (!navigator.back()) navigator.navigate(Route.ClusterSettings(cluster))
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
