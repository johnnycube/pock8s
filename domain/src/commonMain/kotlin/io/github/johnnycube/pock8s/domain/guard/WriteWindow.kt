package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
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
 * The default [TimeSource.Monotonic] pauses during deep sleep on Android. That cannot stretch a window in
 * use, because every window closes when the app goes to the background; an adapter may still pass a time
 * source based on `elapsedRealtimeNanos`.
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

    internal fun open(cluster: ClusterId): OpenWindow {
        val window = OpenWindow(sessions.incrementAndGet(), timeSource.markNow() + duration)
        open.update { it + (cluster to window) }
        return window
    }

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
    }
}
