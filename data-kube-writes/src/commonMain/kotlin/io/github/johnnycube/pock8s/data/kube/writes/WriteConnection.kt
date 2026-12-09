package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import kotlinx.coroutines.flow.StateFlow
import kotlin.coroutines.cancellation.CancellationException

/**
 * A session's connection as the write channel sees it: its client, opened on first use, and the one mapping of the
 * library's failures, both the gateway's. The channel holds no credential of its own.
 */
interface WriteConnection {
    /** True once the session closed. A wait on the session's own state, which stops changing then, ends on it. */
    val closed: StateFlow<Boolean>

    /**
     * The session's client and the server it sends to. Throws [io.github.johnnycube.pock8s.domain.model.KubeFailureException]
     * when the client cannot be opened or the session is closed.
     */
    suspend fun client(): ConnectedClient

    /** The domain's failure for [error], in the words of [subject] (gateway's `KubeFailures`). */
    fun failure(error: Throwable, subject: RequestSubject?): KubeFailure
}

/**
 * A client and what the gateway says it was built for: the base URL and the TLS settings (configured server name and
 * trust). The channel compares them with the ticket's confirmed server before a request goes out.
 *
 * This is the gateway's report, not the client's: in step A2 the library's client does not say where it connects, so a
 * gateway that builds a client for one server and reports another passes the check. What A2 checks is that the gateway
 * wired the confirmed cluster's endpoint to the session. Step A3 binds the comparison to the library's outgoing write
 * (`OutgoingWrite`), which the client fills in itself.
 */
class ConnectedClient(val client: KubeClient, val server: String, val tls: TlsMode)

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
