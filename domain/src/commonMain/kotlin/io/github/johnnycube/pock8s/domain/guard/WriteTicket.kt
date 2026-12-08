package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.ComparableTimeMark

/**
 * The only thing a port that changes a cluster accepts: one request the guard granted a moment ago.
 *
 * [ActionGuard] is the only code that makes tickets (the constructor is internal to `domain`), and it makes them in
 * two places only: when it redeems a confirmed permit right before the send, and for a dry run, which persists
 * nothing. So a feature or an adapter cannot reach a cluster with a write the guard did not see, and a write port
 * whose functions all take a ticket cannot be called around the guard (`WriteGateArchitectureTest`).
 *
 * A ticket is good once, for a few seconds, and only while nothing it relied on changed: [claim] hands out the request
 * the first time, before [expiresAt], while the app has not locked or gone to the background since the confirmation
 * ([lockEpoch]) and, on a cluster behind a write window, while the same window is still open ([windowSession]). The
 * check runs at the moment the port claims the ticket, so a lock that lands between the guard's last check and the send
 * still stops the write. The port sends exactly what [claim] returned.
 */
class WriteTicket internal constructor(
    val cluster: ClusterId,
    private val request: ActionRequest,
    /** Validate and admit on the server, persist nothing (`dryRun=All`). */
    val dryRun: Boolean,
    private val expiresAt: ComparableTimeMark,
    private val window: WriteWindow,
    private val lockEpoch: Long,
    /** The window the write was confirmed in; null on a cluster that is not behind one. */
    private val windowSession: Long?,
) {
    private val claimed = MutableStateFlow(false)

    /** What the request is about, for the port's routing and failure texts. Not the body. */
    val verb: ActionVerb get() = request.verb

    /** The request to send, the first time, in time and while the window and the lock state are unchanged; else null. */
    fun claim(): ActionRequest? {
        if (!claimed.compareAndSet(expect = false, update = true)) return null
        if (expiresAt.hasPassedNow()) return null
        if (!window.allows(cluster, lockEpoch, windowSession)) return null
        return request
    }

    /**
     * Suspends while this ticket's lock epoch and window still hold, also after it was claimed, and says why they ended.
     * An exec session is a write that lasts: it ends when the ticket it was opened with would no longer be good.
     */
    internal suspend fun awaitLapse(): ExecCloseReason = when (window.awaitLapse(cluster, lockEpoch, windowSession)) {
        WriteWindow.Lapse.LOCKED -> ExecCloseReason.LOCKED
        WriteWindow.Lapse.WINDOW_CLOSED -> ExecCloseReason.WINDOW_CLOSED
    }

    /**
     * Whether the request [claim] handed out may still go out now: claimed, not expired, and neither the lock state nor
     * the window changed since the confirmation. It claims nothing. A port that reads before it writes (discovery, the
     * CronJob of a run now, the ReplicaSet of an undo) asks right before each request that changes the cluster, so a
     * lock, a trip to the background or a window that closed during the reads still stops the write (M4-2 review M4).
     */
    fun stillAllowed(): Boolean = claimed.value && !expiresAt.hasPassedNow() && window.allows(cluster, lockEpoch, windowSession)

    override fun toString(): String = "WriteTicket(${request.verb} ${request.target} on ${cluster.value}${if (dryRun) ", dry run" else ""})"
}
