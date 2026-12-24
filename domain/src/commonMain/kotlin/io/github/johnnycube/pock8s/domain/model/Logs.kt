package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * What the log viewer follows (spec, "Logs, terminal and editing"; backlog M5-1). Routes store the target and the
 * options, never lines: logs may contain secrets, and secret contents never reach disk.
 */
sealed interface LogTarget {
    /** The object the target names: the pod, or the workload. */
    val ref: ObjectRef

    val namespace: String get() = ref.namespace.orEmpty()

    /** One container of a pod, where the drill "container leads to logs" ends. */
    data class Container(val pod: ObjectRef, val container: String) : LogTarget {
        override val ref: ObjectRef get() = pod
    }

    /** Every container of a pod, init containers when [includeInit]. */
    data class Pod(val pod: ObjectRef, val includeInit: Boolean = false) : LogTarget {
        override val ref: ObjectRef get() = pod
    }

    /**
     * The pods a workload selects, followed while pods come and go. The workload's `spec.selector` finds the pods and its
     * pod template names the containers, so pods of one workload share their sources' shape.
     */
    data class Workload(val workload: ObjectRef, val includeInit: Boolean = false) : LogTarget {
        override val ref: ObjectRef get() = workload
    }

    companion object {
        /** Kinds with a `spec.selector` and a pod template, as the drill table of the spec lists them. */
        val WORKLOAD_KINDS: Set<GroupKind> = setOf(
            GroupKind.DEPLOYMENT,
            GroupKind.STATEFUL_SET,
            GroupKind.DAEMON_SET,
            GroupKind.REPLICA_SET,
            GroupKind.JOB,
        )

        /** The target of an object: a pod, one container of it, or a workload. Null for other kinds and cluster-scoped refs. */
        fun of(ref: ObjectRef, container: String? = null): LogTarget? = when {
            ref.namespace.isNullOrEmpty() -> null
            ref.kind == GroupKind.POD -> if (container != null) Container(ref, container) else Pod(ref)
            ref.kind in WORKLOAD_KINDS -> Workload(ref)
            else -> null
        }
    }
}

/** One container of one pod: what one log stream reads. */
data class LogSource(val namespace: String, val pod: String, val container: String) {
    val podRef: ObjectRef get() = ObjectRef(GroupKind.POD, namespace, pod)

    /** `pod/container`, as the source list and copied lines show it. */
    val label: String get() = "$pod/$container"
}

/** One line of a container's log. [text] has no line break; [truncated] says it was cut at [MAX_LENGTH]. */
data class LogLine(
    val source: LogSource,
    /** The time the container runtime stamped on the line. Null when the server sent none. */
    val timestamp: Instant?,
    val text: String,
    val truncated: Boolean = false,
) {
    companion object {
        /** Longest line the adapter passes on and the buffer keeps, in characters ([LogText.cut]). */
        const val MAX_LENGTH: Int = 16 * 1024
    }
}

/**
 * What the user asked for. [timestamps] is display only: the port always delivers the server's timestamps, because the
 * follow needs them to reconnect without gaps or duplicates, so toggling them never reopens a stream.
 */
data class LogOptions(
    /** The log of the previous, terminated container: what a CrashLoopBackOff pod printed before it died. */
    val previous: Boolean = false,
    val timestamps: Boolean = false,
    /** Lines from the end of the log to start with. Null for the whole log. */
    val tailLines: Int? = DEFAULT_TAIL_LINES,
    /** Only lines newer than this. Combined with [tailLines] by the server. */
    val since: Duration? = null,
) {
    companion object {
        /** Twelve sources with 200 lines each fit the 5,000 line buffer with room to follow. */
        const val DEFAULT_TAIL_LINES: Int = 200
    }
}

/** Where a log request starts. The API has two exclusive forms. */
sealed interface LogSince {
    /** `sinceSeconds`: the user's choice, such as the last five minutes. */
    data class Ago(val duration: Duration) : LogSince

    /** `sinceTime`: a reconnect, from the last line received. The server rounds it down to the second. */
    data class At(val time: Instant) : LogSince
}

/** One request to the log subresource, as the follow builds it. */
data class LogRequest(
    /** Keep the stream open for new lines. False for the previous container, whose log is complete. */
    val follow: Boolean,
    val previous: Boolean = false,
    val tailLines: Int? = null,
    val since: LogSince? = null,
    /**
     * The stream before this one was lost, or silent for [LogLimits.quietAfter], so nothing says that the next one reaches the
     * server: a log request without an answer looks like the log of a quiet container. The port first makes a read, which is
     * always answered: a connection that does not answer it is [LogFailure.ConnectionLost].
     */
    val checkFirst: Boolean = false,
)

/** What a log stream delivers. */
sealed interface LogEvent {
    /** The server accepted the request. Lets the screen tell "no lines yet" from "still connecting". */
    data object Opened : LogEvent

    data class Line(val line: LogLine) : LogEvent

    /** The last event of a stream that could not be read. */
    data class Failed(val failure: LogFailure) : LogEvent
}

/** Why a container's log cannot be read, in the words the screen needs. */
sealed interface LogFailure {
    /** RBAC denies `get pods/log` (or reading the pod or workload). Shown with the permission and the kubectl command. */
    data class Forbidden(val failure: KubeFailure.Forbidden) : LogFailure

    /** The container has not started yet: `ContainerCreating`, `PodInitializing`, or a crash loop between restarts. */
    data class WaitingToStart(val reason: String?) : LogFailure

    /** [LogOptions.previous] was asked for and the container never terminated before. */
    data object NoPreviousContainer : LogFailure

    /**
     * [LogOptions.previous] was asked for right after a crash, and the node cannot hand out the log yet: until the kubelet
     * reports the container as waiting for its restart, "previous" names the instance before the one that just exited,
     * which is removed already. Lasts about as long as the restart back-off, at most about 85 seconds; then the log reads.
     */
    data object PreviousNotAvailableYet : LogFailure

    /**
     * The current container's log, and the node's container runtime cannot report on the instance the kubelet names: it
     * removed it, or it does not answer. Unlike [PreviousNotAvailableYet] nothing says when, or whether, it passes.
     */
    data object NotRetrievable : LogFailure

    /** The pod, the container or the workload does not exist (any more). */
    data object NotFound : LogFailure

    /** The connection dropped or the cluster cannot be reached. The follow reconnects a few times, then offers retry. */
    data class ConnectionLost(val cause: KubeFailure) : LogFailure

    /** Anything else: an expired login, a server error. */
    data class Other(val failure: KubeFailure) : LogFailure

    companion object {
        /** The permission every log read needs: `kubectl auth can-i get pods --subresource=log`. */
        val LOG_ACCESS: AccessQuery = ActionPermissions.LOGS

        fun of(failure: KubeFailure): LogFailure = when {
            failure is KubeFailure.Forbidden -> Forbidden(failure)
            failure is KubeFailure.NotFound -> NotFound
            failure.isConnectivity || failure == KubeFailure.SessionClosed -> ConnectionLost(failure)
            else -> Other(failure)
        }
    }
}

/** A line the follow adds to the buffer itself, so a gap or a change in the sources is never silent. */
sealed interface LogMarker {
    /** The stream ended while the pod is still there, usually because the container stopped. The follow reconnects. */
    data object StreamEnded : LogMarker

    /** The connection dropped. The follow reconnects. */
    data object ConnectionLost : LogMarker

    /** The container's restart count rose to [restarts]. */
    data class ContainerRestarted(val restarts: Int) : LogMarker

    /** A pod of the workload appeared; its sources join the follow. */
    data object PodAdded : LogMarker

    /** A pod went away; its lines stay. */
    data object PodRemoved : LogMarker

    /** The screen came back from the background and the streams resumed with a fresh tail; lines may be missing. */
    data object Resumed : LogMarker

    /** The user retried after a failure. */
    data object Reconnected : LogMarker
}

/** What the ring buffer holds, oldest first. */
sealed interface LogEntry {
    /** Position in the follow, one higher per entry. The stable key of a row and the anchor of "new lines". */
    val seq: Long

    /** The container the entry belongs to. Null for markers about the whole follow or a whole pod. */
    val source: LogSource?

    data class Line(override val seq: Long, val line: LogLine) : LogEntry {
        override val source: LogSource get() = line.source
    }

    data class Marker(
        override val seq: Long,
        override val source: LogSource?,
        val marker: LogMarker,
        /** The device's time when the follow noticed it. */
        val at: Instant,
        /** The pod a pod marker is about. */
        val pod: String? = null,
    ) : LogEntry
}

/** State of one source in the follow. */
sealed interface LogSourceState {
    /** Not followed: hidden by the user or over the cap. */
    data object Idle : LogSourceState

    data object Connecting : LogSourceState

    data object Streaming : LogSourceState

    /** Waiting before the next attempt. [failure] is why; null after a stream that ended cleanly. */
    data class Retrying(val failure: LogFailure?) : LogSourceState

    /** The previous container's log, or a finished container's, was read to its end. */
    data object Complete : LogSourceState

    /** The pod went away. Its lines stay in the buffer. */
    data object Removed : LogSourceState

    /** Stopped until the user retries. */
    data class Failed(val failure: LogFailure) : LogSourceState
}

data class LogSourceStatus(
    val source: LogSource,
    /** Order of first appearance in the follow. Colours and tags hang on it, so they never jump to another source. */
    val index: Int,
    /** Order of the source's pod in the follow, and of the container within its pod. Together they make the tag. */
    val podIndex: Int,
    val containerIndex: Int,
    val init: Boolean = false,
    val followed: Boolean,
    /** Not followed only because more sources are eligible than [LogLimits.maxSources]. Shown as a counter. */
    val overCap: Boolean = false,
    val state: LogSourceState,
)

/** Which sources the user picked. [included] come first, [excluded] are never followed, the rest fill up to the cap. */
data class LogSourceChoice(
    val included: Set<LogSource> = emptySet(),
    val excluded: Set<LogSource> = emptySet(),
)

/** Bounds of one follow. */
data class LogLimits(
    /** The ring buffer (spec: 5,000 lines by default). The oldest entry goes first. */
    val bufferLines: Int = 5_000,
    /**
     * The characters all lines of the ring hold together: with long lines this bound comes before [bufferLines]. At most
     * two bytes each, so 16 MB, where 5,000 lines of [LogLine.MAX_LENGTH] would take more than a phone gives an app.
     */
    val bufferChars: Int = 8 * 1024 * 1024,
    /** Concurrent streams. Further sources are counted, never hidden silently, and the user can swap them in. */
    val maxSources: Int = 12,
    /** At most one state per window, so a chatty pod does not recompose the screen per line. */
    val batchWindow: Duration = 100.milliseconds,
    /** First pause before a reconnect, doubled per attempt up to [maxRetry]: a crash loop never becomes a tight loop. */
    val firstRetry: Duration = 1.seconds,
    val maxRetry: Duration = 30.seconds,
    /**
     * Connection losses in a row before the source stops and the screen offers retry. Counts [LogFailure.NotRetrievable]
     * as well: a runtime that lost the container may come back, but nothing says when. A new line ends the row, and so
     * does a stream the server answered that stayed open for [maxRetry]: a quiet container has no line to show for a good
     * connection.
     */
    val maxReconnects: Int = 5,
    /**
     * A followed stream without a line for this long is asked for again from its last line, without a word on the screen: its
     * connection may be dead in a way that no ping finds. Long, because nearly always the container is just quiet.
     */
    val quietAfter: Duration = 5.minutes,
    /** Pause before the next attempt at a previous log that is [LogFailure.PreviousNotAvailableYet]. */
    val notYetRetry: Duration = 5.seconds,
    /**
     * Attempts after the first at a previous log that is not available yet, before the source stops and the screen
     * offers retry: with [notYetRetry] they span two minutes, longer than the back-off of at most about 85 seconds.
     */
    val notYetRetries: Int = 24,
) {
    /** How long a previous log that is not available yet is asked for on its own. */
    val notYetFor: Duration get() = notYetRetry * notYetRetries
}

sealed interface LogPhase {
    /** Finding the pods and containers of the target. */
    data object Resolving : LogPhase

    data object Following : LogPhase

    /** The target itself cannot be read: the pod or workload is forbidden, gone, or the session failed. */
    data class Failed(val failure: LogFailure) : LogPhase
}

/** One state of a follow: its sources and the buffer. Lines live in memory only. */
data class LogsState(
    val target: LogTarget,
    val options: LogOptions,
    val phase: LogPhase,
    val sources: List<LogSourceStatus>,
    /** The ring buffer, oldest first. */
    val entries: List<LogEntry>,
    /** Entries the ring pushed out since the follow began. */
    val dropped: Long = 0,
    val limits: LogLimits = LogLimits(),
) {
    val overCap: Int get() = sources.count { it.overCap }
}

/** Continues a follow that stopped: its buffer, sources and positions, and the marker that says why it resumed. */
data class LogResume(val state: LogsState, val marker: LogMarker)

/**
 * Cleaning of log text before it is buffered. ANSI escape sequences are stripped rather than shown as escapes (colour
 * comes later); tabs become spaces and a trailing carriage return is dropped. Every other control character stays and
 * is made visible by the untrusted-text renderer, so a hostile line cannot pass for something else.
 */
object LogText {
    private const val ESC = '\u001B'
    private const val BEL = '\u0007'
    private const val TAB_WIDTH = 4

    /** [text] within [LogLine.MAX_LENGTH], without splitting a surrogate pair. [text] itself when it fits. */
    fun cut(text: String): String {
        if (text.length <= LogLine.MAX_LENGTH) return text
        return text.substring(0, if (text[LogLine.MAX_LENGTH - 1].isHighSurrogate()) LogLine.MAX_LENGTH - 1 else LogLine.MAX_LENGTH)
    }

    fun clean(raw: String): String {
        if (raw.none { it == ESC || it == '\t' || it == '\r' }) return raw
        val out = StringBuilder(raw.length)
        var index = 0
        while (index < raw.length) {
            val char = raw[index]
            when {
                char == ESC -> {
                    val end = sequenceEnd(raw, index)
                    // A lone ESC begins no sequence: it stays, and the renderer shows it as an escape.
                    if (end < 0) out.append(char)
                    index = if (end < 0) index + 1 else end
                }
                char == '\t' -> {
                    repeat(TAB_WIDTH) { out.append(' ') }
                    index++
                }
                char == '\r' && index == raw.lastIndex -> index++
                else -> {
                    out.append(char)
                    index++
                }
            }
        }
        return out.toString()
    }

    /**
     * Index after the escape sequence at [start]: CSI (`ESC [` … final byte), OSC (`ESC ]` … BEL or `ESC \`), or a
     * two-byte sequence. -1 when [start] begins none.
     */
    private fun sequenceEnd(text: String, start: Int): Int {
        val next = start + 1
        if (next >= text.length) return -1
        return when (text[next]) {
            '[' -> {
                var index = next + 1
                // Parameter and intermediate bytes, then one final byte in @..~.
                while (index < text.length && text[index] in ' '..'?') index++
                if (index < text.length && text[index] in '@'..'~') index + 1 else index
            }
            ']' -> {
                var index = next + 1
                while (index < text.length) {
                    if (text[index] == BEL) return index + 1
                    if (text[index] == ESC && index + 1 < text.length && text[index + 1] == '\\') return index + 2
                    index++
                }
                index
            }
            in '@'..'_' -> next + 1
            else -> -1
        }
    }
}
