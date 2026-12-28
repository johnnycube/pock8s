package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsPayload
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.Quantities
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.port.MetricsPort
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * What the pods and nodes of the demo use, as metrics-server would have measured it last. Nothing of it is prepared: a container
 * that runs uses a part of what it asks for, which goes up and down a little with the time, and a node uses what its pods use and
 * something for itself. So the numbers fit the pods, also those somebody has just made.
 */
internal object DemoUsage {
    /** How often metrics-server measures, and over which time. */
    val EVERY = 15.seconds

    /** One round of a container's ups and downs, in measurements. */
    private const val ROUND = 40L

    /** What a node uses without its pods. */
    private val ITSELF = Usage(cpuNanocores = 140_000_000, memoryBytes = 1_100L * 1024 * 1024)

    fun of(state: DemoState, now: Instant): List<DemoObject> {
        val at = now.wholeSeconds().let { it - (it.epochSeconds % EVERY.inWholeSeconds).seconds }
        val pods = state.objects.filterIsInstance<DemoPod>().mapNotNull { measured(it, at) }
        val nodes = state.objects.filterIsInstance<DemoNode>().map { node ->
            val used = pods.filter { it.node == node.meta.name }.map { it.total }.fold(ITSELF, ::sum)
            DemoNodeMetrics(DemoMeta(MetricsLimits.NODE_METRICS, null, node.meta.name, at, node.meta.labels), used)
        }
        return pods + nodes
    }

    /** Null for a pod in which nothing ran when it was measured. */
    private fun measured(pod: DemoPod, at: Instant): DemoPodMetrics? {
        val start = if (pod.run is DemoRun.Running) pod.run.since else pod.meta.createdAt
        val running = pod.containers.filter(pod::runs)
        if (running.isEmpty() || start > at) return null
        val meta = DemoMeta(MetricsLimits.POD_METRICS, pod.meta.namespace, pod.meta.name, at, pod.meta.labels)
        return DemoPodMetrics(meta, pod.node, running.associate { it.name to used(pod, it, at) })
    }

    /** Between a fifth and two thirds of the CPU a container asks for, and between two fifths and nine tenths of the memory. */
    private fun used(pod: DemoPod, container: DemoContainer, at: Instant): Usage {
        val own = "${pod.meta.name}/${container.name}".hashCode().toUInt().toLong()
        val step = (at.epochSeconds / EVERY.inWholeSeconds + own) % ROUND
        val wave = minOf(step, ROUND - step)
        val cpu = 200 + own % 270 + wave * 10
        val memory = 400 + own / 1000 % 440 + wave * 3
        return Usage(
            cpuNanocores = checkNotNull(Quantities.cpuNanocores(container.cpu)) / 1000 * cpu,
            memoryBytes = checkNotNull(Quantities.bytes(container.memory)) / 1024 * memory / 1000 * 1024,
        )
    }

    fun sum(a: Usage, b: Usage) = Usage(a.cpuNanocores + b.cpuNanocores, a.memoryBytes + b.memoryBytes)

    /** As metrics-server writes it. */
    fun cpu(usage: Usage): String = "${usage.cpuNanocores}n"

    fun memory(usage: Usage): String = "${usage.memoryBytes / 1024}Ki"
}

/** The metrics API of the demo: the same measurements its lists of NodeMetrics and PodMetrics show, as the server's bytes. */
internal class DemoMetrics(private val answer: (DemoState.() -> Outcome<MetricsPayload>) -> Outcome<MetricsPayload>) : MetricsPort {
    override suspend fun nodes(name: String?): Outcome<MetricsPayload> = answer {
        val kind = MetricsLimits.NODE_METRICS
        if (name == null) measured(kind, list(kind, null)) else measured(ObjectRef(kind, null, name))
    }

    override suspend fun pods(namespace: String?, name: String?, selector: String?): Outcome<MetricsPayload> = answer {
        val kind = MetricsLimits.POD_METRICS
        val selection = DemoSelection.of(Selectors(labels = selector))
        when {
            name != null -> measured(ObjectRef(kind, namespace, name))
            selection == null -> Outcome.Failure(KubeFailure.Unexpected("The demo cluster does not know this filter"))
            else -> measured(kind, list(kind, namespace).filter { selection.matches(this, it) })
        }
    }

    /** Asked only when the metrics API does not answer; the demo's account may not read it. */
    override suspend fun apiService(): Outcome<MetricsPayload> = answer {
        val needed = AccessQuery("get", "apiregistration.k8s.io", "apiservices", name = MetricsLimits.API_SERVICE)
        Outcome.Failure(KubeFailure.Forbidden(needed, null, DemoAccess.SUBJECT))
    }

    private fun DemoState.measured(ref: ObjectRef): Outcome<MetricsPayload> {
        val item = find(ref) ?: return Outcome.Failure(KubeFailure.NotFound(ref))
        return payload(DemoContent(this, item).whole())
    }

    private fun DemoState.measured(kind: GroupKind, found: List<DemoObject>): Outcome<MetricsPayload> = payload(
        fields(
            "kind" to text("${kind.kind}List"),
            "apiVersion" to text("${MetricsLimits.GROUP}/${MetricsLimits.VERSION}"),
            "items" to FieldNode.Items(found.map { DemoContent(this, it).whole() }),
        ),
    )

    private fun payload(content: FieldNode) =
        Outcome.Success(MetricsPayload(DemoJson.write(content).encodeToByteArray()))
}
