package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.WriteResult
import kotlinx.coroutines.flow.Flow

/**
 * The cluster port that changes objects: delete, patch (merge, JSON, strategic; also of the `scale` and `status`
 * subresources) and create. Every function takes a [WriteTicket], which only the guard makes, so the port cannot be
 * called around it. The adapter claims the ticket and sends exactly the request it returns, with `dryRun=All` for a
 * dry-run ticket; a ticket that was used or ran out is [WriteResult.TicketRefused], one that lapses after the port took
 * it and before the request leaves is [WriteResult.Lapsed], and nothing goes out.
 *
 * Exec and port-forward are sessions, not requests. Their ports take a ticket the same way; this port answers them
 * [WriteResult.Unsupported].
 */
interface WritePort {
    suspend fun send(ticket: WriteTicket): WriteResult
}

/**
 * The local action log: append-only, never uploaded, exportable by the user. One row per confirmed action on a real
 * cluster, whatever its outcome; what is done on the demo cluster changes nothing outside the app and is not logged. The
 * oldest rows are trimmed beyond a retention limit.
 */
interface ActionLogStore {
    suspend fun append(entry: ActionLogEntry)

    /** Every row, oldest first, for the export. */
    suspend fun all(): List<ActionLogEntry>

    /** The number of rows; emits on every change. */
    fun observeCount(): Flow<Long>
}
