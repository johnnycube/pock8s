package io.github.johnnycube.pock8s.feature.access

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.rbac.AccessListing
import io.github.johnnycube.pock8s.domain.rbac.AccessRow
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject

/**
 * What My Access draws for one cluster and namespace (spec, "RBAC-aware UI"): the lines of
 * `kubectl auth can-i --list`, who the credential is, and whether the list is complete.
 */
@Immutable
data class AccessScreenState(
    /** The cluster's short code; null while it is not known, as after a restore. */
    val cluster: String?,
    val namespace: String,
    val phase: AccessPhase = AccessPhase.Loading,
    /** Null when the server does not say who the credential is. */
    val subject: AccessSubject? = null,
    /** In kubectl's order. Kept while a refresh runs, so the page does not go blank. */
    val rows: List<AccessRow> = emptyList(),
    /** The server could not list every rule: what is missing from [rows] is unknown, not denied. */
    val incomplete: Boolean = false,
    /** The server's reason for [incomplete]; text from the cluster. */
    val evaluationError: String? = null,
    /** True once a review has answered, so an empty [rows] means "no permissions" and not "not loaded yet". */
    val reviewed: Boolean = false,
) {
    /**
     * The command that prints this list for [subject], for an admin to copy. Null while the subject is not known or
     * when a word of the cluster is not plain (`KubectlCommand`).
     */
    val command: String? get() = AccessListing.kubectl(namespace, subject)

    val loading: Boolean get() = phase == AccessPhase.Loading

    val content: AccessContent
        get() = when (phase) {
            is AccessPhase.Failed -> AccessContent.Failed
            AccessPhase.Loading -> if (reviewed) AccessContent.Rules else AccessContent.Loading
            AccessPhase.Ready -> AccessContent.Rules
        }
}

enum class AccessContent { Rules, Loading, Failed }

sealed interface AccessPhase {
    /** The first review, or a refresh over the rules already shown. */
    data object Loading : AccessPhase

    data object Ready : AccessPhase

    data class Failed(val failure: KubeFailure) : AccessPhase
}

sealed interface AccessIntent {
    /** Asks the server again instead of the cached review. */
    data object Refresh : AccessIntent

    data object Retry : AccessIntent

    /** Opens the screen that resolves the failure shown: the login or the server trust. */
    data object Resolve : AccessIntent
}
