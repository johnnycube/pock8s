package io.github.johnnycube.pock8s.domain.usecase.lock

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ConnectionPool
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.ComparableTimeMark

/**
 * Locks the app: on start, after the background timeout the user chose, on screen off. Every port-forward stops first,
 * on every cluster: a forward lets other apps reach a pod with the user's credentials, which a locked app must not
 * allow (spec, "Port-forward"), and it says "locked" rather than "the session closed". Sessions are closed next,
 * which cancels their calls, watches and log streams and drops their credentials; then the pooled connections are
 * closed, which the sessions leave open for the next session of the cluster; then the vault forgets its key material.
 * No session opens again until [UnlockApp], not even in the moment between the steps. The connections close and the
 * vault locks even when an earlier step throws or the lock is cancelled. The write window learns of the lock and of its
 * deadline first, so a running forward's tickets stop holding ([io.github.johnnycube.pock8s.domain.guard.WriteTicket.sessionHolds]).
 */
@Inject
class LockApp(
    private val sessions: ClusterSessions,
    private val connections: ConnectionPool,
    private val vault: CredentialVault,
    private val forwards: PortForwards,
    /** The app's one window: its lock generation moves here, so no connection of a forward is accepted after the lock. */
    private val window: WriteWindow,
) {
    suspend operator fun invoke() {
        // Before the forwards stop: a connection accepted in the instant between the lock and a listener's close is refused
        // by its ticket (`WriteTicket.sessionHolds`).
        window.locked()
        forwards.stopAll(PortForwardStopReason.LOCKED)
        try {
            try {
                sessions.disposeAll()
            } finally {
                withContext(NonCancellable) { connections.closeAll() }
            }
        } finally {
            withContext(NonCancellable) { vault.lock() }
        }
    }

    /**
     * The app went to the background and locks at [deadline] unless it comes back first; null when it came back, when a
     * login holds the lock off, or when it locked. Forwards stop at the deadline even if the lock runs late
     * (`PortForwards.lockDueAt`), so a forward never outlives the lock, which is all that bounds one confirmed in a write
     * window once it listens.
     */
    fun dueAt(deadline: ComparableTimeMark?) {
        window.lockDueAt(deadline)
        forwards.lockDueAt(deadline)
    }
}
