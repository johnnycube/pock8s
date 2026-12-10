package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import kotlinx.coroutines.CoroutineScope

/**
 * The cluster port that forwards a local port on `127.0.0.1` to a port of a pod (spec, "Port-forward"). Through a
 * forward every app on the device reaches the pod with the user's credentials, so it is a write: the port takes only a
 * [WriteTicket] of the guard, claims it first and forwards exactly the ports its request names
 * (`PortForwardRequests.target`). A ticket that was used, ran out, or was confirmed before a lock or in a window that
 * closed forwards nothing ([PortForwardOpening.TicketRefused]), and so does a ticket another guard than the app's one
 * write authority minted: the adapter claims with the guard the app's graph gave it. One that lapses after the claim
 * and before the listener opens forwards nothing either ([PortForwardOpening.Lapsed]).
 *
 * The forward outlives the call and the screen: it runs in [scope], which `PortForwards` owns, so it ends when that
 * scope ends, when its handle is closed, and when the cluster's session closes. `open` returns once the local port
 * listens or the forward could not start. Only `StartPortForward` calls it (`WriteGateArchitectureTest`).
 */
interface PortForwardPort {
    suspend fun open(ticket: WriteTicket, scope: CoroutineScope): PortForwardOpening
}
