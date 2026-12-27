package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlin.time.Instant

/** What every object of the demo has. The uid follows from kind, namespace and name, so an owner needs no uid of its own here. */
internal data class DemoMeta(
    val kind: GroupKind,
    val namespace: String?,
    val name: String,
    val createdAt: Instant,
    val labels: Map<String, String> = emptyMap(),
    val annotations: Map<String, String> = emptyMap(),
    val owner: ObjectRef? = null,
    /** `metadata.resourceVersion`. */
    val version: Long = 1,
    val generation: Long? = null,
) {
    val ref: ObjectRef get() = ObjectRef(kind, namespace, name)
    val uid: String get() = uid(ref)

    companion object {
        /** Reads like a uid. */
        fun uid(ref: ObjectRef): String {
            val text = "${ref.kind}/${ref.namespace.orEmpty()}/${ref.name}"
            fun hex(of: String, digits: Int) = of.hashCode().toUInt().toString(radix = 16).padStart(8, '0').takeLast(digits)
            return "${hex(text, 8)}-de30-4000-8000-${hex(text.reversed(), 8)}${hex(ref.name, 4)}"
        }
    }
}

/** One object of the demo as facts. What a list, a detail, the YAML and Home say of it all comes from these (`DemoContent`). */
internal sealed interface DemoObject {
    val meta: DemoMeta
    val ref: ObjectRef get() = meta.ref
}

internal data class DemoNamespace(override val meta: DemoMeta) : DemoObject

internal data class DemoNode(override val meta: DemoMeta, val address: String, val cpu: String, val memory: String) : DemoObject

internal data class DemoContainer(val name: String, val image: String, val port: Int? = null, val cpu: String, val memory: String)

/** How many of its pods run is never stored: `DemoState` counts them. */
internal data class DemoDeployment(
    override val meta: DemoMeta,
    val app: String,
    val replicas: Int,
    val containers: List<DemoContainer>,
    val paused: Boolean = false,
    /** Since when as many pods are ready as it is now, more or fewer than asked for. */
    val readinessSince: Instant,
) : DemoObject

internal data class DemoReplicaSet(
    override val meta: DemoMeta,
    val app: String,
    val hash: String,
    val replicas: Int,
    val revision: Long,
    val containers: List<DemoContainer>,
) : DemoObject

internal data class DemoPod(
    override val meta: DemoMeta,
    val containers: List<DemoContainer>,
    val node: String,
    val address: String,
    val run: DemoRun,
) : DemoObject {
    val ready: Boolean get() = run is DemoRun.Running

    /** Only the first container crashes; the ones beside it keep running. */
    fun runs(container: DemoContainer): Boolean = when (run) {
        is DemoRun.Running -> true
        is DemoRun.Crashing -> container != containers.first()
        is DemoRun.Starting -> false
    }
}

internal sealed interface DemoRun {
    val since: Instant

    data class Starting(override val since: Instant) : DemoRun

    data class Running(override val since: Instant) : DemoRun

    /** In back-off after [restarts] restarts: the last run began at [lastStart] and ended at [since]. */
    data class Crashing(val restarts: Int, val lastStart: Instant, override val since: Instant) : DemoRun
}

internal data class DemoService(override val meta: DemoMeta, val app: String?, val address: String, val port: Int, val targetPort: Int) :
    DemoObject

internal data class DemoConfigMap(override val meta: DemoMeta, val data: Map<String, String>) : DemoObject

internal data class DemoEvent(
    override val meta: DemoMeta,
    val involved: ObjectRef,
    val type: EventType,
    val reason: String,
    val message: String,
    val count: Int,
    val firstSeen: Instant,
    val lastSeen: Instant,
    val source: String,
) : DemoObject

/** Every object of the demo at one moment. */
internal data class DemoState(val objects: List<DemoObject>) {
    private val byRef = objects.associateBy { it.ref }

    fun find(ref: ObjectRef): DemoObject? = byRef[ref]

    /** The objects of [kind] as a server lists them: by namespace, then by name; [namespace] null means all of them. */
    fun list(kind: GroupKind, namespace: String?): List<DemoObject> = objects
        .filter { it.meta.kind == kind && (namespace == null || it.meta.namespace == namespace) }
        .sortedWith(compareBy({ it.meta.namespace.orEmpty() }, { it.meta.name }))

    fun podsOf(replicaSet: ObjectRef): List<DemoPod> = objects.filterIsInstance<DemoPod>().filter { it.meta.owner == replicaSet }

    fun replicaSetsOf(deployment: ObjectRef): List<DemoReplicaSet> =
        objects.filterIsInstance<DemoReplicaSet>().filter { it.meta.owner == deployment }

    fun podsOfDeployment(deployment: ObjectRef): List<DemoPod> = replicaSetsOf(deployment).flatMap { podsOf(it.ref) }

    /** The ReplicaSet a Deployment runs now: the one of its newest revision. */
    fun currentReplicaSet(deployment: ObjectRef): DemoReplicaSet? = replicaSetsOf(deployment).maxByOrNull { it.revision }
}
