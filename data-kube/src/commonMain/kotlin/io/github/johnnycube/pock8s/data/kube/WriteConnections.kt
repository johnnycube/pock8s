package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.pock8s.data.kube.writes.WriteConnection
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import kotlinx.coroutines.flow.StateFlow

/**
 * A session's client as the write channel sees it: the session's own [ClientHolder] and the gateway's one failure
 * mapping. It says nothing about the client's server: the channel's check compares the server kube-kmp reports for each
 * outgoing write with the confirmed one (M4-5, step A3), so no word of the gateway decides where a write may go.
 */
internal class KubeWriteConnection(
    private val holder: ClientHolder,
    private val auth: AuthContext,
) : WriteConnection {
    override val closed: StateFlow<Boolean> get() = holder.closed

    override suspend fun client(): KubeClient = holder.get()

    override suspend fun failure(error: Throwable, subject: RequestSubject?): KubeFailure =
        KubeFailures.of(error, subject, auth)
}
