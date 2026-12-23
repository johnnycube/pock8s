package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.ApiServiceCondition
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsDecoding
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsPayload
import io.github.johnnycube.pock8s.domain.model.MetricsRefusal
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageEntry
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.port.MetricsDecoder
import io.github.johnnycube.pock8s.domain.port.MetricsPort

/**
 * Stands in for metrics-server on a cluster (M7-3). Its answers are the plain text [FakeMetricsDecoder] reads, made with
 * [FakeMetrics.payload]: no JSON in the domain's tests. [nodes] and [pods] answer every read until changed; set a failure to
 * see a 403, a 503 or a lost connection. Records every call.
 */
class FakeMetricsPort : MetricsPort {
    var nodes: Outcome<MetricsPayload> = Outcome.Success(FakeMetrics.payload())
    var pods: Outcome<MetricsPayload> = Outcome.Success(FakeMetrics.payload())
    var apiService: Outcome<MetricsPayload> = Outcome.Failure(KubeFailure.NotFound(null))

    /** Every read: `nodes`, `nodes/<name>`, `pods/<namespace>`, `pods/<namespace>/<name>`, `pods/<namespace>?<selector>`, `apiservice`. */
    val calls: MutableList<String> = mutableListOf()

    override suspend fun nodes(name: String?): Outcome<MetricsPayload> {
        calls += if (name == null) "nodes" else "nodes/$name"
        return nodes
    }

    override suspend fun pods(namespace: String?, name: String?, selector: String?): Outcome<MetricsPayload> {
        calls += buildString {
            append("pods/").append(namespace ?: "*")
            if (name != null) append('/').append(name)
            if (selector != null) append('?').append(selector)
        }
        return pods
    }

    override suspend fun apiService(): Outcome<MetricsPayload> {
        calls += "apiservice"
        return apiService
    }
}

/**
 * The fakes' text answers: one line per entry, `kind namespace name cpu memory`, `-` for no namespace, and [UNREADABLE]
 * for an entry the decoder skips, as the real one skips a quantity it cannot read.
 */
object FakeMetrics {
    private const val REFUSE = "!refuse"
    const val UNREADABLE: String = "?"
    private val reads = setOf("get", "list")

    val nodeMetrics: ResourceType =
        ResourceType(Fixtures.gvk(MetricsLimits.GROUP, MetricsLimits.VERSION, "NodeMetrics"), "nodes", namespaced = false, verbs = reads)
    val podMetrics: ResourceType =
        ResourceType(Fixtures.gvk(MetricsLimits.GROUP, MetricsLimits.VERSION, "PodMetrics"), "pods", namespaced = true, verbs = reads)

    /** The fixtures' catalog with metrics-server's API served. */
    val catalog: KindCatalog = Fixtures.catalog.copy(types = Fixtures.catalog.types + nodeMetrics + podMetrics)

    fun payload(vararg entries: UsageEntry, unreadable: Int = 0): MetricsPayload = MetricsPayload(
        (
            entries.map {
                "${it.key.kind.kind} ${it.key.namespace ?: "-"} ${it.key.name} ${it.usage.cpuNanocores} ${it.usage.memoryBytes}"
            } + List(unreadable) { UNREADABLE }
            )
            .joinToString("\n")
            .encodeToByteArray(),
    )

    fun node(name: String, cpuNanocores: Long, memoryBytes: Long): UsageEntry =
        UsageEntry(UsageKey(GroupKind.NODE, null, name), Usage(cpuNanocores, memoryBytes))

    fun pod(namespace: String, name: String, cpuNanocores: Long, memoryBytes: Long): UsageEntry =
        UsageEntry(UsageKey(GroupKind.POD, namespace, name), Usage(cpuNanocores, memoryBytes))

    /** An answer the fake decoder refuses, as the real one refuses what is no metrics. */
    val refused: MetricsPayload get() = MetricsPayload(REFUSE.encodeToByteArray())

    /** An APIService answer: `available reason message`. */
    fun apiService(available: Boolean, reason: String, message: String): MetricsPayload =
        MetricsPayload("$available|$reason|$message".encodeToByteArray())

    internal fun isRefused(payload: MetricsPayload): Boolean = payload.bytes.decodeToString() == REFUSE
}

/** Reads [FakeMetrics]' text answers. */
class FakeMetricsDecoder : MetricsDecoder {
    override fun nodes(payload: MetricsPayload): MetricsDecoding = decode(payload)

    override fun pods(payload: MetricsPayload): MetricsDecoding = decode(payload)

    override fun apiService(payload: MetricsPayload): ApiServiceCondition? {
        val parts = payload.bytes.decodeToString().split('|')
        if (parts.size != 3) return null
        return ApiServiceCondition(parts[0].toBooleanStrictOrNull(), parts[1], parts[2])
    }

    private fun decode(payload: MetricsPayload): MetricsDecoding {
        if (FakeMetrics.isRefused(payload)) return MetricsDecoding.Refused(MetricsRefusal.NOT_METRICS)
        val lines = payload.bytes.decodeToString().lines().filter { it.isNotBlank() }
        val entries = lines.filter { it != FakeMetrics.UNREADABLE }.map { line ->
            val (kind, namespace, name, cpu, memory) = line.split(' ')
            val groupKind = if (kind == GroupKind.NODE.kind) GroupKind.NODE else GroupKind.POD
            UsageEntry(UsageKey(groupKind, namespace.takeIf { it != "-" }, name), Usage(cpu.toLong(), memory.toLong()))
        }
        return MetricsDecoding.Decoded(entries, skipped = lines.size - entries.size)
    }
}
