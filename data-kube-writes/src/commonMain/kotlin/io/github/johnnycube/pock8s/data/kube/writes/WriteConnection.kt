package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.TimeoutPhase
import io.github.johnnycube.kubekmp.core.TransportFailure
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

    /**
     * The domain's failure for [error], in the words of [subject] (gateway's `KubeFailures`). It suspends: a failed handshake
     * asks the Keystore for the client's own key.
     */
    suspend fun failure(error: Throwable, subject: RequestSubject?): KubeFailure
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
internal val LIBRARY_REFUSED: KubeFailure = KubeFailure.Unexpected(
    "kube-kmp refused to send the request, a fault of the library; nothing was sent",
)

/** The action log's word for [LIBRARY_REFUSED]. */
internal const val LIBRARY_REFUSED_DETAIL = "LIBRARY_REFUSED"

/**
 * What the user is told about a write, an exec or a port-forward whose connect failed, so that nothing of it left the
 * device: since kube-kmp 0.5.0 its `Unreachable` and its connect timeout mean exactly that for them (a connection lost
 * after the request may have left is `ConnectionLost`, an unknown outcome), and the ticket's check refuses the client's
 * next attempt ([TicketCheck.Refusal.RETRY]). Nothing was changed; confirming again sends it.
 */
internal val NOT_SENT_UNREACHABLE: KubeFailure = KubeFailure.Unreachable(nothingSent = true)

/**
 * This failure as one of a write, an exec or a port-forward: a 429 is told as the API server having changed nothing
 * ([KubeFailure.TooManyRequests.write]); every other failure stays as it is.
 */
internal fun KubeFailure.ofWrite(): KubeFailure = if (this is KubeFailure.TooManyRequests) copy(write = true) else this

/** [NOT_SENT_UNREACHABLE] when [error] is the failed connect of a write, an upgrade or a connection; null otherwise. */
internal fun neverLeft(error: Throwable): KubeFailure? {
    val failure = (error as? KubeException.Transport)?.failure ?: return null
    val connect = failure == TransportFailure.Unreachable || (failure as? TransportFailure.Timeout)?.phase == TimeoutPhase.CONNECT
    return NOT_SENT_UNREACHABLE.takeIf { connect }
}
