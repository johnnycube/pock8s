package io.github.johnnycube.pock8s.domain.forward

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardEnd
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardHandle
import io.github.johnnycube.pock8s.domain.model.PortForwardLimits
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The scheme of a forward's local address. The app cannot know what the pod speaks; a port named for TLS says HTTPS. */
enum class UrlScheme(val prefix: String) {
    HTTP("http://"),
    HTTPS("https://"),
}

/** Where one forward stands. */
sealed interface PortForwardState {
    /** Confirmed, not listening yet. */
    data object Connecting : PortForwardState

    /** The local port listens; [traffic] counts its connections. */
    data class Active(val localPort: Int, val traffic: PortForwardTraffic = PortForwardTraffic()) : PortForwardState

    data class Failed(val failure: PortForwardFailure) : PortForwardState

    /** [localPort] is the port it listened on, or null when it was stopped before it listened. */
    data class Stopped(val reason: PortForwardStopReason, val localPort: Int? = null) : PortForwardState
}

/** One forward as the activity tray and the notification show it. */
data class PortForwardEntry(
    val id: String,
    val cluster: ClusterId,
    val target: PortForwardTarget,
    /** The service the forward was started from, or null when it was started from the pod. */
    val via: ObjectRef?,
    val scheme: UrlScheme,
    /** When it was confirmed, on the clock that counts deep sleep. */
    val since: ComparableTimeMark,
    /** When it ends at the latest ([PortForwardLimits.maxDuration]). */
    val endsBy: ComparableTimeMark,
    val state: PortForwardState,
) {
    /** Connecting or active: the notification shows it and the foreground service runs for it. */
    val running: Boolean get() = state is PortForwardState.Connecting || state is PortForwardState.Active

    /** The local address to open or copy, while it listens. Always on `127.0.0.1`. */
    val url: String? get() = (state as? PortForwardState.Active)?.let { "${scheme.prefix}$LOOPBACK:${it.localPort}" }

    companion object {
        /** The only address a forward listens on (spec, "Security model"). */
        const val LOOPBACK: String = "127.0.0.1"
    }
}

/**
 * Every port-forward of the app, on every cluster: the activity tray and the notification read [entries], and nothing
 * else holds a forward. A forward outlives the screen that started it, so it runs in a scope of its own here, a child
 * of [context], and ends only for the reasons the spec lists ("Port-forward"):
 *
 * - [stop] from the tray or the notification ([PortForwardStopReason.USER]),
 * - [stopAll] on lock (`LockApp`), and when the app leaves the screen while its notifications are off (the Android
 *   shell),
 * - at the lock's deadline in the background ([lockDueAt]), checked here on [timeSource], so a lock timer that pauses
 *   in deep sleep cannot keep a forward running past it,
 * - [stopCluster] when the cluster is removed (`RemoveCluster`),
 * - after [maxDuration] on [timeSource], which must count deep sleep (checked at least every [CHECK]),
 * - and when the forward's handle ends by itself: the cluster's session closed, or a failure every connection would
 *   repeat.
 *
 * Not when a write window closes: the window guards the start only (`StartPortForward`). The first
 * reason wins: a stop that comes after a failure changes nothing. An ended forward stays in [entries] with its state
 * until it is dismissed, so the tray can say why.
 * Safe to call from any thread: the state changes through atomic updates.
 */
class PortForwards(
    private val timeSource: TimeSource.WithComparableMarks,
    context: CoroutineContext,
    private val maxDuration: Duration = PortForwardLimits.maxDuration,
    private val maxRunning: Int = PortForwardLimits.MAX_RUNNING,
) {
    private val scope = CoroutineScope(context + SupervisorJob(context[Job]))
    private val mutableEntries = MutableStateFlow<List<PortForwardEntry>>(emptyList())
    private val slots = MutableStateFlow<Map<String, Slot>>(emptyMap())
    private val counter = MutableStateFlow(0L)

    /** The watch of the lock's deadline, while the app is in the background with forwards running. */
    private val lockWatch = MutableStateFlow<Job?>(null)

    /** Every forward, running or ended and not dismissed, oldest first. */
    val entries: StateFlow<List<PortForwardEntry>> = mutableEntries.asStateFlow()

    /** What runs of one forward: its scope, its handle once it listens, and the reason it was asked to stop. */
    private data class Slot(val scope: CoroutineScope, val handle: PortForwardHandle? = null, val stopReason: PortForwardStopReason? = null)

    /** A forward that was confirmed and has not listened yet. [scope] is where its port runs it. */
    internal class Begun(val id: String, val scope: CoroutineScope)

    /** Whether another forward may start now. */
    val full: Boolean get() = slots.value.size >= maxRunning

    /** Adds a connecting forward, or null when [maxRunning] run already. */
    internal fun begin(cluster: ClusterId, target: PortForwardTarget, via: ObjectRef?, scheme: UrlScheme): Begun? {
        val id = "pf-${counter.incrementAndGet()}"
        val slotScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        var admitted = false
        slots.update { current ->
            admitted = current.size < maxRunning
            if (admitted) current + (id to Slot(slotScope)) else current
        }
        if (!admitted) {
            slotScope.cancel()
            return null
        }
        val now = timeSource.markNow()
        val entry = PortForwardEntry(id, cluster, target, via, scheme, now, now + maxDuration, PortForwardState.Connecting)
        mutableEntries.update { it + entry }
        return Begun(id, slotScope)
    }

    /** The gate did not send it (no window, no matching confirmation, a cancel): it never was a forward. */
    internal fun discard(id: String) {
        var removed: Slot? = null
        slots.update { current ->
            removed = current[id]
            current - id
        }
        mutableEntries.update { entries -> entries.filterNot { it.id == id } }
        removed?.scope?.cancel()
    }

    /**
     * The local port listens. Returns false, and closes [handle], when the forward was stopped meanwhile. Called inside the
     * gate's send, which no cancel interrupts, so a screen that left cannot orphan a running forward.
     */
    internal fun opened(id: String, handle: PortForwardHandle): Boolean {
        var slot: Slot? = null
        slots.update { current ->
            val found = current[id]?.takeIf { it.stopReason == null }
            slot = found
            if (found == null) current else current + (id to found.copy(handle = handle))
        }
        val running = slot
        if (running == null) {
            handle.close()
            // Stopped before it listened: the stop already ended it, with its port unknown then.
            setState(id) { state -> if (state is PortForwardState.Stopped) state.copy(localPort = handle.localPort) else state }
            return false
        }
        // Not over a final state: a stop or the handle's end may have settled it since the slot took the handle.
        setState(id) { state -> if (state.final) state else PortForwardState.Active(handle.localPort, handle.traffic.value) }
        running.scope.launch {
            handle.traffic.collect { traffic ->
                setState(id) { state -> if (state is PortForwardState.Active) state.copy(traffic = traffic) else state }
            }
        }
        running.scope.launch { finish(id, handle.awaitEnd()) }
        val endsBy = mutableEntries.value.firstOrNull { it.id == id }?.endsBy
        if (endsBy != null) {
            running.scope.launch {
                awaitMark(endsBy)
                stop(id, PortForwardStopReason.MAX_DURATION)
            }
        }
        return true
    }

    /**
     * The app locks at [deadline] unless it comes back to the screen first; null when it came back or locked. Every
     * forward stops at that deadline ([PortForwardStopReason.LOCKED]) by this registry's own check, on [timeSource], which
     * counts deep sleep, and at least every [CHECK]: the lock's timer may pause while the device sleeps and fire late,
     * and a forward must not outlive the lock it is bound to. The lock itself still stops them too.
     */
    fun lockDueAt(deadline: ComparableTimeMark?) {
        val watch = if (deadline == null || slots.value.isEmpty()) {
            null
        } else {
            scope.launch {
                awaitMark(deadline)
                stopAll(PortForwardStopReason.LOCKED)
            }
        }
        lockWatch.getAndUpdate { watch }?.cancel()
    }

    /** Returns once [mark] has passed on [timeSource], waking at least every [CHECK] so a late wake-up is caught soon. */
    private suspend fun awaitMark(mark: ComparableTimeMark) {
        while (true) {
            val left = -mark.elapsedNow()
            if (left <= Duration.ZERO) return
            delay(minOf(left, CHECK))
        }
    }

    /** The forward could not start. */
    internal fun failed(id: String, failure: PortForwardFailure) {
        finish(id, PortForwardEnd.Failed(failure))
    }

    /**
     * Stops one forward. Does nothing to one that ended. Returns once the entry's state is final, also when the handle's
     * own end settles it on another thread meanwhile, or another stop came first: the slot is gone only after the state
     * was set ([finish]), and while it is there this call settles the entry itself, with the first reason.
     */
    fun stop(id: String, reason: PortForwardStopReason = PortForwardStopReason.USER) {
        var slot: Slot? = null
        slots.update { current ->
            val found = current[id]
            slot = found
            if (found == null || found.stopReason != null) current else current + (id to found.copy(stopReason = reason))
        }
        val stopping = slot ?: return
        if (stopping.stopReason == null) stopping.handle?.close()
        finish(id, PortForwardEnd.Stopped(reason))
    }

    /** Stops every running forward, on every cluster. Returns once each of them has its final state. */
    fun stopAll(reason: PortForwardStopReason) {
        slots.value.keys.forEach { stop(it, reason) }
    }

    /** Stops every running forward of [cluster]. */
    fun stopCluster(cluster: ClusterId, reason: PortForwardStopReason) {
        val ids = mutableEntries.value.filter { it.cluster == cluster && it.running }.map { it.id }
        ids.forEach { stop(it, reason) }
    }

    /** Removes an ended forward from [entries]. A running one stays; stop it first. */
    fun dismiss(id: String) {
        mutableEntries.update { entries -> entries.filterNot { it.id == id && !it.running } }
    }

    /**
     * Settles [id] once: the first reason to stop it wins over how the handle reports its end. The state is set before the
     * slot goes, and only while it is not final yet, so whoever gets here first decides it and nobody finds the slot gone
     * with the state still running: a [stop] that races the handle's own end on another thread returns with it final.
     */
    private fun finish(id: String, end: PortForwardEnd) {
        val slot = slots.value[id] ?: return
        val localPort = slot.handle?.localPort
        val final = slot.stopReason?.let { PortForwardState.Stopped(it, localPort) } ?: when (end) {
            is PortForwardEnd.Failed -> PortForwardState.Failed(end.failure)
            is PortForwardEnd.Stopped -> PortForwardState.Stopped(end.reason, localPort)
        }
        setState(id) { state -> if (state.final) state else final }
        slots.update { current -> current - id }
        slot.scope.cancel()
    }

    /** Failed or stopped: nothing changes it but the port it listened on, once known ([opened]). */
    private val PortForwardState.final: Boolean get() = this is PortForwardState.Failed || this is PortForwardState.Stopped

    private fun setState(id: String, next: (PortForwardState) -> PortForwardState) {
        mutableEntries.update { entries -> entries.map { if (it.id == id) it.copy(state = next(it.state)) else it } }
    }

    private fun MutableStateFlow<Long>.incrementAndGet(): Long {
        while (true) {
            val before = value
            if (compareAndSet(before, before + 1)) return before + 1
        }
    }

    companion object {
        /** How soon a forward past its maximum duration or the lock's deadline is noticed after the device wakes. */
        val CHECK: Duration = 30.seconds
    }
}
