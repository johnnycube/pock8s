package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.writes.ConnectedClient
import io.github.johnnycube.pock8s.data.kube.writes.WriteConnection
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import kotlinx.coroutines.flow.StateFlow

/**
 * A session's client as the write channel sees it: the session's own [ClientHolder], the endpoint it opens its client
 * for, and the gateway's one failure mapping. The holder opens its client from the session's [endpoint] and nothing
 * else, and this reports that endpoint for every client it hands out: in step A2 the channel compares the ticket with
 * this report, not with the client; step A3 compares it with the library's outgoing write.
 */
internal class KubeWriteConnection(
    private val holder: ClientHolder,
    private val endpoint: Endpoint,
    private val auth: AuthContext,
) : WriteConnection {
    override val closed: StateFlow<Boolean> get() = holder.closed

    override suspend fun client(): ConnectedClient =
        ConnectedClient(holder.get(), endpoint.server.url, endpoint.tls)

    override fun failure(error: Throwable, subject: RequestSubject?): KubeFailure = KubeFailures.of(error, subject, auth)
}
