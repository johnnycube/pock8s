package io.github.johnnycube.pock8s.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The bounds of metrics-server's "top" (backlog M7-3): which API, how often it is read, how much of it, and how much is
 * kept. Nothing of it is ever written to disk: the history lives in memory and goes with the process, a lock and a
 * renewal of the session ([io.github.johnnycube.pock8s.domain.usecase.metrics.MetricsHistory]).
 */
object MetricsLimits {
    const val GROUP: String = "metrics.k8s.io"
    const val VERSION: String = "v1beta1"

    /** The APIService that serves [GROUP]: `kubectl get apiservice v1beta1.metrics.k8s.io` shows why it is not available. */
    const val API_SERVICE: String = "$VERSION.$GROUP"
    val NODE_METRICS: GroupKind = GroupKind(GROUP, "NodeMetrics")
    val POD_METRICS: GroupKind = GroupKind(GROUP, "PodMetrics")

    /** How often a screen on display reads usage. metrics-server scrapes every 15 seconds by default, so a faster read only repeats. */
    val POLL_INTERVAL: Duration = 20.seconds

    /** The points of one sparkline: ten minutes at [POLL_INTERVAL]. */
    const val HISTORY_POINTS: Int = 30

    /** The series the history keeps at most, across clusters; the one written longest ago goes first. */
    const val MAX_SERIES: Int = 512

    /** The largest answer read for the nodes: some 300 bytes a node, so about 13,000 nodes. */
    const val MAX_NODE_BYTES: Long = 4L * 1024 * 1024

    /** The largest answer read for the pods of one namespace or all: some 400 bytes a pod with one container. */
    const val MAX_POD_BYTES: Long = 8L * 1024 * 1024

    /** The entries of one answer the decoder takes; an answer with more is refused, not cut, so no total is wrong. */
    const val MAX_ITEMS: Int = 20_000

    /** The longest text of the server's that an unavailable state shows (an APIService's reason and message). */
    const val MAX_DETAIL_CHARS: Int = 300
}

/** What one object uses: CPU in nanocores and memory (the working set) in bytes, as `kubectl top` reads them. */
data class Usage(val cpuNanocores: Long, val memoryBytes: Long) {
    /** The sum, or null when it does not fit a [Long]: a sum that wrapped round would show a negative value. */
    fun plusOrNull(other: Usage): Usage? {
        val cpu = Quantities.addOrNull(cpuNanocores, other.cpuNanocores) ?: return null
        val memory = Quantities.addOrNull(memoryBytes, other.memoryBytes) ?: return null
        return Usage(cpu, memory)
    }

    companion object {
        val Zero: Usage = Usage(0, 0)
    }
}

/** Which object a usage belongs to: a node (no namespace), a pod, or a workload's pods together. */
data class UsageKey(val kind: GroupKind, val namespace: String?, val name: String)

/** One read of metrics-server, decoded. [window] is the span metrics-server averaged over, when it said. */
data class UsageEntry(val key: UsageKey, val usage: Usage, val timestamp: Instant? = null, val window: Duration? = null)

/** One point of a sparkline. */
data class UsagePoint(val at: Instant, val usage: Usage)

/** The bytes of one answer of the metrics API, for the decoder. Untrusted. */
class MetricsPayload(val bytes: ByteArray) {
    override fun toString(): String = "MetricsPayload(${bytes.size} bytes)"
}

/** Why an answer of the metrics API was not read. Nothing of the answer goes with it. */
enum class MetricsRefusal {
    /** Not JSON, or JSON of another shape than a NodeMetrics or PodMetrics (list). */
    NOT_METRICS,

    /** More than [MetricsLimits.MAX_ITEMS] entries. */
    TOO_MANY,
}

/** The decoder's answer: the entries it could read and how many it skipped (a quantity it cannot read is unknown, not zero). */
sealed interface MetricsDecoding {
    data class Decoded(val entries: List<UsageEntry>, val skipped: Int = 0) : MetricsDecoding

    data class Refused(val refusal: MetricsRefusal) : MetricsDecoding
}

/** The `Available` condition of the metrics APIService, as the server wrote it. [reason] and [message] are the server's text. */
data class ApiServiceCondition(val available: Boolean?, val reason: String?, val message: String?)

/** Why there is no usage to show. Never zero instead. */
enum class MetricsUnavailable {
    /** Discovery does not serve `metrics.k8s.io`: metrics-server is not installed. */
    NOT_SERVED,

    /** The API server marked `metrics.k8s.io` stale in discovery: the APIService is there, its backend does not answer. */
    STALE,

    /** Discovery of `metrics.k8s.io` failed. */
    DISCOVERY_FAILED,

    /** The APIService says it is not available. */
    NOT_AVAILABLE,

    /** The metrics API answered 503 or 404: the APIService is registered, metrics-server does not serve. */
    NOT_ANSWERING,

    /** The answer could not be read ([MetricsRefusal]). */
    UNREADABLE,

    /** The server answered the read with 405 ([KubeFailure.NotAllowed]): it does not offer it, and is not asked again. */
    NOT_ALLOWED,
}

/** What a usage read is about: one list, one object, or a workload's pods by their selector. */
sealed interface UsageTarget {
    data object Nodes : UsageTarget

    /** The pods of [namespace], of all namespaces when null. */
    data class Pods(val namespace: String?) : UsageTarget

    data class Node(val name: String) : UsageTarget

    data class Pod(val namespace: String, val name: String) : UsageTarget

    /** The pods of a workload, by its pod [selector] (`app=web`), summed under the workload's [ref]. */
    data class Workload(val ref: ObjectRef, val selector: String) : UsageTarget
}

/**
 * What a screen shows of usage. [Ready] with [Ready.stale] keeps the last values while a read fails, with the failure;
 * [Unavailable] and [Forbidden] are never shown as zero.
 */
sealed interface UsageState {
    data object Loading : UsageState

    /** [detail] is the server's text (the APIService's reason and message), cut to [MetricsLimits.MAX_DETAIL_CHARS]. */
    data class Unavailable(val reason: MetricsUnavailable, val detail: String? = null) : UsageState

    data class Forbidden(val failure: KubeFailure.Forbidden) : UsageState

    data class Failed(val failure: KubeFailure) : UsageState

    /**
     * [usage] by object; for one object or a workload one entry under its key. [history] is the target's sparkline, oldest
     * first, for one object or a workload; empty for a list. [pods] counts the pods summed for a workload. [readAt] is when
     * the values were read; [stale] the failure of the read after it, while those values stay on screen. [skipped] counts
     * the entries metrics-server reported that could not be read: they have no value, and a workload with one has no sum.
     */
    data class Ready(
        val usage: Map<UsageKey, Usage>,
        val readAt: Instant,
        val history: List<UsagePoint> = emptyList(),
        val pods: Int? = null,
        val stale: KubeFailure? = null,
        val skipped: Int = 0,
    ) : UsageState {
        companion object {
            /**
             * [stale] for a read whose answer the decoder refused ([MetricsUnavailable.UNREADABLE]): the server sent no
             * failure of its own.
             */
            val UNREADABLE: KubeFailure = KubeFailure.Unexpected("The answer of metrics-server could not be read")
        }
    }
}

/**
 * What an object may use, from its own fields: a node's allocatable, a pod's requests and limits summed over its
 * containers, a workload's per pod times its pods. Null where unknown: a limit is known only when every container has one.
 */
data class UsageCapacity(
    val cpuRequest: Long? = null,
    val cpuLimit: Long? = null,
    val cpuAllocatable: Long? = null,
    val memoryRequest: Long? = null,
    val memoryLimit: Long? = null,
    val memoryAllocatable: Long? = null,
) {
    companion object {
        val Unknown: UsageCapacity = UsageCapacity()
    }
}
