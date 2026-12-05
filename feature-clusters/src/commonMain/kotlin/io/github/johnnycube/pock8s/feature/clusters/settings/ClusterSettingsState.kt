package io.github.johnnycube.pock8s.feature.clusters.settings

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.KubeFailure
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
    val busy: Boolean = false,
    val notice: SettingsNotice? = null,
    /** The removal confirmation is open. Removal is never a swipe and never unconfirmed. */
    val confirmRemove: Boolean = false,
) {
    val nameChanged: Boolean get() = cluster != null && (nameDraft != cluster.name || codeDraft != cluster.code)
}

sealed interface ClusterSettingsIntent {
    data class EditName(val name: String) : ClusterSettingsIntent

    data class EditCode(val code: String) : ClusterSettingsIntent

    data object SaveName : ClusterSettingsIntent

    /** Lowering the environment asks for re-authentication; production refuses insecure TLS. */
    data class SetEnvironment(val environment: Environment) : ClusterSettingsIntent

    data object OpenTrust : ClusterSettingsIntent

    data object OpenLogin : ClusterSettingsIntent

    data object AskRemove : ClusterSettingsIntent

    data object CancelRemove : ClusterSettingsIntent

    data object ConfirmRemove : ClusterSettingsIntent

    data object Back : ClusterSettingsIntent

    data object DismissNotice : ClusterSettingsIntent
}
