package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.ObservedHealth
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSession
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Observed
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The objects of one demo namespace: two Deployments, their ReplicaSets and three pods, each with a detail, its YAML
 * and its events, so every browse screen has real content to show (list, detail with the owner chain, containers,
 * events and YAML). The api pods run a `proxy` beside `api`; their logs come from [DemoLogs]. Ages count from the moment the session opens, so they read as live.
 */
internal class DemoNamespace(private val namespace: String, private val now: Instant = Clock.System.now()) {
    private class Pod(
        val name: String,
        val app: String,
        val hash: String,
        val health: HealthVerdict,
        val restarts: Long,
        val age: Duration,
        val main: FieldNode.Fields?,
    )

    private val pods = listOf(
        Pod("api-7d9f8-x2k4q", "api", "7d9f8", HealthVerdict(HealthState.HEALTHY, "Running"), 0, 2.days, running()),
        Pod("api-7d9f8-9mzt1", "api", "7d9f8", HealthVerdict(HealthState.FAILED, "CrashLoopBackOff"), 14, 3.hours, crashing()),
        Pod("worker-55c6-ql8vp", "worker", "55c6", HealthVerdict(HealthState.PROGRESSING, "Pending"), 0, 4.minutes, null),
    )

    fun seed(session: FakeClusterSession) {
        val scope = NamespaceScope.Named(namespace)
        session.resources.table(GroupKind.POD, scope).value = ListState.Ready(Fixtures.podTable(*pods.map(::row).toTypedArray()))
        // The pods of one workload, as the log follow watches them by the workload's selector.
        pods.groupBy { it.app }.forEach { (app, selected) ->
            session.resources.table(GroupKind.POD, scope, Selectors(labels = "app=$app")).value =
                ListState.Ready(Fixtures.podTable(*selected.map(::row).toTypedArray()))
        }
        session.resources.table(GroupKind.DEPLOYMENT, scope).value = ListState.Ready(deploymentTable())
        val all = mutableListOf<KubeEvent>()
        pods.forEach { pod ->
            val ref = podRef(pod.name)
            session.resources.obj(ref).value = ObjectState.Ready(podDetail(pod))
            session.resources.yamls[ref] = Outcome.Success(podYaml(pod))
            val events = podEvents(pod)
            session.events.stream(scope, ref).value = EventsState.Ready(events)
            all += events
        }
        listOf("api" to "7d9f8", "worker" to "55c6").forEach { (app, hash) ->
            val replicaSet = ObjectRef(GroupKind.REPLICA_SET, namespace, "$app-$hash")
            session.resources.obj(replicaSet).value = ObjectState.Ready(ownedDetail(replicaSet, ownerOf = deploymentRef(app), app))
            val deployment = deploymentRef(app)
            session.resources.obj(deployment).value = ObjectState.Ready(deploymentDetail(app))
            session.resources.yamls[deployment] = Outcome.Success(deploymentYaml(app))
            val events = listOf(event(deployment, "ScalingReplicaSet", "Scaled up replica set $app-$hash to ${replicas(app)}", 2.days))
            session.events.stream(scope, deployment).value = EventsState.Ready(events)
            all += events
        }
        session.events.stream(scope).value = EventsState.Ready(all.sortedByDescending { it.lastSeen })
    }

    /**
     * What Home reads of this namespace (backlog M7-1): the pods and Deployments above as the summary port projects
     * them, so Home's feed and counts agree with the list and the detail. The crash-looping api pod is failed, the api
     * Deployment warns with one of two replicas, and the worker waits for its first pod, below desired.
     */
    fun observed(): List<ObservedHealth> {
        val observedPods = pods.map { pod ->
            when (pod.health.state) {
                HealthState.FAILED -> Observed.pod(pod.name, namespace, waiting = pod.health.reason, restarts = 14, since = now - pod.age)
                HealthState.PROGRESSING -> Observed.pod(pod.name, namespace, phase = "Pending", since = now - pod.age)
                else -> Observed.pod(pod.name, namespace, since = now - pod.age)
            }
        }
        val unavailable = ConditionView("Available", "False", "MinimumReplicasUnavailable")
        val api = Observed.workload("api", namespace, desired = 2, ready = 1, conditions = listOf(unavailable), since = now - 3.hours)
        val worker = Observed.workload(
            "worker",
            namespace,
            desired = 1,
            ready = 0,
            conditions = listOf(unavailable, ConditionView("Progressing", "True", "ReplicaSetUpdated")),
            since = now - 4.minutes,
        )
        return observedPods + api + worker
    }

    private fun podRef(name: String) = ObjectRef(GroupKind.POD, namespace, name)

    private fun deploymentRef(app: String) = ObjectRef(GroupKind.DEPLOYMENT, namespace, app)

    private fun replicas(app: String): Int = if (app == "api") 2 else 1

    private fun row(pod: Pod): ResourceRow = Fixtures.podRow(
        pod.name,
        namespace = namespace,
        state = pod.health.state,
        reason = pod.health.reason,
        restarts = pod.restarts,
        labels = mapOf("app" to pod.app, "pod-template-hash" to pod.hash),
        owners = listOf(OwnerRef(ObjectRef(GroupKind.REPLICA_SET, namespace, "${pod.app}-${pod.hash}"), "uid-rs-${pod.app}", true)),
        createdAt = now - pod.age,
    )

    private fun podDetail(pod: Pod): ObjectDetail {
        val ref = podRef(pod.name)
        val image = "registry.example.com/${pod.app}:1.4.2"
        val http = fields("name" to text("http"), "containerPort" to number(8080), "protocol" to text("TCP"))
        val ports = if (pod.app == "api") items(http) else null
        val container = fields(*listOfNotNull("name" to text(pod.app), "image" to text(image), ports?.let { "ports" to it }).toTypedArray())
        val sidecar = fields("name" to text(PROXY), "image" to text(PROXY_IMAGE))
        val containers = if (pod.app == "api") items(container, sidecar) else items(container)
        val status = pod.main?.let { state ->
            val main = fields(
                "name" to text(pod.app),
                "image" to text(image),
                "ready" to FieldNode.Bool(pod.health.state == HealthState.HEALTHY),
                "restartCount" to number(pod.restarts),
                "state" to state,
            )
            val proxy = fields(
                "name" to text(PROXY),
                "image" to text(PROXY_IMAGE),
                "ready" to FieldNode.Bool(true),
                "restartCount" to number(0),
                "state" to running(),
            )
            fields("phase" to text("Running"), "containerStatuses" to if (pod.app == "api") items(main, proxy) else items(main))
        } ?: fields("phase" to text("Pending"))
        return ObjectDetail(
            ref = ref,
            uid = "uid-$namespace-${pod.name}",
            resourceVersion = "1${pod.restarts}42",
            createdAt = now - pod.age,
            labels = mapOf("app" to pod.app, "pod-template-hash" to pod.hash),
            owners = listOf(OwnerRef(ObjectRef(GroupKind.REPLICA_SET, namespace, "${pod.app}-${pod.hash}"), "uid-rs-${pod.app}", true)),
            conditions = podConditions(pod),
            health = pod.health,
            content = fields(
                "metadata" to fields("name" to text(pod.name), "namespace" to text(namespace)),
                "spec" to fields("containers" to containers, "nodeName" to text(if (pod.main == null) "" else "node-1")),
                "status" to status,
            ),
        )
    }

    private fun podConditions(pod: Pod): List<ConditionView> = when (pod.health.state) {
        HealthState.HEALTHY -> listOf(ConditionView("Ready", "True"), ConditionView("PodScheduled", "True"))
        HealthState.FAILED -> listOf(
            ConditionView("Ready", "False", "ContainersNotReady", "containers with unready status: [${pod.app}]"),
            ConditionView("PodScheduled", "True"),
        )
        else -> listOf(ConditionView("PodScheduled", "False", "Unschedulable", "0/3 nodes are available: 3 Insufficient cpu."))
    }

    private fun podEvents(pod: Pod): List<KubeEvent> {
        val ref = podRef(pod.name)
        return when (pod.health.state) {
            HealthState.FAILED -> listOf(
                event(ref, "BackOff", "Back-off restarting failed container ${pod.app}", 1.minutes, EventType.WARNING, count = 61),
                event(ref, "Pulled", "Container image \"registry.example.com/${pod.app}:1.4.2\" already present", 6.minutes, count = 14),
            )
            HealthState.PROGRESSING -> listOf(
                event(ref, "FailedScheduling", "0/3 nodes are available: 3 Insufficient cpu.", 2.minutes, EventType.WARNING, 3),
            )
            else -> listOf(event(ref, "Started", "Started container ${pod.app}", pod.age))
        }
    }

    private fun ownedDetail(ref: ObjectRef, ownerOf: ObjectRef, app: String): ObjectDetail = ObjectDetail(
        ref = ref,
        uid = "uid-rs-${ownerOf.name}",
        resourceVersion = "77",
        createdAt = now - 2.days,
        owners = listOf(OwnerRef(ownerOf, "uid-deploy-${ownerOf.name}", true)),
        health = HealthVerdict(HealthState.HEALTHY),
        content = fields(
            "metadata" to fields("name" to text(ref.name), "namespace" to text(namespace)),
            "spec" to workloadSpec(app),
        ),
    )

    /** Selector and pod template, which the log follow reads to find a workload's pods and their containers. */
    private fun workloadSpec(app: String): FieldNode.Fields {
        val containers = listOfNotNull(app, PROXY.takeIf { app == "api" }).map { fields("name" to text(it)) }
        return fields(
            "replicas" to number(replicas(app)),
            "selector" to fields("matchLabels" to fields("app" to text(app))),
            "template" to fields("spec" to fields("containers" to FieldNode.Items(containers))),
        )
    }

    private fun deploymentDetail(app: String): ObjectDetail {
        val ready = if (app == "api") 1 else 0
        val health = if (app == "api") {
            HealthVerdict(HealthState.WARNING, "MinimumReplicasUnavailable")
        } else {
            HealthVerdict(HealthState.PROGRESSING)
        }
        return ObjectDetail(
            ref = deploymentRef(app),
            uid = "uid-deploy-$app",
            resourceVersion = "42",
            generation = 3,
            createdAt = now - 14.days,
            labels = mapOf("app" to app),
            conditions = listOf(
                ConditionView(
                    type = "Available",
                    status = if (ready > 0) "True" else "False",
                    reason = "MinimumReplicasUnavailable",
                    message = "Deployment does not have minimum availability.",
                ),
                ConditionView("Progressing", "True", "NewReplicaSetAvailable", "ReplicaSet \"$app\" has successfully progressed."),
            ),
            health = health,
            content = fields(
                "metadata" to fields("name" to text(app), "namespace" to text(namespace)),
                "spec" to workloadSpec(app),
                "status" to fields("replicas" to number(replicas(app).toLong()), "readyReplicas" to number(ready.toLong())),
            ),
        )
    }

    private fun deploymentTable(): ResourceTable = ResourceTable(
        Fixtures.deployments,
        listOf(
            TableColumn("Name", "string"),
            TableColumn("Ready", "string"),
            TableColumn("Up-to-date", "integer"),
            TableColumn("Available", "integer"),
            TableColumn("Age", "string"),
            TableColumn("Images", "string", priority = 1),
        ),
        listOf("api", "worker").map { app ->
            val ref = deploymentRef(app)
            val detail = deploymentDetail(app)
            val ready = if (app == "api") 1 else 0
            ResourceRow(
                key = RowKey.of(detail.uid, ref),
                ref = ref,
                uid = detail.uid,
                cells = listOf(
                    CellValue.Text(app),
                    CellValue.Text("$ready/${replicas(app)}"),
                    CellValue.Integer(replicas(app).toLong()),
                    CellValue.Integer(ready.toLong()),
                    CellValue.Text("14d"),
                    CellValue.Text("registry.example.com/$app:1.4.2"),
                ),
                health = detail.health,
                labels = detail.labels,
                createdAt = detail.createdAt,
            )
        },
    )

    private fun podYaml(pod: Pod): String = buildString {
        appendLine("apiVersion: v1")
        appendLine("kind: Pod")
        appendLine("metadata:")
        appendLine("  name: ${pod.name}")
        appendLine("  namespace: $namespace")
        appendLine("  labels:")
        appendLine("    app: ${pod.app}")
        appendLine("    pod-template-hash: \"${pod.hash}\"")
        appendLine("  ownerReferences:")
        appendLine("  - apiVersion: apps/v1")
        appendLine("    kind: ReplicaSet")
        appendLine("    name: ${pod.app}-${pod.hash}")
        appendLine("    controller: true")
        appendLine("spec:")
        appendLine("  containers:")
        appendLine("  - name: ${pod.app}")
        appendLine("    image: registry.example.com/${pod.app}:1.4.2 # pinned")
        if (pod.app == "api") {
            appendLine("    ports:")
            appendLine("    - name: http")
            appendLine("      containerPort: 8080")
            appendLine("      protocol: TCP")
        }
        appendLine("    resources:")
        appendLine("      requests:")
        appendLine("        cpu: 250m")
        appendLine("        memory: 128Mi")
        appendLine("  restartPolicy: Always")
        appendLine("status:")
        appendLine("  phase: ${if (pod.main == null) "Pending" else "Running"}")
        if (pod.main != null) {
            appendLine("  containerStatuses:")
            appendLine("  - name: ${pod.app}")
            appendLine("    ready: ${pod.health.state == HealthState.HEALTHY}")
            appendLine("    restartCount: ${pod.restarts}")
            appendLine("    started: ${pod.health.state == HealthState.HEALTHY}")
            if (pod.health.state == HealthState.FAILED) {
                appendLine("    lastState:")
                appendLine("      terminated:")
                appendLine("        exitCode: 1")
                appendLine("        reason: Error")
            }
        }
    }

    private fun deploymentYaml(app: String): String {
        val proxyYaml = if (app == "api") "\n      - name: $PROXY\n        image: $PROXY_IMAGE" else ""
        return """
        |apiVersion: apps/v1
        |kind: Deployment
        |metadata:
        |  name: $app
        |  namespace: $namespace
        |  generation: 3
        |spec:
        |  replicas: ${replicas(app)}
        |  selector:
        |    matchLabels:
        |      app: $app
        |  template:
        |    spec:
        |      containers:
        |      - name: $app
        |        image: registry.example.com/$app:1.4.2$proxyYaml
        |status:
        |  replicas: ${replicas(app)}
        |  readyReplicas: ${if (app == "api") 1 else 0}
        |
        """.trimMargin()
    }

    private fun event(
        involved: ObjectRef,
        reason: String,
        message: String,
        ago: Duration,
        type: EventType = EventType.NORMAL,
        count: Int = 1,
    ): KubeEvent = KubeEvent(
        key = "demo-$namespace-${involved.name}-$reason",
        involved = involved,
        type = type,
        reason = reason,
        message = message,
        count = count,
        firstSeen = now - ago - count.minutes,
        lastSeen = now - ago,
        source = if (involved.kind == GroupKind.POD) "kubelet" else "deployment-controller",
    )

    private companion object {
        /** The web server in front of the api pods: two containers, so the log viewer shows its source tags. */
        const val PROXY = "proxy"
        const val PROXY_IMAGE = "nginx:1.27-alpine"

        fun running(): FieldNode.Fields = fields("running" to fields("startedAt" to text("2026-12-03T10:00:00Z")))

        fun crashing(): FieldNode.Fields = fields(
            "waiting" to fields(
                "reason" to text("CrashLoopBackOff"),
                "message" to text("back-off 5m0s restarting failed container"),
            ),
        )

        fun fields(vararg entries: Pair<String, FieldNode>): FieldNode.Fields = Fixtures.fields(*entries)

        fun items(vararg values: FieldNode): FieldNode.Items = FieldNode.Items(values.toList())

        fun text(value: String): FieldNode.Text = FieldNode.Text(value)

        fun number(value: Long): FieldNode.Numeric = FieldNode.Numeric(value.toString())

        fun number(value: Int): FieldNode.Numeric = number(value.toLong())
    }
}
