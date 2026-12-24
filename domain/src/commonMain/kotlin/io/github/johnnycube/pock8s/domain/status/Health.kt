package io.github.johnnycube.pock8s.domain.status

import io.github.johnnycube.pock8s.domain.model.GroupKind

/**
 * The six states of the status language. Lists, details, Home and descriptors all use
 * this one vocabulary. Each state has its own glyph shape, so it never depends on colour.
 */
enum class HealthState {
    HEALTHY,
    PROGRESSING,
    WARNING,
    FAILED,
    SUSPENDED,
    UNKNOWN,
    ;

    /** Higher values need attention first. Used to roll several states up into one. */
    val severity: Int
        get() = when (this) {
            FAILED -> 5
            WARNING -> 4
            PROGRESSING -> 3
            UNKNOWN -> 2
            SUSPENDED -> 1
            HEALTHY -> 0
        }

    companion object {
        /** The state to show for a group: the one that needs the most attention. */
        fun worstOf(states: Iterable<HealthState>): HealthState = states.maxByOrNull { it.severity } ?: UNKNOWN
    }
}

data class ConditionView(
    val type: String,
    val status: String,
    val reason: String? = null,
    val message: String? = null,
)

/**
 * The health of one object. [judged] is false for an object that has no health to judge (a ConfigMap, a CRD without
 * status conditions): it shows no state at all, while [HealthState.UNKNOWN] says that a health exists and is not known.
 * One object alone cannot tell a kind without health from one whose controller has not written a status yet; in a list
 * its siblings can (`ResourceTable.withHealthOfKind`).
 */
data class HealthVerdict(val state: HealthState, val reason: String? = null, val judged: Boolean = true) {
    /** The state to show, or null when there is none. */
    val shown: HealthState? get() = state.takeIf { judged }

    /**
     * This generic verdict with the state a rule of the kind's descriptor gave ([rule], null when none matched). The rule
     * wins (0.5 design, section 3). The generic reason stays only where both agree; a reason for another state would
     * contradict the word beside it. The list and the detail both ask here, so an object has one health.
     */
    fun judgedBy(rule: HealthState?): HealthVerdict = if (rule == null) this else HealthVerdict(rule, reason.takeIf { state == rule })

    /**
     * Whether this verdict tells that the object's kind reports health. Any object can be deleted, and Suspended is what
     * the user asked for in the spec, so neither says that a controller writes a status to judge.
     */
    val showsHealthOfKind: Boolean get() = judged && this != Terminating && state != HealthState.SUSPENDED

    /** For sorting: objects without health come after the healthy ones. */
    val severity: Int get() = if (judged) state.severity else -1

    companion object {
        val Unknown: HealthVerdict = HealthVerdict(HealthState.UNKNOWN)

        /** No health to judge. */
        val None: HealthVerdict = HealthVerdict(HealthState.UNKNOWN, judged = false)

        /** Being deleted, which any object can be: it says nothing about whether the kind has health. */
        val Terminating: HealthVerdict = HealthVerdict(HealthState.PROGRESSING, "Terminating")
    }
}

/**
 * What health evaluation needs to know about one object, projected by the adapter from the object.
 *
 * The domain holds no JSON (decision 0001), so the adapter reads the few fields each strategy needs and fills
 * [facts] for the kinds that have a built-in strategy. Everything else is evaluated from conditions alone.
 */
data class HealthInput(
    val kind: GroupKind,
    val conditions: List<ConditionView> = emptyList(),
    val generation: Long? = null,
    val observedGeneration: Long? = null,
    /** `spec.suspend` or `spec.paused`, as the kind defines it. */
    val suspended: Boolean = false,
    /** `metadata.deletionTimestamp` is set. */
    val deleting: Boolean = false,
    val facts: KindFacts? = null,
)

/** Kind-specific fields for the built-in strategies. */
sealed interface KindFacts {
    data class Pod(
        /** `status.phase`. */
        val phase: String?,
        /** `status.reason`, for example `Evicted`. */
        val reason: String? = null,
        val containers: List<ContainerFacts> = emptyList(),
        val initContainers: List<ContainerFacts> = emptyList(),
    ) : KindFacts

    /** Deployment, StatefulSet, DaemonSet and ReplicaSet in one shape. For a DaemonSet `desired` is `desiredNumberScheduled`. */
    data class Replicas(
        val desired: Int,
        val ready: Int,
        val updated: Int? = null,
        val available: Int? = null,
    ) : KindFacts

    data class Job(val active: Int, val succeeded: Int, val failed: Int) : KindFacts

    data class Node(val unschedulable: Boolean) : KindFacts
}

data class ContainerFacts(
    val name: String,
    val ready: Boolean,
    val restartCount: Int = 0,
    val state: ContainerState,
)

sealed interface ContainerState {
    data class Waiting(val reason: String?) : ContainerState

    data object Running : ContainerState

    data class Terminated(val reason: String?, val exitCode: Int) : ContainerState
}

fun interface HealthStrategy {
    fun evaluate(input: HealthInput): HealthVerdict
}

/**
 * Health of any object. Built-in strategies cover the core kinds whose conditions alone mislead: a completed pod has
 * `Ready=False` but is fine, a starting pod is not failed, a crash loop hides in a container state, and Jobs,
 * StatefulSets and DaemonSets have no `Ready` condition at all. Every other kind, including unknown CRDs, falls back
 * to [ConditionHealth]. A descriptor strategy, when given, wins over both.
 */
object HealthRules {
    private val builtIn: Map<GroupKind, HealthStrategy> = mapOf(
        GroupKind.POD to HealthStrategy(PodHealth::evaluate),
        GroupKind.DEPLOYMENT to HealthStrategy(ReplicaHealth::evaluate),
        GroupKind.STATEFUL_SET to HealthStrategy(ReplicaHealth::evaluate),
        GroupKind.DAEMON_SET to HealthStrategy(ReplicaHealth::evaluate),
        GroupKind.REPLICA_SET to HealthStrategy(ReplicaHealth::evaluate),
        GroupKind.JOB to HealthStrategy(JobHealth::evaluate),
        GroupKind.CRON_JOB to HealthStrategy { input ->
            if (input.suspended) HealthVerdict(HealthState.SUSPENDED, "Suspended") else HealthVerdict(HealthState.HEALTHY, "Scheduled")
        },
        GroupKind.NODE to HealthStrategy(NodeHealth::evaluate),
    )

    fun evaluate(input: HealthInput, descriptor: HealthStrategy? = null): HealthVerdict {
        if (input.deleting) return HealthVerdict.Terminating
        descriptor?.let { return it.evaluate(input) }
        // A kind with a built-in strategy has health: when nothing could be read of it, that health is unknown.
        builtIn[input.kind]?.let { strategy -> return strategy.evaluate(input).takeIf { it.judged } ?: HealthVerdict.Unknown }
        return fromConditions(input)
    }

    /** An object of which only the metadata was read, so there is neither a spec nor a status to judge. */
    fun withoutStatus(kind: GroupKind): HealthVerdict = if (kind in builtIn) HealthVerdict.Unknown else HealthVerdict.None

    internal fun fromConditions(input: HealthInput): HealthVerdict =
        ConditionHealth.evaluate(input.conditions, input.suspended, input.generation, input.observedGeneration)
}

internal object PodHealth {
    /** Waiting reasons that do not resolve by themselves. */
    private val failingWaitReasons = setOf(
        "CrashLoopBackOff",
        "ImagePullBackOff",
        "ErrImagePull",
        "ErrImageNeverPull",
        "InvalidImageName",
        "CreateContainerConfigError",
        "CreateContainerError",
        "RunContainerError",
    )

    fun evaluate(input: HealthInput): HealthVerdict {
        val pod = input.facts as? KindFacts.Pod ?: return HealthRules.fromConditions(input)
        when (pod.phase) {
            // A finished pod of a Job is a success, not a pod that is "not ready".
            "Succeeded" -> return HealthVerdict(HealthState.HEALTHY, "Completed")
            "Failed" -> return HealthVerdict(HealthState.FAILED, pod.reason ?: terminatedReason(pod.containers) ?: "Failed")
            "Unknown" -> return HealthVerdict(HealthState.UNKNOWN, pod.reason ?: "Unknown")
        }
        initVerdict(pod)?.let { return it }
        failingContainer(pod.containers)?.let { return it }
        return when (pod.phase) {
            "Pending" -> pendingVerdict(input, pod)
            "Running" -> runningVerdict(pod)
            else -> HealthVerdict(HealthState.UNKNOWN, pod.reason)
        }
    }

    private fun initVerdict(pod: KindFacts.Pod): HealthVerdict? {
        val pending = pod.initContainers.filterNot { it.state is ContainerState.Terminated && it.state.exitCode == 0 }
        if (pending.isEmpty()) return null
        for (container in pending) {
            val state = container.state
            if (state is ContainerState.Waiting && state.reason in failingWaitReasons) {
                return HealthVerdict(HealthState.FAILED, "Init:${state.reason}")
            }
            if (state is ContainerState.Terminated) return HealthVerdict(HealthState.FAILED, "Init:${state.reason ?: "Error"}")
        }
        // Sidecar init containers keep running; they are done once they are ready.
        val done = pod.initContainers.size - pending.count { !(it.state is ContainerState.Running && it.ready) }
        if (done == pod.initContainers.size) return null
        return HealthVerdict(HealthState.PROGRESSING, "Init:$done/${pod.initContainers.size}")
    }

    private fun failingContainer(containers: List<ContainerFacts>): HealthVerdict? {
        for (container in containers) {
            val state = container.state
            if (state is ContainerState.Waiting && state.reason in failingWaitReasons) {
                return HealthVerdict(HealthState.FAILED, state.reason)
            }
            if (state is ContainerState.Terminated && state.exitCode != 0) return HealthVerdict(HealthState.FAILED, state.reason ?: "Error")
        }
        return null
    }

    private fun pendingVerdict(input: HealthInput, pod: KindFacts.Pod): HealthVerdict {
        val scheduled = input.conditions.firstOrNull { it.type == "PodScheduled" }
        if (scheduled?.status == "False") return HealthVerdict(HealthState.WARNING, scheduled.reason ?: "Unschedulable")
        val waiting = pod.containers.firstNotNullOfOrNull { (it.state as? ContainerState.Waiting)?.reason }
        return HealthVerdict(HealthState.PROGRESSING, waiting ?: "Pending")
    }

    private fun runningVerdict(pod: KindFacts.Pod): HealthVerdict {
        // A container that exited with 0 in a running pod is a finished helper, not a problem.
        val notReady = pod.containers.filter { !it.ready && !(it.state is ContainerState.Terminated && it.state.exitCode == 0) }
        if (notReady.isEmpty()) return HealthVerdict(HealthState.HEALTHY, "Running")
        // Not ready without a restart is a container that is still starting. After a restart it is a real problem.
        return if (notReady.any { it.restartCount > 0 }) {
            HealthVerdict(HealthState.WARNING, "NotReady")
        } else {
            HealthVerdict(HealthState.PROGRESSING, "ContainersNotReady")
        }
    }

    private fun terminatedReason(containers: List<ContainerFacts>): String? =
        containers.firstNotNullOfOrNull { (it.state as? ContainerState.Terminated)?.takeIf { s -> s.exitCode != 0 }?.reason }
}

internal object ReplicaHealth {
    fun evaluate(input: HealthInput): HealthVerdict {
        val replicas = input.facts as? KindFacts.Replicas ?: return HealthRules.fromConditions(input)
        if (input.suspended) return HealthVerdict(HealthState.SUSPENDED, "Paused")
        val progressing = input.conditions.firstOrNull { it.type == "Progressing" }
        if (progressing?.status == "False" && progressing.reason == "ProgressDeadlineExceeded") {
            return HealthVerdict(HealthState.FAILED, "ProgressDeadlineExceeded")
        }
        val replicaFailure = input.conditions.firstOrNull { it.type == "ReplicaFailure" && it.status == "True" }
        if (replicaFailure != null) return HealthVerdict(HealthState.FAILED, replicaFailure.reason ?: "ReplicaFailure")
        val generation = input.generation
        val observed = input.observedGeneration
        if (generation != null && observed != null && observed < generation) {
            return HealthVerdict(HealthState.PROGRESSING, "Waiting for the controller")
        }
        val desired = replicas.desired
        if (desired == 0) return HealthVerdict(HealthState.HEALTHY, "Scaled to zero")
        val updated = replicas.updated ?: desired
        val available = replicas.available ?: replicas.ready
        if (replicas.ready >= desired && updated >= desired && available >= desired) return HealthVerdict(HealthState.HEALTHY, "Ready")
        val availableCondition = input.conditions.firstOrNull { it.type == "Available" }
        if (availableCondition?.status == "False" && progressing?.status != "True") {
            return HealthVerdict(HealthState.WARNING, availableCondition.reason ?: "Unavailable")
        }
        return HealthVerdict(HealthState.PROGRESSING, "${replicas.ready}/$desired ready")
    }
}

internal object JobHealth {
    fun evaluate(input: HealthInput): HealthVerdict {
        if (input.suspended) return HealthVerdict(HealthState.SUSPENDED, "Suspended")
        val failed = input.conditions.firstOrNull { it.type == "Failed" && it.status == "True" }
        if (failed != null) return HealthVerdict(HealthState.FAILED, failed.reason ?: "Failed")
        if (input.conditions.any { it.type == "Complete" && it.status == "True" }) return HealthVerdict(HealthState.HEALTHY, "Completed")
        val job = input.facts as? KindFacts.Job ?: return HealthVerdict(HealthState.PROGRESSING, "Running")
        return when {
            job.active > 0 -> HealthVerdict(HealthState.PROGRESSING, "Running")
            job.failed > 0 -> HealthVerdict(HealthState.WARNING, "Retrying after ${job.failed} failed")
            else -> HealthVerdict(HealthState.PROGRESSING, "Pending")
        }
    }
}

internal object NodeHealth {
    private val pressures = listOf("MemoryPressure", "DiskPressure", "PIDPressure", "NetworkUnavailable")

    fun evaluate(input: HealthInput): HealthVerdict {
        val ready = input.conditions.firstOrNull { it.type == "Ready" } ?: return HealthVerdict(HealthState.UNKNOWN)
        when (ready.status) {
            "False" -> return HealthVerdict(HealthState.FAILED, "NotReady")
            "True" -> Unit
            else -> return HealthVerdict(HealthState.UNKNOWN, ready.reason ?: "NodeStatusUnknown")
        }
        val pressure = pressures.firstOrNull { type -> input.conditions.any { it.type == type && it.status == "True" } }
        if (pressure != null) return HealthVerdict(HealthState.WARNING, pressure)
        val node = input.facts as? KindFacts.Node
        // Cordoned on purpose: scheduling is paused, nothing is broken.
        if (node?.unschedulable == true) return HealthVerdict(HealthState.SUSPENDED, "SchedulingDisabled")
        return HealthVerdict(HealthState.HEALTHY, "Ready")
    }
}

/**
 * Health of any object from the conventions most controllers follow. This is the generic
 * tier. It works on unknown CRDs, and a descriptor can override it per kind. An object without a `Ready` or `Available`
 * condition has no health to show ([HealthVerdict.None]).
 */
object ConditionHealth {
    fun evaluate(
        conditions: List<ConditionView>,
        suspended: Boolean = false,
        generation: Long? = null,
        observedGeneration: Long? = null,
    ): HealthVerdict {
        if (suspended) return HealthVerdict(HealthState.SUSPENDED)

        fun find(type: String) = conditions.firstOrNull { it.type == type }

        val stalled = find("Stalled")
        if (stalled?.status == TRUE) return HealthVerdict(HealthState.FAILED, stalled.reason ?: "Stalled")

        val reconciling = find("Reconciling")?.status == TRUE
        val ready = find("Ready") ?: find("Available")
            ?: return if (reconciling) HealthVerdict(HealthState.PROGRESSING, "Reconciling") else HealthVerdict.None

        // The controller has not looked at the latest spec yet, so its conditions are stale.
        if (generation != null && observedGeneration != null && observedGeneration < generation) {
            return HealthVerdict(HealthState.PROGRESSING, "Waiting for the controller")
        }

        return when (ready.status) {
            TRUE -> HealthVerdict(HealthState.HEALTHY, ready.reason)
            FALSE -> if (reconciling) {
                HealthVerdict(HealthState.PROGRESSING, ready.reason ?: "Reconciling")
            } else {
                HealthVerdict(HealthState.FAILED, ready.reason ?: "Not ${ready.type.lowercase()}")
            }
            else -> HealthVerdict(HealthState.PROGRESSING, ready.reason)
        }
    }

    private const val TRUE = "True"
    private const val FALSE = "False"
}
