package io.github.johnnycube.pock8s.domain.guard

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * One open write window.
 *
 * [session] tells two windows on the same cluster apart, so a permit confirmed in a window that was
 * closed and opened again does not carry over. [expiresAt] is a monotonic mark: changing the device
 * clock must not stretch a window. Only [WriteWindow] makes one: the constructor is private, the factory internal.
 */
class OpenWindow private constructor(val session: Long, val expiresAt: ComparableTimeMark) {
    /** Drives the countdown in the cluster chip. */
    fun remaining(): Duration = (-expiresAt.elapsedNow()).coerceAtLeast(Duration.ZERO)

    val isExpired: Boolean get() = expiresAt.hasPassedNow()

    internal companion object {
        fun issue(session: Long, expiresAt: ComparableTimeMark): OpenWindow = OpenWindow(session, expiresAt)
    }
}

/**
 * Timed write windows per cluster.
 *
 * Only [OpenWriteWindow] can open a window, and only with a re-authentication proof that [verifier] redeems. [open] is
 * internal so that no feature module can call it; closing is always safe and stays public. The verifier is fixed here,
 * when the app's graph builds its one window, so no caller can open a window with a verifier of its own.
 *
 * The app has one window, built by its graph. A second one would not help a breach: it opens only with its own fixed
 * verifier, and a guard on it is a second authority whose tickets the ports refuse ([WriteTicket.claim]). The private
 * constructor is defence in depth (a type alias cannot reach it; Metro's generated factory can, behind an error-level
 * deprecation no module may suppress). Tests build theirs through `domain-testing`'s `TestWriteAuthority` ([forTests]).
 *
 * The state sits in [MutableStateFlow]s and changes through atomic updates, so the class is safe to call
 * from any thread without a lock and the UI can observe [windows].
 *
 * The app passes a time source based on `elapsedRealtimeNanos`, which counts deep sleep; the default
 * [TimeSource.Monotonic] pauses then on Android. Either way a window cannot stretch in use, because every window
 * closes when the app goes to the background.
 */
@SingleIn(AppScope::class)
@Inject
class WriteWindow private constructor(
    /** Checks the proof that opens a window: the platform's re-authentication, the one issuer of proofs. */
    private val verifier: ReauthProofVerifier,
    /** The stored clusters: only one with a row here keeps a window ([knows]). */
    private val clusters: ClusterRepository,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    val duration: Duration = DEFAULT_DURATION,
) {
    private val open = MutableStateFlow<Map<ClusterId, OpenWindow>>(emptyMap())
    private val sessions = MutableStateFlow(0L)
    private val epoch = MutableStateFlow(0L)
    private val generation = MutableStateFlow(0L)
    private val lockDue = MutableStateFlow<ComparableTimeMark?>(null)

    /**
     * Windows that were opened and not closed. A window that ran out stays in the map until the next read
     * of [isOpen] or [remaining] notices, so consumers check [OpenWindow.isExpired] as well.
     */
    val windows: StateFlow<Map<ClusterId, OpenWindow>> = open.asStateFlow()

    /**
     * Changes on every [closeAll]. A permit confirmed before the app locked must not be sent after it
     * unlocks, on any cluster, so permits remember the epoch they were confirmed in.
     */
    internal val lockEpoch: Long get() = epoch.value

    /** [lockEpoch] to wait on: a reveal of a Secret's values ends the moment it moves (`RevealGrant.awaitEnd`). */
    internal val lockEpochs: StateFlow<Long> get() = epoch

    /** Whether [proof] is a fresh proof of the platform's prompt for [purpose]; true once per proof. */
    internal suspend fun redeems(proof: ReauthProof, purpose: ReauthPurpose): Boolean = verifier.redeem(proof, purpose)

    /** Whether [cluster] is stored: without its row no window stays open on it. */
    internal suspend fun knows(cluster: ClusterId): Boolean = clusters.find(cluster) != null

    /** How long ago [proof]'s prompt passed, for a proof the verifier still holds ([ReauthProofVerifier.ageOf]). */
    internal fun proofAge(proof: ReauthProof): Duration? = verifier.ageOf(proof)

    /**
     * Opens a window on [cluster], unless the app locked or went to the background since [epoch] was read: a proof the
     * user gave before that must not open a window after it. Null in that case.
     */
    internal fun open(cluster: ClusterId, epoch: Long): OpenWindow? {
        if (lockEpoch != epoch) return null
        val window = OpenWindow.issue(sessions.incrementAndGet(), timeSource.markNow() + duration)
        open.update { it + (cluster to window) }
        // closeAll() bumps the epoch before it clears the map: if it ran between the check above and the update, the
        // epoch moved, and this window must go again.
        if (lockEpoch != epoch) {
            open.update { windows -> if (windows[cluster] === window) windows - cluster else windows }
            return null
        }
        return window
    }

    /**
     * Whether a ticket confirmed in [epoch] (and, on a cluster behind a window, in window [session]) may still go out:
     * the app has not locked or gone to the background since, and the same window is still open.
     */
    internal fun allows(cluster: ClusterId, epoch: Long, session: Long?): Boolean =
        lockEpoch == epoch && (session == null || current(cluster)?.session == session)

    /**
     * Suspends while what a ticket confirmed in [epoch] and window [session] relied on still holds, and returns why it
     * stopped: the app locked or went to the background ([Lapse.LOCKED]), or the window closed or ran out
     * ([Lapse.WINDOW_CLOSED]). An exec session lives only as long as the ticket it was opened with would still be good:
     * a shell is a write channel, so it must not stay open on production after its window closed. A lock or a close
     * ends the wait at once; a window that runs out is noticed within [LAPSE_CHECK].
     */
    internal suspend fun awaitLapse(cluster: ClusterId, epoch: Long, session: Long?): Lapse {
        while (true) {
            if (lockEpoch != epoch) return Lapse.LOCKED
            if (session != null && current(cluster)?.session != session) return Lapse.WINDOW_CLOSED
            withTimeoutOrNull(LAPSE_CHECK) { merge(open.drop(1), this@WriteWindow.epoch.drop(1)).first() }
        }
    }

    internal enum class Lapse { LOCKED, WINDOW_CLOSED }

    /**
     * Moves only when the app locks ([locked]), not on a trip to the background as [lockEpoch] does: a port-forward
     * outlives its window and the background, and ends on the lock. A ticket remembers it, so a connection of a forward
     * accepted after the lock is refused ([WriteTicket.sessionHolds]).
     */
    internal val lockGeneration: Long get() = generation.value

    /** [lockGeneration] to wait on: a manifest's sealed values are dropped the moment it moves (`ManifestSeals`). */
    internal val lockGenerations: StateFlow<Long> get() = generation

    /**
     * The app locks: called by `LockApp` before it stops the forwards, so a connection accepted in the instant between
     * the lock and the listener's close is refused. Ends the lock's deadline too.
     */
    internal fun locked() {
        generation.update { it + 1 }
        lockDue.value = null
    }

    /**
     * When the app locks at the latest, while it is in the background, or null in the foreground (`LockApp.dueAt`). The
     * check of a running forward enforces it itself ([forwardHolds]) instead of waiting for the lock's timer, which may
     * pause in deep sleep; the mark runs on the clock of the app's lock, which counts deep sleep.
     */
    internal fun lockDueAt(deadline: ComparableTimeMark?) {
        lockDue.value = deadline
    }

    /** Whether the app has not locked since [generation] was read, and its lock's deadline, if any, has not passed. */
    internal fun forwardHolds(generation: Long): Boolean = lockGeneration == generation && lockDue.value?.hasPassedNow() != true

    fun close(cluster: ClusterId) {
        open.update { it - cluster }
    }

    /**
     * Called when the app goes to the background or locks. Cancels every pending permit as well, and every proof the
     * verifier issued and nobody redeemed yet ([ReauthProofVerifier.revokeAll]): a proof never outlives the trip.
     */
    fun closeAll() {
        epoch.update { it + 1 }
        verifier.revokeAll()
        open.value = emptyMap()
    }

    fun remaining(cluster: ClusterId): Duration = current(cluster)?.remaining() ?: Duration.ZERO

    fun isOpen(cluster: ClusterId): Boolean = current(cluster) != null

    /** The window that is open right now, or null. Removes a window that ran out. */
    internal fun current(cluster: ClusterId): OpenWindow? {
        val window = open.value[cluster] ?: return null
        if (!window.isExpired) return window
        open.update { windows -> if (windows[cluster] === window) windows - cluster else windows }
        return null
    }

    private fun MutableStateFlow<Long>.incrementAndGet(): Long {
        while (true) {
            val before = value
            if (compareAndSet(before, before + 1)) return before + 1
        }
    }

    companion object {
        val DEFAULT_DURATION: Duration = 10.minutes

        /** How soon a window that ran out ends what lives on it; closing and locking end it at once. */
        internal val LAPSE_CHECK: Duration = 1.seconds

        /** A window of its own, for `domain-testing`'s `TestWriteAuthority` only. */
        @SecondWriteAuthority
        fun forTests(
            verifier: ReauthProofVerifier,
            clusters: ClusterRepository,
            timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
            duration: Duration = DEFAULT_DURATION,
        ): WriteWindow = WriteWindow(verifier, clusters, timeSource, duration)
    }
}
