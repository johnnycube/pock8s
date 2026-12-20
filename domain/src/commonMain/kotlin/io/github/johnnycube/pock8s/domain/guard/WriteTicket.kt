package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.ComparableTimeMark

/**
 * The only thing a port that changes a cluster accepts: one request the guard granted a moment ago.
 *
 * [ActionGuard] is the only code that makes tickets, and it makes them in two places only: when it redeems a confirmed
 * permit right before the send, and for a dry run, which persists nothing.
 *
 * The guarantee is the authority: a ticket carries the guard that minted it ([authority]), and a port sends it only when
 * the guard the app's graph gave it, the app's one write authority, issued it ([issuedBy]). A ticket of any other guard,
 * a second authority that a test, a breach or Metro's generated factory built, is refused there. The private constructor and the
 * factory internal to `domain` are defence in depth: an internal constructor alone would not do, because another module
 * calls one through a type alias without a diagnostic (review of 9 December 2026). So a feature or an adapter cannot
 * reach a cluster with a write the guard did not see, and a write port whose functions all take a ticket cannot be
 * called around the guard (`WriteGateArchitectureTest`).
 *
 * A ticket is good once, for a few seconds, and only while nothing it relied on changed: [takeSend] hands out the
 * request the first time, before [expiresAt], while the app has not locked or gone to the background since the
 * confirmation ([lockEpoch]) and, on a cluster behind a write window, while the same window is still open
 * ([windowSession]). The check runs at the moment the port takes the ticket, so a lock that lands between the guard's
 * last check and the send still stops the write. The port sends exactly what [takeSend] returned.
 *
 * The write channel (`data-kube-writes`, M4-5) takes a ticket in three steps: [issuedBy] with the guard the graph gave it,
 * [takeSend] for the request, once, and before every request [stillAllowed], and [server] against what the gateway
 * reports about the client it is about to use. A running port-forward's later connections ask [sessionHolds].
 */
class WriteTicket private constructor(
    val cluster: ClusterId,
    private val request: ActionRequest,
    /** Validate and admit on the server, persist nothing (`dryRun=All`). */
    val dryRun: Boolean,
    private val expiresAt: ComparableTimeMark,
    /** The guard that minted this ticket: the app's one write authority, or a second one that only a test builds. */
    private val authority: ActionGuard,
    private val lockEpoch: Long,
    /** The window the write was confirmed in; null on a cluster that is not behind one. */
    private val windowSession: Long?,
    /**
     * Where the write may go: the confirmed cluster's server and configured TLS server name, read by the guard from its
     * own repository when the user confirmed. The channel refuses a client of any other server ([ConfirmedServer.admits]).
     */
    val server: ConfirmedServer,
    /** The window's lock generation at the confirmation; see [sessionHolds]. */
    private val lockGeneration: Long,
    /** The confirmation plus a port-forward's maximum duration; see [sessionHolds]. */
    private val sessionEndsBy: ComparableTimeMark,
) {
    private val claimed = MutableStateFlow(false)

    /** The window of the guard that minted the ticket: a ticket cannot name a window other than its issuer's. */
    private val window: WriteWindow get() = authority.writeWindow

    /** Set when [takeSend] handed the request out; [stillAllowed] holds only then. */
    private val handedOut = MutableStateFlow(false)

    /** What the request is about, for the port's routing and failure texts. Not the body. */
    val verb: ActionVerb get() = request.verb

    /**
     * The request to send, the first time, in time, and while the window and the lock state are unchanged; then null.
     * It spends the ticket and nothing else: the write channel asks [issuedBy] with the graph's guard first, so a ticket of
     * a second authority never gets here.
     */
    fun takeSend(): ActionRequest? {
        if (!claimed.compareAndSet(expect = false, update = true)) return null
        if (expiresAt.hasPassedNow()) return null
        if (!window.allows(cluster, lockEpoch, windowSession)) return null
        handedOut.value = true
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
     * Whether the request [takeSend] handed out may still go out now: handed out, not
     * expired, and neither the lock state nor the window changed since the confirmation. It claims nothing. A port that
     * reads before it writes (discovery, the CronJob of a run now, the ReplicaSet of an undo) asks right before each
     * request that changes the cluster, so a lock, a trip to the background or a window that closed during the reads
     * still stops the write (M4-2 review M4).
     */
    fun stillAllowed(): Boolean = handedOut.value && !expiresAt.hasPassedNow() && window.allows(cluster, lockEpoch, windowSession)

    /**
     * Whether a running port-forward confirmed with this ticket may still open a connection: the request was handed out,
     * the app has not locked since the confirmation, its lock's deadline in the background has not passed, and the
     * forward's maximum duration from the confirmation ([io.github.johnnycube.pock8s.domain.model.PortForwardLimits.maxDuration])
     * has not run out. Without the ticket's 15 seconds and without the window: a forward outlives both,
     * and ends on the lock, its deadline, Stop, its maximum duration or the cluster's removal. The deadlines are
     * checked here, on the clock that counts deep sleep, not only by the timers that act on them.
     */
    fun sessionHolds(): Boolean = handedOut.value && window.forwardHolds(lockGeneration) && !sessionEndsBy.hasPassedNow()

    /** The request [takeSend] handed out, or null before: the guard's receipt of a dry run binds what the port took. */
    internal val handedOutRequest: ActionRequest? get() = request.takeIf { handedOut.value }

    /** The lock epoch the ticket was minted in. */
    internal val confirmedEpoch: Long get() = lockEpoch

    /** Whether [guard] minted this ticket, by identity: a port asks it of the guard the app's graph gave it. */
    fun issuedBy(guard: ActionGuard): Boolean = authority === guard

    /** [takeSend], for the fakes of `domain-testing`, which stand in for every port and are built with no guard. */
    @SecondWriteAuthority
    fun claimForTests(): ActionRequest? = takeSend()

    override fun toString(): String = "WriteTicket(${request.verb} ${request.target} on ${cluster.value}${if (dryRun) ", dry run" else ""})"

    internal companion object {
        /**
         * A ticket issued by the receiver, the guard that mints it: the issuer is no parameter a caller could fill in.
         * Only [ActionGuard] calls this (`WriteGateArchitectureTest`).
         */
        fun ActionGuard.issueTicket(
            cluster: ClusterId,
            request: ActionRequest,
            dryRun: Boolean,
            expiresAt: ComparableTimeMark,
            lockEpoch: Long,
            windowSession: Long?,
            server: ConfirmedServer,
            sessionEndsBy: ComparableTimeMark,
        ): WriteTicket = WriteTicket(
            cluster, request, dryRun, expiresAt, authority = this, lockEpoch, windowSession, server, writeWindow.lockGeneration,
            sessionEndsBy,
        )
    }
}
