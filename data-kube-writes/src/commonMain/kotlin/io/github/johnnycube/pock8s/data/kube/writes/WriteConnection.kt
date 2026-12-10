package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import kotlinx.coroutines.flow.StateFlow
import kotlin.coroutines.cancellation.CancellationException

/**
 * A session's connection as the write channel sees it: its client, opened on first use, and the one mapping of the
 * library's failures, both the gateway's. The channel holds no credential of its own, and it takes nothing the gateway
 * says about the client on trust: which server a write goes to is what kube-kmp reports for each attempt
 * (`OutgoingWrite`), compared with the ticket by [TicketCheck].
 */
interface WriteConnection {
    /** True once the session closed. A wait on the session's own state, which stops changing then, ends on it. */
    val closed: StateFlow<Boolean>

    /**
     * The session's client. Throws [io.github.johnnycube.pock8s.domain.model.KubeFailureException] when it cannot be
     * opened or the session is closed.
     */
    suspend fun client(): KubeClient

    /** The domain's failure for [error], in the words of [subject] (gateway's `KubeFailures`). */
    fun failure(error: Throwable, subject: RequestSubject?): KubeFailure
}

/**
 * What a request was about. A 403 becomes "needs list on deployments.apps in namespace shop" only if the mapping knows
 * verb, resource and namespace; the library's exception does not carry them, because it never echoes the request.
 */
data class RequestSubject(
    val verb: String,
    val group: String,
    val resource: String,
    val namespace: String?,
    val name: String? = null,
    val subresource: String? = null,
    val ref: ObjectRef? = null,
) {
    val query: AccessQuery get() = AccessQuery(verb, group, resource, subresource, name)
}

/** Runs a one-shot call and returns its result as an [Outcome]. Cancellation propagates. */
internal suspend fun <T> WriteConnection.outcomeOf(subject: RequestSubject?, block: suspend () -> T): Outcome<T> = try {
    Outcome.Success(block())
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (error: Exception) {
    Outcome.Failure(failure(error, subject))
}

/**
 * What the user sees when kube-kmp's run-time fence refused to send a write (`KubeFenceRefusedException`): a fault of
 * the library, nothing went out, never tried again.
 */
internal val LIBRARY_REFUSED: KubeFailure = KubeFailure.Unexpected("kube-kmp refused to send the request, a fault of the library; nothing was sent")

/** The action log's word for [LIBRARY_REFUSED]. */
internal const val LIBRARY_REFUSED_DETAIL = "LIBRARY_REFUSED"
