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
import kotlinx.coroutines.cancelChildren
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
 * of [LogLimits.bufferLines], and of [LogLimits.bufferChars] when the lines are long. At most [LogLimits.maxSources]
 * streams run at once; the rest are reported as over the cap and the user swaps them in through [LogSourceChoice]. A
 * stream that ends while its pod is still there reconnects after a pause that doubles up to [LogLimits.maxRetry], with a
 * marker line, and asks from its last line on, so nothing is shown twice. A previous log that is not available yet right
 * after a crash is asked for again every [LogLimits.notYetRetry], for a bounded time. Pods that join a workload add their
 * sources, pods that leave are marked.
 *
 * An open stream without a line is a quiet container's or a dead one, and nothing tells the two apart for sure. kube-kmp
 * pings HTTP/2 connections and ends a dead one as lost, but HTTP/1.1 has no ping, and a proxy or the API server answers
 * it while the hop behind it is dead. So a followed stream without a line for [LogLimits.quietAfter] is asked for again from
 * its last line, without a marker: if the container was only quiet, nothing shows, and if not, the missed lines come.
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

        /**
         * The log had no line when it was looked at, so every line it has now is new. Then the user's tail would leave out
         * lines without a word. False again with the first line.
         */
        var foundEmpty = false

        /** A line came, with or without a timestamp. */
        var lined = false

        /** When the log was first asked for, for a source that has no line to ask from yet. */
        var askedAt: Instant? = null

        fun status() = LogSourceStatus(source, index, podIndex, containerIndex, init, followed, overCap, state)
    }

    /** What the attempts at one source's log came to so far. Guarded by [lock]. */
    private class Tries {
        /** Pauses since the last good stream; each one doubles the next. */
        var pauses = 0
        var losses = 0
        var notYet = 0

        /** The last stream was lost and none has opened since: the connection has to prove itself first. */
        var suspect = false

        /** The stream was asked for again only because it was quiet, and the new one has not proven itself yet. */
        var askedAgain = false

        fun healthy() {
            pauses = 0
            losses = 0
            askedAgain = false
        }
    }

    /** How a stream ended: with [failure], [quiet] and given up by the follow, or cleanly. */
    private class StreamEnd(val failure: LogFailure?, val quiet: Boolean)

    /** What one stream showed of itself. Guarded by [lock]. */
    private class Heard(
        /** The server answered over this connection: to the check before the stream, or with a line. */
        var answered: Boolean,
    ) {
        var events = 0L

        /** Open for [LogLimits.maxRetry], as far as the port can tell: it reports a silent request as opened too. */
        var stayedOpen = false
    }

    private val lock = Mutex()
    private val buffer = LogBuffer(limits.bufferLines, limits.bufferChars, resume?.state?.entries.orEmpty(), resume?.state?.dropped ?: 0)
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
                val slot = slots[entry.source]
                if (entry is LogEntry.Line && slot != null) {
                    slot.lined = true
                    entry.line.timestamp?.let { slot.lastTimestamp = it }
                }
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
        val tries = Tries()
        var request = lock.withLock { requestFor(slot, reconnect = false) }
        while (true) {
            val end = read(slot, self, request, tries)
            if (end.quiet) {
                request = lock.withLock { askAgain(slot, self, tries) } ?: return
                continue
            }
            // A denied log at runtime: the cached answer for `get pods/log` was wrong or unknown, so the next check asks again.
            (end.failure as? LogFailure.Forbidden)?.let { session.accessCache.invalidate(it.failure.namespace) }
            val failure = end.failure?.let { identified(it) }
            val pause = lock.withLock {
                val passing = isPassing(failure, tries)
                if (failure is LogFailure.ConnectionLost || failure is LogFailure.NotRetrievable || passing) tries.losses++
                if (failure is LogFailure.ConnectionLost) tries.suspect = true
                if (failure is LogFailure.PreviousNotAvailableYet) tries.notYet++
                afterEnd(slot, self, failure, tries).also { tries.pauses++ }
            }
            changed.trySend(Unit)
            if (pause == null) return
            delay(pause)
            request = lock.withLock { requestFor(slot, reconnect = true).copy(checkFirst = tries.suspect) }
        }
    }

    /**
     * Reads one stream to its end, or until it was open and without a line for [LogLimits.quietAfter]. A log that is not
     * followed has an end of its own and is never given up.
     *
     * A stream that stayed open for [LogLimits.maxRetry] ends a row of losses only when the server is known to have
     * answered: the port reports a request without any answer as opened after a moment, and such a request that fails
     * later is one more loss.
     */
    private suspend fun read(slot: Slot, self: Job, request: LogRequest, tries: Tries): StreamEnd = coroutineScope {
        var failure: LogFailure? = null
        var quiet = false
        val heard = Heard(answered = request.checkFirst)
        val stream = launch {
            session.logs.stream(slot.source, request).collect { event ->
                lock.withLock {
                    heard.events++
                    if (slot.job !== self) return@withLock
                    when (event) {
                        // On a slow link the port reports an answer as opened before its error arrives. A previous log
                        // that is not available yet stays so until a line or a clean end, so the screen does not blink.
                        LogEvent.Opened -> {
                            if (slot.state != NOT_YET) slot.state = LogSourceState.Streaming
                            tries.suspect = false
                            this@coroutineScope.launch {
                                delay(limits.maxRetry)
                                lock.withLock {
                                    heard.stayedOpen = true
                                    if (heard.answered) tries.healthy()
                                }
                            }
                        }
                        is LogEvent.Line -> {
                            heard.answered = true
                            if (accept(slot, event.line)) {
                                tries.healthy()
                                tries.notYet = 0
                            }
                        }
                        is LogEvent.Failed -> failure = event.failure
                    }
                }
                changed.trySend(Unit)
            }
        }
        if (request.follow) {
            launch {
                awaitQuiet(slot, heard)
                quiet = true
                stream.cancel()
            }
        }
        stream.join()
        coroutineContext.cancelChildren()
        lock.withLock {
            // A clean end is an answer as well.
            if (failure == null && !quiet && heard.stayedOpen) tries.healthy()
            val empty = failure == null || failure is LogFailure.WaitingToStart || heard.stayedOpen
            if (slot.job === self && request.follow && !slot.lined && empty) slot.foundEmpty = true
        }
        StreamEnd(failure, quiet && failure == null)
    }

    /**
     * Returns when the stream was open and without an event for [LogLimits.quietAfter], looked at [QUIET_CHECKS] times in it.
     * Never for a source whose lines have no timestamp: without one to go on from, everything would come twice.
     */
    private suspend fun awaitQuiet(slot: Slot, heard: Heard) {
        var before = 0L
        var still = 0
        while (still < QUIET_CHECKS) {
            delay(limits.quietAfter / QUIET_CHECKS)
            lock.withLock {
                // Before the stream opened there is nothing to be quiet: the port reports what went wrong.
                val silent = heard.events > 0 && heard.events == before
                val resumable = !slot.lined || slot.lastTimestamp != null
                still = if (silent && resumable) still + 1 else 0
                before = heard.events
            }
        }
    }

    /**
     * The next request of a source whose stream went quiet, or null when there is nothing left to ask for. The source keeps its
     * state and gets no marker: for a container that has nothing to say this is no interruption.
     */
    private fun askAgain(slot: Slot, self: Job, tries: Tries): LogRequest? {
        if (slot.job !== self) return null
        if (pods[slot.source.pod]?.present == false) {
            slot.done = true
            slot.job = null
            return null
        }
        tries.askedAgain = true
        return requestFor(slot, reconnect = true).copy(checkFirst = true)
    }

    /**
     * True when a server that is busy or failing for now answered a stream that was asked for again without need: the one before
     * may have been good, so this must not end the follow.
     */
    private fun isPassing(failure: LogFailure?, tries: Tries): Boolean {
        val cause = (failure as? LogFailure.Other)?.failure
        return tries.askedAgain && (cause is KubeFailure.TooManyRequests || (cause is KubeFailure.Server && cause.code >= SERVER_ERROR))
    }

    private fun accept(slot: Slot, line: LogLine): Boolean {
        val timestamp = line.timestamp
        val shownUntil = slot.dedupeUntil
        if (shownUntil != null) {
            if (timestamp != null && timestamp <= shownUntil) return false
            slot.dedupeUntil = null
        }
        if (timestamp != null) slot.lastTimestamp = timestamp
        // Cut again: cleaning turns one tab into several spaces.
        val clean = LogText.clean(line.text)
        val text = LogText.cut(clean)
        buffer.line(line.copy(source = slot.source, text = text, truncated = line.truncated || text.length < clean.length))
        slot.state = LogSourceState.Streaming
        slot.interrupted = false
        slot.foundEmpty = false
        slot.lined = true
        return true
    }

    /**
     * Decides what follows the end of a stream. Returns the pause before the next attempt, or null to stop.
     *
     * A previous log that is not available yet is asked for again at a fixed pause, for a bounded time longer than the
     * kubelet's back-off: the log reads as soon as the back-off is over, and a growing pause would only show it later. A
     * waiting source keeps its state between attempts, so the screen keeps its explanation instead of blinking.
     */
    private fun afterEnd(slot: Slot, self: Job, failure: LogFailure?, tries: Tries): Duration? {
        if (slot.job !== self) return null
        val pod = pods[slot.source.pod]
        val now = clock.now()
        val stop: LogSourceState? = when {
            pod?.present == false -> LogSourceState.Removed
            // Nothing more will come: the previous container, a finished init container, a finished pod.
            failure == null && (options.previous || slot.init || pod?.finished == true) -> LogSourceState.Complete
            // The pod ended before this container started (evicted, past its deadline), so it never will.
            failure is LogFailure.WaitingToStart && pod?.finished == true -> LogSourceState.Complete
            failure == null -> null.also {
                interrupt(slot, LogMarker.StreamEnded, now)
                slot.state = LogSourceState.Retrying(null)
            }
            failure is LogFailure.WaitingToStart -> null.also { slot.state = LogSourceState.Retrying(failure) }
            failure is LogFailure.ConnectionLost && tries.losses <= limits.maxReconnects -> null.also {
                interrupt(slot, LogMarker.ConnectionLost, now)
                slot.state = LogSourceState.Retrying(failure)
            }
            // The answer came whole and without lines; the stream end before it, if any, is marked already.
            failure is LogFailure.NotRetrievable && tries.losses <= limits.maxReconnects ->
                null.also { slot.state = LogSourceState.Retrying(failure) }
            isPassing(failure, tries) && tries.losses <= limits.maxReconnects ->
                null.also { slot.state = LogSourceState.Retrying(failure) }
            failure is LogFailure.PreviousNotAvailableYet && tries.notYet <= limits.notYetRetries -> {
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
        repeat(tries.pauses) { pause = (pause * 2).coerceAtMost(limits.maxRetry) }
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
     * The server rounds `sinceTime` down to the second, so [Slot.dedupeUntil] drops what was shown already. A source
     * without a line keeps the start the user's since had at first: "the last minute" of a later request would leave out
     * what came in between. For the same reason a reconnect to a log that was empty before ([Slot.foundEmpty]) asks for as
     * much as the buffer holds instead of the user's tail. If that log only looked empty because no answer ever came, the
     * user gets more than their tail, not a gap.
     */
    private fun requestFor(slot: Slot, reconnect: Boolean): LogRequest {
        val follow = !options.previous
        val last = slot.lastTimestamp
        slot.dedupeUntil = last
        val now = clock.now()
        val asked = slot.askedAt ?: now
        slot.askedAt = asked
        val waited = (now - asked).coerceAtLeast(Duration.ZERO)
        return when {
            last == null -> {
                val tail = options.tailLines?.let { if (reconnect && slot.foundEmpty) maxOf(it, limits.bufferLines) else it }
                LogRequest(follow, options.previous, tail, options.since?.let { LogSince.Ago(it + waited) })
            }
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

        /** How often within [LogLimits.quietAfter] the follow looks whether a line came. */
        const val QUIET_CHECKS = 10

        const val SERVER_ERROR = 500
    }
}
