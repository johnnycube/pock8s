package io.github.johnnycube.pock8s.domain.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import io.github.johnnycube.pock8s.domain.port.TimeToAct
import io.github.johnnycube.pock8s.domain.time.waitLimit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The one request of another app to open a cluster that waits for pock8s (spec, "Open from another app"). In memory only:
 * a new process starts without one, and nothing of it is saved.
 *
 * - One request at a time; a newer one replaces it, an empty one (no valid server) clears it.
 * - It is handed out only while the app is unlocked, and for [MAX_AGE] after it arrived, on the clock that counts deep
 *   sleep (the app's `TimeSource` is `elapsedRealtime`). For a person who set a longer time to act on the phone it waits
 *   that long, two minutes at most; the time is read as it arrives and stays with it.
 * - A lock that begins after it arrived drops it. A lock that was due before it arrived does not: the request itself
 *   brings the app to the front, and a background timeout found overdue there, or a sleep of the device while the app
 *   was away, locks on that return; so does a lock that began while the app was away and still holds. Such a request
 *   waits for the unlock the user then gives, and counts as one that arrived while the app was locked: the user unlocked
 *   for it.
 * - A single match opens without a question only for a request that brought a locked pock8s to the front ([Pending.askFirst])
 *   and only if the app has not gone to the background since it arrived: the user who leaves without unlocking does not
 *   unlock for it on the return ([wentToBackground]). That mark stays with the request, whatever lock
 *   follows the trip: a lock found on the return reports a time older than the request and keeps it, asking.
 *
 * The app lock reports [lockBegan], [unlocked] and [wentToBackground]; everything else reads [signals] and claims
 * through the use cases.
 */
@SingleIn(AppScope::class)
@Inject
class ClusterOpenRequests(private val timeSource: TimeSource.WithComparableMarks, private val timeToAct: TimeToAct) {
    /** A request as it waits. Compared by identity, so a claim takes exactly the request it matched. */
    class Pending internal constructor(
        val request: OpenClusterRequest,
        /**
         * A single match opens only on a yes. False only for a request that brought a locked pock8s to the front, which the
         * user then unlocked for: it arrived while the app was locked and in the background, or a lock that fell due before
         * it arrived locked the app on its return.
         */
        val askFirst: Boolean,
        internal val arrival: ComparableTimeMark,
        /** How long it waits for the unlock, from its [arrival]. */
        internal val waits: Duration,
        /** The app went to the background after it arrived. Kept for good: no later lock makes it open unasked again. */
        internal val left: Boolean = false,
    ) {
        internal val over: Boolean get() = arrival.elapsedNow() >= waits

        override fun toString(): String = "Pending(${request.servers.size} servers)"
    }

    private class State(val pending: Pending?, val unlocked: Boolean, val version: Long)

    private val state = MutableStateFlow(State(pending = null, unlocked = false, version = 0))

    /** Changes whenever a request arrives, the app locks or unlocks. Holds no request, only whether the app is locked. */
    val signals: Flow<ClusterOpenSignal> =
        state.map { ClusterOpenSignal(locked = !it.unlocked, version = it.version) }.distinctUntilChanged()

    /** [inFront]: an activity of the app is on the screen, so the user may be working in it, or looks at its lock screen. */
    fun offer(request: OpenClusterRequest, inFront: Boolean) {
        val waits = waitLimit(MAX_AGE, timeToAct.asked())
        state.update { current ->
            val pending =
                if (request.isEmpty) null else Pending(request, askFirst = current.unlocked || inFront, timeSource.markNow(), waits)
            State(pending, current.unlocked, current.version + 1)
        }
    }

    /** A lock began; [dueAt] is when it fell due, earlier than now for a lock the app's return found overdue. */
    fun lockBegan(dueAt: ComparableTimeMark) {
        state.update { current ->
            val pending = current.pending?.let { waiting ->
                when {
                    dueAt >= waiting.arrival -> null
                    else -> Pending(waiting.request, askFirst = waiting.left, waiting.arrival, waiting.waits, left = waiting.left)
                }
            }
            State(pending, unlocked = false, version = current.version + 1)
        }
    }

    /**
     * The app went to the background. A waiting request that would open without a question asks first from now on: the
     * user left without unlocking for it (or before the shell took it), so an unlock after the return is not given for
     * it, also when the lock that holds is reported again on the return ([lockBegan]). Asking keeps it; a lock that
     * begins later still drops it.
     */
    fun wentToBackground() {
        state.update { current ->
            val waiting = current.pending
            if (waiting == null || waiting.left) {
                current
            } else {
                val asking = Pending(waiting.request, askFirst = true, waiting.arrival, waiting.waits, left = true)
                State(asking, current.unlocked, current.version + 1)
            }
        }
    }

    fun unlocked() {
        state.update { State(it.pending, unlocked = true, version = it.version + 1) }
    }

    /** The waiting request, null while the app is locked or when its time is over. */
    fun current(): Pending? {
        val now = state.value
        val pending = now.pending ?: return null
        if (!now.unlocked) return null
        if (pending.over) {
            state.update { if (it.pending === pending) State(null, it.unlocked, it.version) else it }
            return null
        }
        return pending
    }

    /** Takes [pending] if it still waits: no newer request came, no lock and not too old. True for one caller only. */
    fun claim(pending: Pending): Boolean {
        var taken = false
        state.update { now ->
            taken = now.pending === pending && now.unlocked && !pending.over
            if (taken) State(null, now.unlocked, now.version) else now
        }
        return taken
    }

    companion object {
        /** How long a request waits for the unlock unless the person asked for more time. */
        val MAX_AGE: Duration = 60.seconds
    }
}

/** What the shell hears of the requests: whether the app is locked, and a [version] that moves with every change. */
data class ClusterOpenSignal(val locked: Boolean, val version: Long)
