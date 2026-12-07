package io.github.johnnycube.pock8s.domain.usecase.logs

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogEvent
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLimits
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogPhase
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogResume
import io.github.johnnycube.pock8s.domain.model.LogSince
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogSourceChoice
import io.github.johnnycube.pock8s.domain.model.LogSourceState
import io.github.johnnycube.pock8s.domain.model.LogSourceStatus
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.LogText
import io.github.johnnycube.pock8s.domain.model.LogsState
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import io.github.johnnycube.pock8s.domain.usecase.identified
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Follows the log of a container, a pod or a workload (backlog M5-1, spec "Logs, terminal and editing").
 *
 * Every source is one stream of its own, appended in the order its server sends it, so the merged buffer keeps each
 * pod and container in strict order; between sources there is no global clock order, only arrival. The buffer is a ring
 * of [LogLimits.bufferLines]. At most [LogLimits.maxSources] streams run at once; the rest are reported as over the cap
 * and the user swaps them in through [LogSourceChoice]. A stream that ends while its pod is still there reconnects after
 * a pause that doubles up to [LogLimits.maxRetry], with a marker line, and asks from its last line on, so nothing is
 * shown twice. A previous log that is not available yet right after a crash is asked for again every
 * [LogLimits.notYetRetry], for a bounded time. Pods that join a workload add their sources, pods that leave are marked.
 *
 * States are batched: at most one per [LogLimits.batchWindow], and none while nothing changes. Lines live in memory only.
 *
 * [resume] continues a follow that stopped, for example while the screen was in the background: the buffer, the
 * sources and their colours stay, the marker of [LogResume] says why, and each stream starts with a fresh tail after
 * its last line.
 */
@Inject
class FollowLogs(
    private val sessions: ClusterSessions,
    private val clock: Clock,
) {
    operator fun invoke(
        cluster: ClusterId,
        target: LogTarget,
        options: LogOptions = LogOptions(),
        choice: Flow<LogSourceChoice> = flowOf(LogSourceChoice()),
        resume: LogResume? = null,
        limits: LogLimits = LogLimits(),
    ): Flow<LogsState> = sessions.flowIn(cluster, { failure -> failed(target, options, limits, resume, failure) }) { session ->
        channelFlow { LogFollow(session, target, options, limits, resume, clock).run(this, choice) }
            // Every state is complete, so a slow collector only needs the latest.
            .buffer(Channel.CONFLATED)
    }

    private fun failed(target: LogTarget, options: LogOptions, limits: LogLimits, resume: LogResume?, failure: KubeFailure) = LogsState(
        target = target,
        options = options,
        phase = LogPhase.Failed(LogFailure.of(failure)),
        sources = resume?.state?.sources.orEmpty().map { it.copy(followed = false, overCap = false, state = LogSourceState.Idle) },
        entries = resume?.state?.entries.orEmpty(),
        dropped = resume?.state?.dropped ?: 0,
        limits = limits,
    )
}

/** One follow over one session. All state is guarded by [lock]; streams run in the follow's scope. */
private class LogFollow(
    private val session: ClusterSession,
    private val target: LogTarget,
    private val options: LogOptions,
    private val limits: LogLimits,
    resume: LogResume?,
    private val clock: Clock,
) {
    private class PodSlot(val name: String, val index: Int) {
        /** Null for a pod restored from a resume that the topology has not confirmed yet. */
        var present: Boolean? = true
        var uid: String? = null
        var finished: Boolean = false
        var containers: Int = 0
    }

    private class Slot(val source: LogSource, val index: Int, val podIndex: Int, val containerIndex: Int, var init: Boolean) {
        var followed = false
        var overCap = false
        var state: LogSourceState = LogSourceState.Idle
        var job: Job? = null

        /** Stopped for good (failed or complete) until it is unfollowed and followed again, or its pod comes back. */
        var done = false
        var lastTimestamp: Instant? = null

        /** After a reconnect from [lastTimestamp], lines up to this time were shown already. */
        var dedupeUntil: Instant? = null
        var restarts: Int? = null

        /** A marker for the current interruption is in the buffer; the next line ends the interruption. */
        var interrupted = false

        fun status() = LogSourceStatus(source, index, podIndex, containerIndex, init, followed, overCap, state)
    }

    private val lock = Mutex()
    private val buffer = LogBuffer(limits.bufferLines, resume?.state?.entries.orEmpty(), resume?.state?.dropped ?: 0)
    private val pods = LinkedHashMap<String, PodSlot>()
    private val slots = LinkedHashMap<LogSource, Slot>()
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private var phase: LogPhase = LogPhase.Resolving
    private var choice = LogSourceChoice()
    private var podCounter = 0
    private var sourceCounter = 0

    /** Pods seen after the first topology are announced with a marker; the first ones are simply the target. */
    private var announce = false
    private lateinit var scope: CoroutineScope

    init {
        resume?.state?.let { previous ->
            previous.sources.sortedBy { it.index }.forEach { status ->
                val pod = pods.getOrPut(status.source.pod) { PodSlot(status.source.pod, status.podIndex).also { it.present = null } }
                pod.containers = maxOf(pod.containers, status.containerIndex + 1)
                slots[status.source] = Slot(status.source, status.index, status.podIndex, status.containerIndex, status.init)
            }
            podCounter = (pods.values.maxOfOrNull { it.index } ?: -1) + 1
            sourceCounter = (slots.values.maxOfOrNull { it.index } ?: -1) + 1
            previous.entries.forEach { entry ->
                if (entry is LogEntry.Line) entry.line.timestamp?.let { slots[entry.source]?.lastTimestamp = it }
            }
            announce = previous.sources.isNotEmpty()
        }
        resume?.let { buffer.marker(null, it.marker, clock.now()) }
    }

    suspend fun run(out: ProducerScope<LogsState>, choices: Flow<LogSourceChoice>) = coroutineScope {
        scope = this
        out.send(lock.withLock { snapshot() })
        launch {
            for (signal in changed) {
                delay(limits.batchWindow)
                out.send(lock.withLock { snapshot() })
            }
        }
        launch {
            choices.distinctUntilChanged().collect { next ->
                lock.withLock {
                    choice = next
                    reconcile()
                }
                changed.trySend(Unit)
            }
        }
        LogTopology.observe(session, target).collect { resolved ->
            val topology = if (resolved is Topology.Failed) Topology.Failed(identified(resolved.failure)) else resolved
            lock.withLock { apply(topology) }
            changed.trySend(Unit)
        }
    }

    /** A denial says whom it was made to, for the command an admin checks it with. */
    private suspend fun identified(failure: LogFailure): LogFailure =
        if (failure is LogFailure.Forbidden) LogFailure.Forbidden(session.identified(failure.failure)) else failure

    private fun apply(topology: Topology) {
        when (topology) {
            // A relist keeps the sources it had; only the first resolution shows as loading.
            Topology.Resolving -> if (phase !is LogPhase.Following) phase = LogPhase.Resolving
            is Topology.Failed -> {
                phase = LogPhase.Failed(topology.failure)
                slots.values.forEach { slot ->
                    slot.job?.cancel()
                    slot.job = null
                    slot.done = false
                    if (slot.state != LogSourceState.Removed) slot.state = LogSourceState.Idle
                }
            }
            is Topology.Ready -> {
                phase = LogPhase.Following
                updatePods(topology.pods)
                reconcile()
            }
        }
    }

    private fun updatePods(infos: List<PodInfo>) {
        val now = clock.now()
        val seen = HashSet<String>()
        for (info in infos) {
            seen += info.name
            val known = pods[info.name]
            val pod = known ?: PodSlot(info.name, podCounter++).also { pods[info.name] = it }
            val replaced = known?.present == true && known.uid != null && info.uid != null && known.uid != info.uid
            when {
                known == null -> if (announce) buffer.marker(null, LogMarker.PodAdded, now, info.name)
                replaced || known.present == false -> {
                    if (replaced) buffer.marker(null, LogMarker.PodRemoved, now, info.name)
                    buffer.marker(null, LogMarker.PodAdded, now, info.name)
                    slots.values.filter { it.source.pod == info.name }.forEach { slot ->
                        slot.job?.cancel()
                        slot.job = null
                        slot.done = false
                        slot.restarts = null
                        slot.state = LogSourceState.Idle
                    }
                }
            }
            pod.present = true
            pod.uid = info.uid ?: pod.uid
            pod.finished = info.finished
            for (container in info.containers) {
                val source = LogSource(target.namespace, info.name, container.name)
                val slot = slots.getOrPut(source) { Slot(source, sourceCounter++, pod.index, pod.containers++, container.init) }
                slot.init = container.init
                val before = slot.restarts
                val after = container.restarts
                if (before != null && after != null && after > before) buffer.marker(source, LogMarker.ContainerRestarted(after), now)
                if (after != null) slot.restarts = after
                if (slot.state == LogSourceState.Removed) {
                    slot.state = LogSourceState.Idle
                    slot.done = false
                }
            }
        }
        for (pod in pods.values) {
            if (pod.name in seen || pod.present == false) continue
            buffer.marker(null, LogMarker.PodRemoved, now, pod.name)
            pod.present = false
            // A running stream is left to end on its own: the last lines of a stopping pod matter most.
            slots.values.filter { it.source.pod == pod.name }.forEach { it.state = LogSourceState.Removed }
        }
        announce = true
    }

    private fun reconcile() {
        val following = phase is LogPhase.Following
        val eligible = slots.values.filter { it.state != LogSourceState.Removed && pods[it.source.pod]?.present != false }
        val included = eligible.filter { it.source in choice.included }
        val auto = eligible.filter { it.source !in choice.included && it.source !in choice.excluded }
        val followed = (included + auto).take(limits.maxSources).toSet()
        for (slot in slots.values) {
            val removed = slot.state == LogSourceState.Removed
            slot.followed = slot in followed
            slot.overCap = !removed && !slot.followed && slot.source !in choice.excluded
            when {
                slot.followed && following && slot.job == null && !slot.done -> start(slot)
                !slot.followed && !removed -> {
                    slot.job?.cancel()
                    slot.job = null
                    slot.done = false
                    slot.state = LogSourceState.Idle
                }
            }
        }
    }

    private fun start(slot: Slot) {
        slot.state = LogSourceState.Connecting
        slot.job = scope.launch { follow(slot) }
    }

    private suspend fun follow(slot: Slot) {
        val self = currentCoroutineContext().job
        var request = lock.withLock { requestFor(slot, reconnect = false) }
        var attempts = 0
        var losses = 0
        var notYet = 0
        while (true) {
            var failure: LogFailure? = null
            session.logs.stream(slot.source, request).collect { event ->
                lock.withLock {
                    if (slot.job !== self) return@withLock
                    when (event) {
                        // On a slow link the port reports an answer as opened before its error arrives. A previous log
                        // that is not available yet stays so until a line or a clean end, so the screen does not blink.
                        LogEvent.Opened -> if (slot.state != NOT_YET) slot.state = LogSourceState.Streaming
                        is LogEvent.Line -> if (accept(slot, event.line)) {
                            attempts = 0
                            losses = 0
                            notYet = 0
                        }
                        is LogEvent.Failed -> failure = event.failure
                    }
                }
                changed.trySend(Unit)
            }
            if (failure is LogFailure.ConnectionLost || failure is LogFailure.NotRetrievable) losses++
            if (failure is LogFailure.PreviousNotAvailableYet) notYet++
            // A denied log at runtime: the cached answer for `get pods/log` was wrong or unknown, so the next check asks again.
            (failure as? LogFailure.Forbidden)?.let { session.accessCache.invalidate(it.failure.namespace) }
            failure = failure?.let { identified(it) }
            val pause = lock.withLock { afterEnd(slot, self, failure, attempts, losses, notYet) }
            changed.trySend(Unit)
            if (pause == null) return
            attempts++
            delay(pause)
            request = lock.withLock { requestFor(slot, reconnect = true) }
        }
    }

    private fun accept(slot: Slot, line: LogLine): Boolean {
        val timestamp = line.timestamp
        val shownUntil = slot.dedupeUntil
        if (shownUntil != null) {
            if (timestamp != null && timestamp <= shownUntil) return false
            slot.dedupeUntil = null
        }
        if (timestamp != null) slot.lastTimestamp = timestamp
        buffer.line(line.copy(source = slot.source, text = LogText.clean(line.text)))
        slot.state = LogSourceState.Streaming
        slot.interrupted = false
        return true
    }

    /**
     * Decides what follows the end of a stream. Returns the pause before the next attempt, or null to stop.
     *
     * A previous log that is not available yet is asked for again at a fixed pause, for a bounded time longer than the
     * kubelet's back-off: the log reads as soon as the back-off is over, and a growing pause would only show it later. A
     * waiting source keeps its state between attempts, so the screen keeps its explanation instead of blinking.
     */
    private fun afterEnd(slot: Slot, self: Job, failure: LogFailure?, attempts: Int, losses: Int, notYet: Int): Duration? {
        if (slot.job !== self) return null
        val pod = pods[slot.source.pod]
        val now = clock.now()
        val stop: LogSourceState? = when {
            pod?.present == false -> LogSourceState.Removed
            // Nothing more will come: the previous container, a finished init container, a finished pod.
            failure == null && (options.previous || slot.init || pod?.finished == true) -> LogSourceState.Complete
            failure == null -> null.also {
                interrupt(slot, LogMarker.StreamEnded, now)
                slot.state = LogSourceState.Retrying(null)
            }
            failure is LogFailure.WaitingToStart -> null.also { slot.state = LogSourceState.Retrying(failure) }
            failure is LogFailure.ConnectionLost && losses <= limits.maxReconnects -> null.also {
                interrupt(slot, LogMarker.ConnectionLost, now)
                slot.state = LogSourceState.Retrying(failure)
            }
            // The answer came whole and without lines; the stream end before it, if any, is marked already.
            failure is LogFailure.NotRetrievable && losses <= limits.maxReconnects ->
                null.also { slot.state = LogSourceState.Retrying(failure) }
            failure is LogFailure.PreviousNotAvailableYet && notYet <= limits.notYetRetries -> {
                slot.state = LogSourceState.Retrying(failure)
                return limits.notYetRetry
            }
            else -> LogSourceState.Failed(failure)
        }
        if (stop != null) {
            slot.state = stop
            slot.done = true
            slot.job = null
            return null
        }
        var pause = limits.firstRetry
        repeat(attempts) { pause = (pause * 2).coerceAtMost(limits.maxRetry) }
        return pause.coerceAtMost(limits.maxRetry)
    }

    private fun interrupt(slot: Slot, marker: LogMarker, now: Instant) {
        if (slot.interrupted) return
        buffer.marker(slot.source, marker, now)
        slot.interrupted = true
    }

    /**
     * The first request uses the user's tail and since; a source that has lines already (a resume, or followed again)
     * asks from its last line with the user's tail, and a reconnect asks from its last line for as much as the buffer holds.
     * The server rounds `sinceTime` down to the second, so [Slot.dedupeUntil] drops what was shown already.
     */
    private fun requestFor(slot: Slot, reconnect: Boolean): LogRequest {
        val follow = !options.previous
        val last = slot.lastTimestamp
        slot.dedupeUntil = last
        return when {
            last == null -> LogRequest(follow, options.previous, options.tailLines, options.since?.let { LogSince.Ago(it) })
            reconnect -> LogRequest(follow, options.previous, limits.bufferLines, LogSince.At(last))
            else -> LogRequest(follow, options.previous, options.tailLines, LogSince.At(last))
        }
    }

    private fun snapshot(): LogsState = LogsState(
        target = target,
        options = options,
        phase = phase,
        sources = slots.values.sortedBy { it.index }.map { it.status() },
        entries = buffer.snapshot(),
        dropped = buffer.dropped,
        limits = limits,
    )

    private companion object {
        /** A previous log asked for again after the kubelet's "not yet". */
        val NOT_YET = LogSourceState.Retrying(LogFailure.PreviousNotAvailableYet)
    }
}
