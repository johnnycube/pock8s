package io.github.johnnycube.pock8s.domain.usecase.access

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.AccessListing
import io.github.johnnycube.pock8s.domain.rbac.AccessRow
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest

/** What My Access shows for one cluster and namespace. */
sealed interface AccessReviewState {
    data object Loading : AccessReviewState

    /**
     * [rows] are the lines of `kubectl auth can-i --list`. With [incomplete] the server could not list every rule
     * (a webhook authorizer, usually): what is missing from [rows] is unknown, not denied, and [evaluationError] is
     * the server's reason. [subject] is null when the server does not say who the credential is.
     */
    data class Ready(
        val namespace: String,
        val subject: AccessSubject?,
        val rows: List<AccessRow>,
        val incomplete: Boolean = false,
        val evaluationError: String? = null,
    ) : AccessReviewState

    data class Failed(val failure: KubeFailure) : AccessReviewState
}

/**
 * The permissions of the current credential in one namespace, as `kubectl auth can-i --list -n <namespace>` prints
 * them (spec, "RBAC-aware UI", My Access). It reads the session's cached rules review, the one the kind picker and
 * the action checks use, and reads it again whenever the cache is invalidated: by a 403 somewhere in the app, or by
 * `InvalidateAccess` when the user refreshes.
 */
@Inject
class ObserveAccess(private val sessions: ClusterSessions) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(cluster: ClusterId, namespace: String): Flow<AccessReviewState> =
        sessions.flowIn<AccessReviewState>(cluster, { AccessReviewState.Failed(it) }) { session ->
            session.accessCache.invalidations.transformLatest {
                emit(AccessReviewState.Loading)
                when (val review = session.accessCache.rules(namespace)) {
                    is Outcome.Failure -> emit(AccessReviewState.Failed(review.failure))
                    is Outcome.Success -> emit(
                        AccessReviewState.Ready(
                            namespace = namespace,
                            subject = session.access.subject(),
                            rows = AccessListing.of(review.value),
                            incomplete = review.value.incomplete,
                            evaluationError = review.value.evaluationError,
                        ),
                    )
                }
            }
        }
}
