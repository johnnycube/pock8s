package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Usage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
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

internal data class DemoContainer(
    val name: String,
    val image: String,
    val port: Int? = null,
    val cpu: String,
    val memory: String,
    val mounts: List<DemoMount> = emptyList(),
)

/** What a container finds at [path]: a [configMap], or an empty directory that lasts as long as the pod. */
internal data class DemoMount(val path: String, val configMap: String? = null) {
    val volume: String get() = configMap ?: "cache"
}

/** How many of its pods run is never stored: `DemoState` counts them. */
internal data class DemoDeployment(
    override val meta: DemoMeta,
    val app: String,
    val replicas: Int,
    val containers: List<DemoContainer>,
    val paused: Boolean = false,
    /** Since when enough of its pods are ready, or too few. */
    val readinessSince: Instant,
    /** What `kubectl rollout restart` writes on the pod template; null before the first restart. */
    val restartedAt: String? = null,
) : DemoObject

internal data class DemoReplicaSet(
    override val meta: DemoMeta,
    val app: String,
    val hash: String,
    val replicas: Int,
    val revision: Long,
    val containers: List<DemoContainer>,
    val restartedAt: String? = null,
) : DemoObject {
    /** What its selector asks for and its pods carry. */
    val podLabels: Map<String, String> get() = mapOf("app" to app, "pod-template-hash" to hash)

    companion object {
        /**
         * A ReplicaSet of [deployment] as it is now, without pods. It carries the Deployment's annotations, as the controller
         * copies them.
         */
        fun of(deployment: DemoDeployment, hash: String, revision: Long, at: Instant, version: Long): DemoReplicaSet {
            val labels = mapOf("app" to deployment.app, "pod-template-hash" to hash)
            val name = "${deployment.meta.name}-$hash"
            val owner = deployment.ref
            val annotations = deployment.meta.annotations
            val meta = DemoMeta(GroupKind.REPLICA_SET, owner.namespace, name, at, labels, annotations, owner, version, generation = 1)
            return DemoReplicaSet(meta, deployment.app, hash, replicas = 0, revision, deployment.containers, deployment.restartedAt)
        }
    }
}

internal data class DemoPod(
    override val meta: DemoMeta,
    val containers: List<DemoContainer>,
    val node: String,
    val address: String,
    val run: DemoRun,
    /** When a rollout takes the pod away, once the new pods run; null for a pod that stays. */
    val until: Instant? = null,
) : DemoObject {
    val ready: Boolean get() = run is DemoRun.Running

    /** Only the first container crashes; the ones beside it keep running. */
    fun runs(container: DemoContainer): Boolean = when (run) {
        is DemoRun.Running -> true
        is DemoRun.Crashing -> container != containers.first()
        is DemoRun.Starting -> false
    }

    companion object {
        /** A pod of [replicaSet]: its name ends in [suffix], its address in [address]. */
        fun of(replicaSet: DemoReplicaSet, suffix: String, at: Instant, node: String, address: Int, run: DemoRun, version: Long): DemoPod {
            val annotations = replicaSet.restartedAt?.let { mapOf(DemoContent.RESTARTED_AT to it) }.orEmpty()
            val owner = replicaSet.ref
            val name = "${owner.name}-$suffix"
            val meta = DemoMeta(GroupKind.POD, owner.namespace, name, at, replicaSet.podLabels, annotations, owner, version)
            return DemoPod(meta, replicaSet.containers, node, "198.51.100.$address", run)
        }
    }
}

internal sealed interface DemoRun {
    val since: Instant

    data class Starting(override val since: Instant) : DemoRun {
        val runsFrom: Instant get() = since + STARTS_IN
    }

    data class Running(override val since: Instant) : DemoRun

    /**
     * Crashing since [began], and in back-off after [restarts] restarts. The last run that ended began at [lastStart]; the next one
     * begins [CRASHES_EVERY] later. A run counts once it has ended, so the pod is always seen in back-off.
     */
    data class Crashing(val began: Instant, val restarts: Int, val lastStart: Instant) : DemoRun {
        /** When the last run ended. */
        override val since: Instant get() = lastStart + CRASHES_AFTER

        val nextEnd: Instant get() = since + CRASHES_EVERY

        /** The runs that have ended by [now], counted from this one. */
        fun at(now: Instant): Crashing {
            val runs = ((now - since) / CRASHES_EVERY).toInt().coerceAtLeast(0)
            return if (runs == 0) this else copy(restarts = restarts + runs, lastStart = lastStart + CRASHES_EVERY * runs)
        }
    }

    companion object {
        /** From a pod's creation to its containers running. */
        val STARTS_IN: Duration = 4.seconds

        /** How long a run of the crashing container lasts. */
        val CRASHES_AFTER: Duration = 9.seconds

        /** From the start of one run to the start of the next: the back-off of five minutes, and the run. */
        val CRASHES_EVERY: Duration = 5.minutes + 12.seconds
    }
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

/** What metrics-server measured of a node; [DemoUsage] works it out. */
internal data class DemoNodeMetrics(override val meta: DemoMeta, val usage: Usage) : DemoObject

/** What it measured of a pod on [node], by the name of the container. */
internal data class DemoPodMetrics(override val meta: DemoMeta, val node: String, val containers: Map<String, Usage>) : DemoObject {
    val total: Usage get() = containers.values.reduce(DemoUsage::sum)
}

/** Every object of the demo at one moment. */
internal data class DemoState(
    val objects: List<DemoObject>,
    /** The newest `metadata.resourceVersion` given out. */
    val version: Long = 500,
    /** How many names were made up for new pods and ReplicaSets, so none is used twice. */
    val named: Long = 0,
) {
    private val byRef by lazy { objects.associateBy { it.ref } }
    private val podsByOwner by lazy { objects.filterIsInstance<DemoPod>().groupBy { it.meta.owner } }
    private val replicaSetsByOwner by lazy { objects.filterIsInstance<DemoReplicaSet>().groupBy { it.meta.owner } }

    fun find(ref: ObjectRef): DemoObject? = byRef[ref]

    /** The objects of [kind] as a server lists them: by namespace, then by name; [namespace] null means all of them. */
    fun list(kind: GroupKind, namespace: String?): List<DemoObject> = objects
        .filter { it.meta.kind == kind && (namespace == null || it.meta.namespace == namespace) }
        .sortedWith(compareBy({ it.meta.namespace.orEmpty() }, { it.meta.name }))

    fun podsOf(replicaSet: ObjectRef): List<DemoPod> = podsByOwner[replicaSet].orEmpty()

    fun replicaSetsOf(deployment: ObjectRef): List<DemoReplicaSet> = replicaSetsByOwner[deployment].orEmpty()

    fun podsOfDeployment(deployment: ObjectRef): List<DemoPod> = replicaSetsOf(deployment).flatMap { podsOf(it.ref) }

    /** The ReplicaSet a Deployment runs now: the one of its newest revision. */
    fun currentReplicaSet(deployment: ObjectRef): DemoReplicaSet? = replicaSetsOf(deployment).maxByOrNull { it.revision }

    /** Whether as many pods are ready as [deployment] asks for. */
    fun isAvailable(deployment: DemoDeployment): Boolean = podsOfDeployment(deployment.ref).count { it.ready } >= deployment.replicas

    /**
     * What this state has become by [now] with nobody's doing: pods that started run, those a rollout replaced are gone, a crashing
     * container ran again, a certificate that was asked for is issued, and events older than a server keeps them are dropped.
     */
    fun settled(now: Instant): DemoState {
        // Per ReplicaSet, the moments its pods started to run or went.
        val moved = mutableMapOf<ObjectRef?, MutableList<Instant>>()
        fun moved(pod: DemoPod, at: Instant) = moved.getOrPut(pod.meta.owner) { mutableListOf() }.add(at)
        fun settled(pod: DemoPod): DemoPod? {
            val run = pod.run
            return when {
                pod.until != null && pod.until <= now -> null.also { moved(pod, pod.until) }
                run is DemoRun.Starting && run.runsFrom <= now -> {
                    moved(pod, run.runsFrom)
                    pod.copy(meta = pod.meta.copy(version = pod.meta.version + 1), run = DemoRun.Running(run.runsFrom))
                }
                run is DemoRun.Crashing && run.nextEnd <= now -> {
                    val next = run.at(now)
                    pod.copy(meta = pod.meta.copy(version = pod.meta.version + next.restarts - run.restarts), run = next)
                }
                else -> pod
            }
        }
        val left = objects.mapNotNull { item ->
            when (item) {
                is DemoPod -> settled(item)
                is DemoEvent -> item.takeIf { now - it.lastSeen <= DemoEvents.KEPT }
                is DemoCertificate -> item.at(now)
                else -> item
            }
        }
        val next = copy(objects = left)
        if (moved.isEmpty()) return next
        return next.copy(
            objects = left.map { item ->
                when (item) {
                    is DemoReplicaSet -> {
                        val moments = moved[item.ref].orEmpty()
                        item.copy(meta = item.meta.copy(version = item.meta.version + moments.size))
                    }
                    is DemoDeployment -> {
                        val moments = replicaSetsOf(item.ref).flatMap { moved[it.ref].orEmpty() }
                        val turned = isAvailable(item) != next.isAvailable(item)
                        item.copy(
                            meta = item.meta.copy(version = item.meta.version + moments.size),
                            readinessSince = if (turned) moments.max() else item.readinessSince,
                        )
                    }
                    else -> item
                }
            },
        )
    }

    /**
     * This state as whoever looks at [now] sees it: [settled], with the events that are due and those of what crashes, the request
     * behind each certificate, and what the pods and nodes use.
     */
    fun at(now: Instant): DemoState {
        val settled = settled(now)
        val due = settled.objects.filterNot { it is DemoEvent && it.firstSeen > now }
        val crashing = settled.objects.filterIsInstance<DemoPod>().flatMap { DemoEvents.crashing(it, now) }
        val requests = settled.objects.filterIsInstance<DemoCertificate>().map(DemoCertificateRequest::of)
        return settled.copy(objects = due + crashing + requests + DemoUsage.of(settled, now))
    }

    /** When [at] says something else next, other than a count of events or a measurement; null when nothing is on its way. */
    fun nextChange(now: Instant): Instant? = settled(now).objects.mapNotNull { item ->
        when (item) {
            is DemoPod -> {
                val run = when (val run = item.run) {
                    is DemoRun.Starting -> run.runsFrom
                    is DemoRun.Crashing -> run.nextEnd
                    is DemoRun.Running -> null
                }
                listOfNotNull(run, item.until).minOrNull()
            }
            is DemoEvent -> item.firstSeen.takeIf { it > now }
            is DemoCertificate -> item.due
            else -> null
        }
    }.minOrNull()
}
