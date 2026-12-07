package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HealthSample
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObservedHealth
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSummaryStore
import io.github.johnnycube.pock8s.domain.port.SummaryPort
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.ContainerFacts
import io.github.johnnycube.pock8s.domain.status.ContainerState
import io.github.johnnycube.pock8s.domain.status.HealthInput
import io.github.johnnycube.pock8s.domain.status.KindFacts
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * A cluster as Home reads it. [objects] is everything the cluster holds of a kind; [sample] pages, filters and
 * refuses like an API server: one page of `limit`, the rest reported as remaining, and `Forbidden` naming the list
 * permission when [decide] says no. [requests] records every list, so tests can count what a summary costs.
 */
class FakeSummaryPort : SummaryPort {
    data class Request(val kind: GroupKind, val namespace: String?, val limit: Int, val notRunningOnly: Boolean)

    var version: Outcome<String> = Outcome.Success("v1.34.2")

    /** A cluster that accepts the connection and never answers. */
    var silent: Boolean = false

    /** How long the first answer takes; [onAnswer] runs after it, for tests that move their own clock. */
    var versionDelay: Duration = Duration.ZERO
    var onAnswer: () -> Unit = {}

    val objects: MutableMap<GroupKind, List<ObservedHealth>> = mutableMapOf()

    /** Lists that fail for another reason than RBAC. */
    val failures: MutableMap<GroupKind, KubeFailure> = mutableMapOf()

    /** Lists that take their time, in virtual time. */
    val delays: MutableMap<GroupKind, Duration> = mutableMapOf()

    /** Whether the subject may run the list [AccessQuery] in the namespace, or cluster-wide for null. */
    var decide: (namespace: String?, query: AccessQuery) -> Boolean = { _, _ -> true }

    var versionRequests: Int = 0
        private set
    val requests: MutableList<Request> = mutableListOf()

    override suspend fun serverVersion(): Outcome<String> {
        versionRequests++
        if (silent) awaitCancellation()
        delay(versionDelay)
        onAnswer()
        return version
    }

    override suspend fun sample(kind: GroupKind, namespace: String?, limit: Int, notRunningOnly: Boolean): Outcome<HealthSample> {
        requests += Request(kind, namespace, limit, notRunningOnly)
        val plural = PLURALS[kind] ?: return Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
        delays[kind]?.let { delay(it) }
        failures[kind]?.let { return Outcome.Failure(it) }
        val query = AccessQuery("list", kind.group, plural)
        val scope = namespace.takeIf { kind != GroupKind.NODE }
        if (!decide(scope, query)) return Outcome.Failure(KubeFailure.Forbidden(query, scope))
        val matching = objects[kind].orEmpty()
            .filter { scope == null || it.ref.namespace == scope }
            .filter { !notRunningOnly || (it.input.facts as? KindFacts.Pod)?.phase !in setOf("Running", "Succeeded") }
        val left = (matching.size - limit).coerceAtLeast(0)
        return Outcome.Success(HealthSample(matching.take(limit), remaining = left.toLong().takeIf { it > 0 }, more = left > 0))
    }

    companion object {
        val PLURALS: Map<GroupKind, String> = mapOf(
            GroupKind.NODE to "nodes",
            GroupKind.POD to "pods",
            GroupKind.DEPLOYMENT to "deployments",
            GroupKind.STATEFUL_SET to "statefulsets",
            GroupKind.DAEMON_SET to "daemonsets",
        )
    }
}

class FakeClusterSummaryStore(initial: Map<ClusterId, LastKnownSummary> = emptyMap()) : ClusterSummaryStore {
    val summaries: MutableStateFlow<Map<ClusterId, LastKnownSummary>> = MutableStateFlow(initial)

    override fun observeAll(): Flow<Map<ClusterId, LastKnownSummary>> = summaries

    /** Clusters whose answer the database refuses to write, as a full disk would. */
    val failing: MutableSet<ClusterId> = mutableSetOf()

    override suspend fun save(cluster: ClusterId, summary: LastKnownSummary) {
        if (cluster in failing) throw IllegalStateException("database or disk is full")
        summaries.update { it + (cluster to summary) }
    }
}

/** Objects as the gateway projects them for Home, one function per situation a test needs to name. */
object Observed {
    fun pod(
        name: String,
        namespace: String = "shop",
        phase: String = "Running",
        reason: String? = null,
        waiting: String? = null,
        ready: Boolean = phase == "Running" && waiting == null,
        restarts: Int = 0,
        unschedulable: Boolean = false,
        since: Instant? = Fixtures.Now,
    ): ObservedHealth {
        val state = when {
            waiting != null -> ContainerState.Waiting(waiting)
            phase == "Pending" -> ContainerState.Waiting("ContainerCreating")
            phase == "Succeeded" -> ContainerState.Terminated("Completed", 0)
            phase == "Failed" -> ContainerState.Terminated("Error", 1)
            else -> ContainerState.Running
        }
        val containers = if (unschedulable || reason == "Evicted") emptyList() else listOf(ContainerFacts("app", ready, restarts, state))
        val conditions = buildList {
            add(ConditionView("Ready", if (ready) "True" else "False"))
            if (unschedulable) add(ConditionView("PodScheduled", "False", "Unschedulable"))
        }
        return ObservedHealth(
            ObjectRef(GroupKind.POD, namespace, name),
            HealthInput(GroupKind.POD, conditions, facts = KindFacts.Pod(phase, reason, containers)),
            since,
        )
    }

    fun workload(
        name: String,
        namespace: String = "shop",
        kind: GroupKind = GroupKind.DEPLOYMENT,
        desired: Int = 2,
        ready: Int = desired,
        conditions: List<ConditionView> = emptyList(),
        paused: Boolean = false,
        deleting: Boolean = false,
        since: Instant? = Fixtures.Now,
    ): ObservedHealth = ObservedHealth(
        ObjectRef(kind, namespace, name),
        HealthInput(
            kind,
            conditions,
            suspended = paused,
            deleting = deleting,
            facts = KindFacts.Replicas(desired, ready, updated = desired, available = ready),
        ),
        since,
    )

    /** [ready] is the status of the node's `Ready` condition: `True`, `False`, or `Unknown` when the kubelet stopped reporting. */
    fun node(
        name: String,
        ready: String = "True",
        cordoned: Boolean = false,
        pressure: String? = null,
        since: Instant? = Fixtures.Now,
    ): ObservedHealth = ObservedHealth(
        ObjectRef(GroupKind.NODE, null, name),
        HealthInput(
            GroupKind.NODE,
            listOfNotNull(ConditionView("Ready", ready), pressure?.let { ConditionView(it, "True") }),
            facts = KindFacts.Node(cordoned),
        ),
        since,
    )
}
