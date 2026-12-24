package io.github.johnnycube.pock8s.feature.clusters.settings

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.feature.clusters.login.IdentityStatus

sealed interface SettingsNotice {
    data object Saved : SettingsNotice

    data object Cancelled : SettingsNotice

    /** The rules refuse the change whatever the proof, for example production with insecure TLS. */
    data class Refused(val violations: List<ClusterViolation>) : SettingsNotice

    data class Failed(val failure: KubeFailure) : SettingsNotice
}

@Immutable
data class ClusterSettingsState(
    val cluster: ClusterSummary? = null,
    val loaded: Boolean = false,
    /** The name and code as typed; saved with [ClusterSettingsIntent.SaveName]. */
    val nameDraft: String = "",
    val codeDraft: String = "",
    val nameErrors: Set<ClusterViolation> = emptySet(),
    val identityIssuer: String? = null,
    val identityStatus: IdentityStatus? = null,
    /** Where a login started here redirects; null for clusters without OIDC. */
    val loginRedirect: RedirectStyle? = null,
    /** The Prometheus charts' opt-in and the Service chosen (M7-4); null where none is wired. */
    val prometheus: PrometheusSetting? = null,
    val busy: Boolean = false,
    val notice: SettingsNotice? = null,
    /** The removal confirmation is open. Removal is never a swipe and never unconfirmed. */
    val confirmRemove: Boolean = false,
    /** The last change of the name or the code that the drafts know of (`rememberFieldText`). */
    val typed: Int = 0,
) {
    val nameChanged: Boolean get() = cluster != null && (nameDraft != cluster.name || codeDraft != cluster.code)
}

sealed interface ClusterSettingsIntent {
    /** [edit] is the field's number of the change, here and in [EditCode]. */
    data class EditName(val name: String, val edit: Int = 0) : ClusterSettingsIntent

    data class EditCode(val code: String, val edit: Int = 0) : ClusterSettingsIntent

    data object SaveName : ClusterSettingsIntent

    /** Lowering the environment asks for re-authentication; production refuses insecure TLS. */
    data class SetEnvironment(val environment: Environment) : ClusterSettingsIntent

    /** Turning it off lowers protection, so it asks for re-authentication and is recorded in the security log. */
    data class SetExecCountsAsWrite(val countsAsWrite: Boolean) : ClusterSettingsIntent

    data object OpenTrust : ClusterSettingsIntent

    data object OpenLogin : ClusterSettingsIntent

    /** "Sign in through the pock8s link": the app link redirect for this cluster's logins, or back to loopback. */
    data class SetAppLink(val enabled: Boolean) : ClusterSettingsIntent

    /** Turns the Prometheus charts on or off; off forgets the Service chosen. Read only, so no re-authentication. */
    data class SetPrometheus(val enabled: Boolean) : ClusterSettingsIntent

    /** Forgets the Service chosen, so the detection offers what it finds again. */
    data object ForgetPrometheusSource : ClusterSettingsIntent

    data object AskRemove : ClusterSettingsIntent

    data object CancelRemove : ClusterSettingsIntent

    data object ConfirmRemove : ClusterSettingsIntent

    data object Back : ClusterSettingsIntent

    data object DismissNotice : ClusterSettingsIntent
}
