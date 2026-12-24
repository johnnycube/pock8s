package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.LogEvent
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSource
import kotlinx.coroutines.flow.Flow

/**
 * The log subresource of one cluster session (backlog M5-1), reached through [ClusterSession.logs]. Which pods and
 * containers a target has comes from [ResourcePort]; this port only reads one container's log.
 */
fun interface LogPort {
    /**
     * One container's log: `GET /api/v1/namespaces/{namespace}/pods/{pod}/log?container={container}` with `follow`,
     * `previous`, `tailLines` and `sinceSeconds` or `sinceTime` from [request].
     *
     * Contract:
     * - Cold. Each collection opens one HTTP stream, and cancelling the collection closes it.
     * - Emits [LogEvent.Opened] once the server answered 200, then one [LogEvent.Line] per line, in the server's order.
     * - Always asks with `timestamps=true` and moves the RFC 3339 prefix into `LogLine.timestamp`, so the follow can
     *   reconnect without gaps or duplicates; the text keeps everything after the first space. A line without a parsable
     *   prefix keeps its whole text and a null timestamp.
     * - Splits on `\n` and drops the line break. A line longer than `LogLine.MAX_LENGTH` is cut there and flagged
     *   `truncated`; the rest of it up to the next line break is skipped.
     * - May report a request the server has not answered as opened after a moment, so a quiet log does not read as
     *   connecting; without a line or [LogRequest.checkFirst], [LogEvent.Opened] alone is no proof of an answer.
     * - With [LogRequest.checkFirst] a bounded read comes before the stream; a connection that does not answer it is
     *   [LogFailure.ConnectionLost], any answer of the server lets the stream follow.
     * - Completes when the server ends the stream: the container stopped, or `follow` was false and the end was reached.
     * - Never throws except `CancellationException`. A failure is one [LogEvent.Failed] as the last event, after which
     *   the flow completes. The API server reports the cases as follows; map them so:
     *   - 403: [LogFailure.Forbidden] with `LogFailure.LOG_ACCESS` and the namespace,
     *   - 400 `container "c" in pod "p" is waiting to start: <reason>`: [LogFailure.WaitingToStart] with the reason,
     *   - 400 `previous terminated container "c" in pod "p" not found`: [LogFailure.NoPreviousContainer],
     *   - the kubelet's `unable to retrieve container logs for <runtime>://<id>` as the whole answer (a 200 the client
     *     fails as a 400): [LogFailure.PreviousNotAvailableYet] with `previous`, [LogFailure.NotRetrievable] without;
     *     it is never a line,
     *   - 404, and 400 `container c is not valid for pod p`: [LogFailure.NotFound],
     *   - a dropped connection, a timeout or no route: [LogFailure.ConnectionLost],
     *   - everything else: [LogFailure.Other] with the gateway's `KubeFailure`.
     * - Never logs or persists line content: logs may contain secrets.
     */
    fun stream(source: LogSource, request: LogRequest): Flow<LogEvent>
}
