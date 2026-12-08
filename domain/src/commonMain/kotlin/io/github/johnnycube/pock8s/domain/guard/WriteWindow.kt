package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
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
 * clock must not stretch a window.
 */
class OpenWindow internal constructor(val session: Long, val expiresAt: ComparableTimeMark) {
    /** Drives the countdown in the cluster chip. */
    fun remaining(): Duration = (-expiresAt.elapsedNow()).coerceAtLeast(Duration.ZERO)

    val isExpired: Boolean get() = expiresAt.hasPassedNow()
}

/**
 * Timed write windows per cluster.
 *
 * Only [OpenWriteWindow] can open a window, and only with a re-authentication proof. [open] is internal so
 * that no feature module can call it; closing is always safe and stays public.
 *
 * The state sits in [MutableStateFlow]s and changes through atomic updates, so the class is safe to call
 * from any thread without a lock and the UI can observe [windows].
 *
 * The app passes a time source based on `elapsedRealtimeNanos`, which counts deep sleep; the default
 * [TimeSource.Monotonic] pauses then on Android. Either way a window cannot stretch in use, because every window
 * closes when the app goes to the background.
 */
class WriteWindow(
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    val duration: Duration = DEFAULT_DURATION,
) {
    private val open = MutableStateFlow<Map<ClusterId, OpenWindow>>(emptyMap())
    private val sessions = MutableStateFlow(0L)
    private val epoch = MutableStateFlow(0L)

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

    /**
     * Opens a window on [cluster], unless the app locked or went to the background since [epoch] was read: a proof the
     * user gave before that must not open a window after it. Null in that case.
     */
    internal fun open(cluster: ClusterId, epoch: Long): OpenWindow? {
        if (lockEpoch != epoch) return null
        val window = OpenWindow(sessions.incrementAndGet(), timeSource.markNow() + duration)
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

    fun close(cluster: ClusterId) {
        open.update { it - cluster }
    }

    /** Called when the app goes to the background or locks. Cancels every pending permit as well. */
    fun closeAll() {
        epoch.update { it + 1 }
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
    }
}
