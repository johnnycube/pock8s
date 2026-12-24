package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import io.github.johnnycube.pock8s.domain.port.WritePort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Stands in for the gateway's write adapter and behaves like it towards tickets: it claims each one and records the
 * request it got, so a test sees exactly what would have reached the cluster. A ticket that was used or ran out is
 * [WriteResult.TicketRefused] and records nothing. [result] scripts the server's answer.
 */
class FakeWritePort : WritePort {
    /** What reached the cluster, in order. Dry runs are in [dryRuns]. */
    val sent: MutableList<ActionRequest> = mutableListOf()
    val dryRuns: MutableList<ActionRequest> = mutableListOf()
    var result: (ActionRequest) -> WriteResult = { WriteResult.Accepted() }

    /** Runs before the answer, inside the send: a test can lock the app or close the window mid-request. */
    var onSend: suspend (ActionRequest) -> Unit = {}

    /** Every ticket handed in, used or not. */
    val tickets: MutableList<WriteTicket> = mutableListOf()

    /** A real adapter to hand the tickets to, for an adapter's tests behind the gate. Then this fake only records them. */
    var delegate: WritePort? = null

    override suspend fun send(ticket: WriteTicket): WriteResult {
        tickets += ticket
        delegate?.let { return it.send(ticket) }
        val request = ticket.claimForTests() ?: return WriteResult.TicketRefused
        if (ticket.dryRun) dryRuns += request else sent += request
        onSend(request)
        return asTheChannelAnswers(result(request))
    }

    /**
     * An answer as the real write channel hands it over: its content without `metadata.managedFields`, which the channel
     * drops when it masks (M4-8 review H1). Who manages the object is [WriteAnswer.managers]; a test sets those.
     */
    private fun asTheChannelAnswers(result: WriteResult): WriteResult {
        val answer = (result as? WriteResult.Accepted)?.answer ?: return result
        val metadata = answer.content["metadata"] as? FieldNode.Fields ?: return result
        if (metadata["managedFields"] == null) return result
        val content = FieldNode.Fields(
            answer.content.entries.map { field ->
                if (field.name !=
                    "metadata"
                ) {
                    field
                } else {
                    Field(field.name, FieldNode.Fields(metadata.entries.filter { it.name != "managedFields" }))
                }
            },
        )
        return result.copy(answer = answer.copy(content = content))
    }
}

/** The action log in memory, append-only like the table. [failing] makes [append] throw, as a full disk would. */
class FakeActionLogStore : ActionLogStore {
    private val rows = MutableStateFlow<List<ActionLogEntry>>(emptyList())
    var failing: Boolean = false

    val entries: List<ActionLogEntry> get() = rows.value

    /** Runs before each row, for a test that needs the store as slow as a disk. */
    var beforeAppend: suspend () -> Unit = {}

    override suspend fun append(entry: ActionLogEntry) {
        beforeAppend()
        check(!failing) { "The action log cannot be written" }
        rows.value = rows.value + entry
    }

    override suspend fun all(): List<ActionLogEntry> = rows.value

    override fun observeCount(): Flow<Long> = rows.map { it.size.toLong() }
}
