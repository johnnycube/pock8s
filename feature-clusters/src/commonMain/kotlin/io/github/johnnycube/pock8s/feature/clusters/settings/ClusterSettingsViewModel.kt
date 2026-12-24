package io.github.johnnycube.pock8s.feature.clusters.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.usecase.cluster.SafetyChange
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.PrometheusSettingUseCases
import io.github.johnnycube.pock8s.feature.clusters.add.ManualField
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.feature.clusters.common.SettingsChanges
import io.github.johnnycube.pock8s.feature.clusters.login.IdentityStatus
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/**
 * Settings of one cluster: name and dock code, environment, server and TLS with the pin, the OIDC identity with the
 * redirect of its logins, the Prometheus charts' opt-in (M7-4), and removal.
 *
 * The environment changes through `ChangeClusterSafety` with the two-step re-authentication; server and trust are shown
 * here and changed on the trust screen. Removal always asks first, with the cluster's name and environment on the
 * button, and is never a swipe. The typed name and code and the open confirmation live in the [SavedStateHandle].
 */
class ClusterSettingsViewModel(
    private val cluster: ClusterId,
    private val savedState: SavedStateHandle,
    private val useCases: ClustersUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private data class Local(
        val busy: Boolean = false,
        val notice: SettingsNotice? = null,
        val nameErrors: Set<ClusterViolation> = emptySet(),
    )

    /** What is typed and not saved; null shows the stored one. [typed] is the last change of the two fields it knows of. */
    private data class Drafts(val name: String?, val code: String?, val typed: Int = 0)

    private val local = MutableStateFlow(Local())
    private val drafts = MutableStateFlow(Drafts(savedState.get<String>(KEY_NAME), savedState.get<String>(KEY_CODE)))
    private val confirmRemove = savedState.getMutableStateFlow(KEY_CONFIRM, false)

    val state: StateFlow<ClusterSettingsState> = combine(
        local,
        combine(drafts, confirmRemove) { drafts, confirm -> drafts to confirm },
        useCases.observeClusters().map { all -> all.firstOrNull { it.id == cluster }?.let(ClusterSummary::of) to true }
            .onStart { emit(null to false) },
        combine(
            useCases.observeClusterIdentity(cluster).onStart { emit(null) },
            useCases.prometheus?.observe?.invoke(cluster) ?: flowOf(null),
        ) { identity, prometheus -> identity to prometheus },
    ) { local, (drafts, confirm), (summary, loaded), (identity, prometheus) ->
        ClusterSettingsState(
            cluster = summary,
            loaded = loaded,
            nameDraft = drafts.name ?: summary?.name.orEmpty(),
            codeDraft = drafts.code ?: summary?.code.orEmpty(),
            nameErrors = local.nameErrors,
            identityIssuer = identity?.issuerHost,
            identityStatus = identity?.session?.let { session ->
                when (session) {
                    is IdentitySession.Active -> IdentityStatus.LoggedIn(session.account, session.expiresAt)
                    IdentitySession.LoggedOut, IdentitySession.LoginRequired -> IdentityStatus.LoginRequired
                }
            },
            loginRedirect = identity?.redirect,
            prometheus = prometheus,
            busy = local.busy,
            notice = local.notice,
            confirmRemove = confirm && summary != null,
            typed = drafts.typed,
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ClusterSettingsState())

    fun onIntent(intent: ClusterSettingsIntent) {
        when (intent) {
            is ClusterSettingsIntent.EditName -> {
                edit(intent.edit) { it.copy(name = ManualField.NAME.clean(intent.name)) }
                typedAgain()
            }
            is ClusterSettingsIntent.EditCode -> {
                edit(intent.edit) { it.copy(code = ManualField.CODE.clean(intent.code)) }
                typedAgain()
            }
            ClusterSettingsIntent.SaveName -> saveName()
            is ClusterSettingsIntent.SetEnvironment -> changeEnvironment(intent)
            is ClusterSettingsIntent.SetExecCountsAsWrite -> changeExecPolicy(intent.countsAsWrite)
            ClusterSettingsIntent.OpenTrust -> navigator.drill(Route.ServerTrust(cluster))
            ClusterSettingsIntent.OpenLogin -> navigator.drill(Route.ClusterLogin(cluster))
            is ClusterSettingsIntent.SetAppLink -> changeRedirect(if (intent.enabled) RedirectStyle.APP_LINK else RedirectStyle.LOOPBACK)
            is ClusterSettingsIntent.SetPrometheus -> changePrometheus { it.changeEnabled(cluster, intent.enabled) }
            ClusterSettingsIntent.ForgetPrometheusSource -> changePrometheus { it.choose(cluster, null) }
            ClusterSettingsIntent.AskRemove -> confirmRemove.value = true
            ClusterSettingsIntent.CancelRemove -> confirmRemove.value = false
            ClusterSettingsIntent.ConfirmRemove -> remove()
            ClusterSettingsIntent.Back -> if (!navigator.back()) navigator.navigate(Route.Clusters)
            ClusterSettingsIntent.DismissNotice -> local.update { it.copy(notice = null) }
        }
    }

    private fun edit(edit: Int = 0, change: (Drafts) -> Drafts) {
        val next = drafts.updateAndGet { change(it).copy(typed = maxOf(it.typed, edit)) }
        savedState[KEY_NAME] = next.name
        savedState[KEY_CODE] = next.code
    }

    /** The errors and "Saved" were about the text before. */
    private fun typedAgain() = local.update {
        it.copy(nameErrors = emptySet(), notice = if (it.notice == SettingsNotice.Saved) null else it.notice)
    }

    private fun saveName() {
        val current = state.value
        if (local.value.busy || !current.nameChanged) return
        local.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            when (val outcome = useCases.renameCluster(cluster, current.nameDraft, current.codeDraft)) {
                is Outcome.Success -> {
                    // What was typed while it was saved is not saved: it stays, with Save, and nothing says "Saved" beside it.
                    edit { drafts ->
                        drafts.copy(
                            name = drafts.name.takeIf { it != current.nameDraft },
                            code = drafts.code.takeIf { it != current.codeDraft },
                        )
                    }
                    val all = drafts.value.name == null && drafts.value.code == null
                    local.update { it.copy(busy = false, notice = if (all) SettingsNotice.Saved else null) }
                }
                is Outcome.Failure -> {
                    val violations = (outcome.failure as? KubeFailure.PolicyViolation)?.violations?.toSet()
                    local.update {
                        if (violations != null) {
                            it.copy(busy = false, nameErrors = violations)
                        } else {
                            it.copy(busy = false, notice = SettingsNotice.Failed(outcome.failure))
                        }
                    }
                }
            }
        }
    }

    private fun changeEnvironment(intent: ClusterSettingsIntent.SetEnvironment) {
        if (state.value.cluster?.environment == intent.environment) return
        changeSafety(SafetyChange(environment = intent.environment))
    }

    private fun changeExecPolicy(countsAsWrite: Boolean) {
        if (state.value.cluster?.execCountsAsWrite == countsAsWrite) return
        changeSafety(SafetyChange(execCountsAsWrite = countsAsWrite))
    }

    private fun changeSafety(change: SafetyChange) {
        if (local.value.busy) return
        local.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            val result = SettingsChanges.withReauth(useCases.reauthenticate) { proof ->
                useCases.changeClusterSafety(cluster, change, proof)
            }
            val notice = when (result) {
                SettingsChanges.Result.Saved -> SettingsNotice.Saved
                SettingsChanges.Result.Cancelled -> SettingsNotice.Cancelled
                is SettingsChanges.Result.Refused -> SettingsNotice.Refused(result.violations)
                is SettingsChanges.Result.Failed -> SettingsNotice.Failed(result.failure)
            }
            local.update { it.copy(busy = false, notice = notice) }
        }
    }

    /** Takes effect with the next login; the session and the tokens stay as they are, so no re-authentication. */
    private fun changeRedirect(redirect: RedirectStyle) {
        val current = state.value
        if (local.value.busy || current.loginRedirect == null || current.loginRedirect == redirect) return
        local.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            val notice = when (val outcome = useCases.changeLoginRedirect(cluster, redirect)) {
                is Outcome.Success -> SettingsNotice.Saved
                is Outcome.Failure -> SettingsNotice.Failed(outcome.failure)
            }
            local.update { it.copy(busy = false, notice = notice) }
        }
    }

    private fun changePrometheus(change: suspend (PrometheusSettingUseCases) -> Outcome<Unit>) {
        val prometheus = useCases.prometheus ?: return
        if (local.value.busy) return
        local.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            val notice = when (val outcome = change(prometheus)) {
                is Outcome.Success -> SettingsNotice.Saved
                is Outcome.Failure -> SettingsNotice.Failed(outcome.failure)
            }
            local.update { it.copy(busy = false, notice = notice) }
        }
    }

    private fun remove() {
        if (local.value.busy) return
        local.update { it.copy(busy = true) }
        viewModelScope.launch {
            when (val outcome = useCases.removeCluster(cluster)) {
                is Outcome.Success -> {
                    savedState.remove<Any>(KEY_NAME)
                    savedState.remove<Any>(KEY_CODE)
                    confirmRemove.value = false
                    local.update { it.copy(busy = false) }
                    navigator.navigate(Route.Clusters)
                }
                is Outcome.Failure -> {
                    confirmRemove.value = false
                    local.update { it.copy(busy = false, notice = SettingsNotice.Failed(outcome.failure)) }
                }
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val KEY_NAME = "settings.name"
        const val KEY_CODE = "settings.code"
        const val KEY_CONFIRM = "settings.confirmRemove"
    }
}
