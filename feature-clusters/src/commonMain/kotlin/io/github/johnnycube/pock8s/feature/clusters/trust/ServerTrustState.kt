package io.github.johnnycube.pock8s.feature.clusters.trust

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ServerCheck
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary

sealed interface TrustPhase {
    data object Checking : TrustPhase

    data class Checked(val check: ServerCheck) : TrustPhase

    /** The probe failed: unreachable, timed out, or a chain that does not verify against the cluster's roots. */
    data class Failed(val failure: KubeFailure) : TrustPhase
}

enum class TrustNotice {
    /** The fingerprint is pinned now; every connection checks it. */
    PINNED,

    /** The new CA replaced the old pin after re-authentication. */
    CHANGE_ACCEPTED,

    /** The prompt was dismissed; nothing changed. */
    CANCELLED,

    /** The proof was refused or the change is forbidden; nothing changed. */
    REFUSED,

    FAILED,
}

@Immutable
data class ServerTrustState(
    /** Null until the cluster is loaded, and when it was removed. */
    val cluster: ClusterSummary? = null,
    val phase: TrustPhase = TrustPhase.Checking,
    val busy: Boolean = false,
    val notice: TrustNotice? = null,
)

sealed interface ServerTrustIntent {
    data object Check : ServerTrustIntent

    /** Trust on first use, confirmed after comparing the fingerprint. */
    data object Pin : ServerTrustIntent

    /** Accept a changed CA. Needs re-authentication. */
    data object AcceptChange : ServerTrustIntent

    /** Allow local network access (Android 17): the system dialog or the app's settings, then the check again. */
    data object GrantLocalNetwork : ServerTrustIntent

    data object Back : ServerTrustIntent

    data object DismissNotice : ServerTrustIntent
}
