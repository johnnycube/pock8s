package io.github.johnnycube.pock8s.feature.clusters.settings

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpointField
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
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
    /** Where the Prometheus charts come from; null where none is wired. */
    val charts: ChartsState? = null,
    /** How a write that asks for a hold is confirmed; null where none is wired. */
    val confirmation: ConfirmationState? = null,
    val busy: Boolean = false,
    val notice: SettingsNotice? = null,
    /** The removal confirmation is open. Removal is never a swipe and never unconfirmed. */
    val confirmRemove: Boolean = false,
    /** The last change of any text field of the page that the drafts know of (`rememberFieldText`). */
    val typed: Int = 0,
) {
    val nameChanged: Boolean get() = cluster != null && (nameDraft != cluster.name || codeDraft != cluster.code)
}

/** The section on confirming a write. [damaged]: the cluster's saved settings cannot be read, so no change can be saved. */
@Immutable
data class ConfirmationState(val answer: HoldAnswer = HoldAnswer.HOLD, val damaged: Boolean = false)

/** The section on the Prometheus charts. */
@Immutable
data class ChartsState(
    val setting: PrometheusSetting = PrometheusSetting(),
    /** The cluster's saved settings cannot be read, so no change can be saved either. */
    val damaged: Boolean = false,
    val detection: DetectionStatus = DetectionStatus.NotLooked,
    /** The endpoint as typed, valid or not; saved with [ClusterSettingsIntent.SaveEndpoint]. */
    val endpointDraft: PrometheusEndpoint = NO_ENDPOINT,
    val endpointErrors: Set<PrometheusEndpointField> = emptySet(),
) {
    val endpointChanged: Boolean get() = endpointDraft != (setting.endpoint ?: NO_ENDPOINT)

    /**
     * Whether a detail warns that there are no charts, or null where there is nothing to put away or to bring back: a
     * warning is put away for one cause, so without one there is no switch. A warning that follows charts in the same
     * session is none here, as the detail shows it whatever was put away.
     */
    val warns: Boolean? get() {
        if (setting.mode != PrometheusMode.AUTOMATIC) return null
        val now = dismissible
        val dismissed = setting.dismissed ?: return if (now == null) null else true
        return now != null && now != dismissed
    }

    /** The cause that can be put away now. */
    val dismissible: PrometheusWarning? get() = (detection as? DetectionStatus.Done)?.dismissible

    val detected: PrometheusDetection? get() = (detection as? DetectionStatus.Done)?.result

    companion object {
        val NO_ENDPOINT = PrometheusEndpoint("", "", "")
    }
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

    /** The guard takes both answers whatever is chosen, so neither way asks for re-authentication. */
    data class SetHoldAnswer(val answer: HoldAnswer) : ClusterSettingsIntent

    /** Where the Prometheus charts come from. They only read, so no re-authentication. */
    data class SetChartsMode(val mode: PrometheusMode) : ClusterSettingsIntent

    /** [edit] is the field's number of the change, as in [EditName]. */
    data class EditEndpoint(val field: PrometheusEndpointField, val text: String, val edit: Int = 0) : ClusterSettingsIntent

    /** Saves the endpoint as typed and asks it at once. */
    data object SaveEndpoint : ClusterSettingsIntent

    /** Saves one of several Services found as the endpoint, and asks it at once. */
    data class UseCandidate(val endpoint: PrometheusEndpoint) : ClusterSettingsIntent

    /** Looks for the Prometheus, or asks the endpoint, whatever is remembered. */
    data object LookAgain : ClusterSettingsIntent

    /** False puts the warning of the present cause away on every detail; true brings back what was put away. */
    data class SetChartsWarning(val shown: Boolean) : ClusterSettingsIntent

    data object AskRemove : ClusterSettingsIntent

    data object CancelRemove : ClusterSettingsIntent

    data object ConfirmRemove : ClusterSettingsIntent

    data object Back : ClusterSettingsIntent

    data object DismissNotice : ClusterSettingsIntent
}
