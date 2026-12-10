package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import kotlinx.coroutines.CoroutineScope

/**
 * The cluster port that opens an exec session with a terminal (spec, "Logs, terminal and editing"). An exec can change
 * anything in the container, so it is a write: the port takes only a [WriteTicket] of the guard, claims it first and
 * opens exactly the exec its request names (`ExecRequests.spec`). A ticket that was used, ran out, or was confirmed
 * before a lock or in a window that closed opens nothing ([ExecOpening.TicketRefused]), and so does one that lapses after
 * the claim and before the upgrade leaves ([ExecOpening.Lapsed]).
 *
 * Unlike a request, the session outlives the call: it runs in [scope], so it ends when the scope ends (the screen's
 * ViewModel), when [io.github.johnnycube.pock8s.domain.model.ExecConnection.close] is called, and when the cluster's
 * session closes. `open` returns once the server accepted the session or refused it. Only `OpenExecSession` calls it
 * (`WriteGateArchitectureTest`).
 */
interface ExecPort {
    suspend fun open(ticket: WriteTicket, size: TerminalSize, scope: CoroutineScope): ExecOpening
}
