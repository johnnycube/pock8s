package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObservedHealth
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.ContainerFacts
import io.github.johnnycube.pock8s.domain.status.ContainerState
import io.github.johnnycube.pock8s.domain.status.HealthInput
import io.github.johnnycube.pock8s.domain.status.HealthRules
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.status.KindFacts
import kotlin.time.Instant

/**
 * One object of [state] as a server would show it: its fields, its conditions and what its health is judged from. The list, the
 * detail, the YAML and Home all ask here, so they always agree.
 */
internal class DemoContent(private val state: DemoState, private val item: DemoObject) {
    private class Condition(val type: String, val status: Boolean, val reason: String, val message: String, val since: Instant)

    /** The pods a workload has, as its status counts them. */
    val pods: List<DemoPod> = when (item) {
        is DemoDeployment -> state.podsOfDeployment(item.ref)
        is DemoReplicaSet -> state.podsOf(item.ref)
        else -> emptyList()
    }
    val readyPods: Int = pods.count { it.ready }

    /** The pods of a Deployment's newest ReplicaSet. */
    val updatedPods: Int = state.currentReplicaSet(item.ref)?.let { state.podsOf(it.ref).size } ?: 0

    private val conditions: List<Condition> = when (item) {
        is DemoNode -> node(item)
        is DemoPod -> pod(item)
        is DemoDeployment -> deployment(item)
        is DemoIssuer -> issuer(item)
        is DemoCertificate -> certificate(item)
        is DemoCertificateRequest -> certificateRequest(item)
        else -> emptyList()
    }

    private val healthInput: HealthInput = HealthInput(
        kind = item.meta.kind,
        conditions = conditions.map { it.view() },
        generation = item.meta.generation,
        observedGeneration = item.meta.generation,
        suspended = item is DemoDeployment && item.paused,
        facts = facts(),
    )

    val health: HealthVerdict get() = HealthRules.evaluate(healthInput)

    /** As Home reads it. */
    fun observed(): ObservedHealth =
        ObservedHealth(item.ref, healthInput, conditions.firstOrNull { it.type == "Ready" || it.type == "Available" }?.since)

    fun detail(): ObjectDetail {
        val meta = item.meta
        return SecretMasking.mask(
            ObjectDetail(
                ref = item.ref,
                uid = meta.uid,
                resourceVersion = meta.version.toString(),
                generation = meta.generation,
                createdAt = meta.createdAt,
                labels = meta.labels,
                annotations = annotations(),
                owners = owners(),
                conditions = conditions.map { it.view() },
                health = health,
                content = whole(),
            ),
        )
    }

    /** `True`, `False`, or nothing when the object has no such condition; as a printed column shows it. */
    fun conditionStatus(type: String): String = conditions.firstOrNull { it.type == type }?.view()?.status.orEmpty()

    fun conditionMessage(type: String): String = conditions.firstOrNull { it.type == type }?.message.orEmpty()

    fun owners(): List<OwnerRef> = listOfNotNull(item.meta.owner?.let { OwnerRef(it, DemoMeta.uid(it), controller = true) })

    private fun annotations(): Map<String, String> = item.meta.annotations + when (item) {
        is DemoDeployment -> mapOf(REVISION to (state.currentReplicaSet(item.ref)?.revision ?: 1).toString())
        is DemoReplicaSet -> mapOf(REVISION to item.revision.toString())
        else -> emptyMap()
    }

    /** Everything of the object, as the server would send it. */
    fun whole(): FieldNode.Fields {
        val gvk = checkNotNull(DemoCatalog.kinds.find(item.meta.kind)).gvk
        val body = when (item) {
            is DemoNamespace -> arrayOf("status" to fields("phase" to text("Active")))
            is DemoNode -> arrayOf("status" to nodeStatus(item))
            is DemoDeployment -> arrayOf("spec" to deploymentSpec(item), "status" to replicaStatus(ofDeployment = true))
            is DemoReplicaSet -> arrayOf("spec" to replicaSetSpec(item), "status" to replicaStatus(ofDeployment = false))
            is DemoPod -> arrayOf("spec" to podSpec(item), "status" to podStatus(item))
            is DemoService -> arrayOf("spec" to serviceSpec(item), "status" to fields("loadBalancer" to FieldNode.Fields.Empty))
            is DemoConfigMap -> arrayOf("data" to texts(item.data))
            is DemoEvent -> eventFields(item)
            is DemoNodeMetrics -> measured(item) + ("usage" to usage(item.usage))
            is DemoPodMetrics -> measured(item) + ("containers" to containerUsage(item))
            is DemoIssuer -> arrayOf("spec" to issuerSpec(item), "status" to fields("conditions" to conditionItems()))
            is DemoCertificate -> arrayOf("spec" to certificateSpec(item), "status" to certificateStatus(item))
            is DemoCertificateRequest -> arrayOf(
                "spec" to fields("issuerRef" to issuerRef(item.issuer), "username" to text(DemoCertificate.CONTROLLER)),
                "status" to fields("conditions" to conditionItems()),
            )
        }
        return fields("apiVersion" to text(gvk.apiVersion), "kind" to text(gvk.kind), "metadata" to metadata(), *body)
    }

    private fun metadata(): FieldNode.Fields {
        val meta = item.meta
        val owner = meta.owner?.let {
            fields(
                "apiVersion" to text(checkNotNull(DemoCatalog.kinds.find(it.kind)).gvk.apiVersion),
                "blockOwnerDeletion" to FieldNode.Bool(true),
                "controller" to FieldNode.Bool(true),
                "kind" to text(it.kind.kind),
                "name" to text(it.name),
                "uid" to text(DemoMeta.uid(it)),
            )
        }
        return present(
            "annotations" to annotations().takeIf { it.isNotEmpty() }?.let(::texts),
            "creationTimestamp" to time(meta.createdAt),
            "generation" to meta.generation?.let(::number),
            "labels" to meta.labels.takeIf { it.isNotEmpty() }?.let(::texts),
            "name" to text(meta.name),
            "namespace" to meta.namespace?.let(::text),
            "ownerReferences" to owner?.let { items(it) },
            "resourceVersion" to text(meta.version.toString()),
            "uid" to text(meta.uid),
        )
    }

    private fun nodeStatus(node: DemoNode): FieldNode.Fields {
        val capacity = fields("cpu" to text(node.cpu), "memory" to text(node.memory), "pods" to text("110"))
        return fields(
            "addresses" to items(
                fields("address" to text(node.address), "type" to text("InternalIP")),
                fields("address" to text(node.meta.name), "type" to text("Hostname")),
            ),
            "allocatable" to capacity,
            "capacity" to capacity,
            "conditions" to conditionItems(),
            "nodeInfo" to fields(
                "architecture" to text("arm64"),
                "kubeletVersion" to text(DemoWorld.VERSION),
                "operatingSystem" to text("linux"),
                "osImage" to text("Demo Linux"),
            ),
        )
    }

    private fun deploymentSpec(deployment: DemoDeployment) = present(
        "paused" to FieldNode.Bool(true).takeIf { deployment.paused },
        "replicas" to number(deployment.replicas),
        "revisionHistoryLimit" to number(DemoChanges.KEPT_REVISIONS),
        "selector" to fields("matchLabels" to fields("app" to text(deployment.app))),
        "strategy" to fields("type" to text("RollingUpdate")),
        "template" to template(mapOf("app" to deployment.app), deployment.containers, deployment.restartedAt),
    )

    private fun replicaSetSpec(replicaSet: DemoReplicaSet) = fields(
        "replicas" to number(replicaSet.replicas),
        "selector" to fields("matchLabels" to texts(replicaSet.podLabels)),
        "template" to template(replicaSet.podLabels, replicaSet.containers, replicaSet.restartedAt),
    )

    private fun template(labels: Map<String, String>, containers: List<DemoContainer>, restartedAt: String?) = fields(
        "metadata" to present("annotations" to restartedAt?.let { texts(mapOf(RESTARTED_AT to it)) }, "labels" to texts(labels)),
        "spec" to podSpecOf(containers, node = null),
    )

    private fun podSpecOf(containers: List<DemoContainer>, node: String?) = present(
        "containers" to containerItems(containers),
        "nodeName" to node?.let(::text),
        "restartPolicy" to text("Always"),
        "volumes" to containers.flatMap { it.mounts }.distinctBy { it.volume }.takeIf { it.isNotEmpty() }?.let(::volumeItems),
    )

    private fun volumeItems(mounts: List<DemoMount>) = FieldNode.Items(
        mounts.map { mount ->
            present(
                "configMap" to mount.configMap?.let { fields("name" to text(it)) },
                "emptyDir" to FieldNode.Fields.Empty.takeIf { mount.configMap == null },
                "name" to text(mount.volume),
            )
        },
    )

    private fun replicaStatus(ofDeployment: Boolean) = present(
        "availableReplicas" to number(readyPods).takeIf { readyPods > 0 },
        "conditions" to conditionItems().takeIf { ofDeployment },
        "observedGeneration" to item.meta.generation?.let(::number),
        "readyReplicas" to number(readyPods).takeIf { readyPods > 0 },
        "replicas" to number(pods.size),
        "updatedReplicas" to number(updatedPods).takeIf { ofDeployment },
    )

    private fun podSpec(pod: DemoPod) = podSpecOf(pod.containers, pod.node)

    private fun podStatus(pod: DemoPod) = present(
        "conditions" to conditionItems(),
        "containerStatuses" to FieldNode.Items(pod.containers.map { containerStatus(pod, it) }),
        "phase" to text(if (pod.run is DemoRun.Starting) "Pending" else "Running"),
        "podIP" to text(pod.address).takeIf { pod.run !is DemoRun.Starting },
        "startTime" to time(pod.meta.createdAt),
    )

    private fun containerStatus(pod: DemoPod, container: DemoContainer): FieldNode.Fields {
        val runs = pod.runs(container)
        val crashing = (pod.run as? DemoRun.Crashing)?.takeIf { !runs }
        val state = when {
            crashing != null -> waiting(CRASH_LOOP, BACK_OFF)
            runs -> fields("running" to fields("startedAt" to time(if (pod.run is DemoRun.Running) pod.run.since else pod.meta.createdAt)))
            else -> waiting(CREATING, message = null)
        }
        val last = crashing?.let {
            val terminated = fields(
                "exitCode" to number(1),
                "finishedAt" to time(it.since),
                "reason" to text("Error"),
                "startedAt" to time(it.lastStart),
            )
            fields("terminated" to terminated)
        }
        return present(
            "image" to text(container.image),
            "lastState" to last,
            "name" to text(container.name),
            "ready" to FieldNode.Bool(runs),
            "restartCount" to number(crashing?.restarts ?: 0),
            "started" to FieldNode.Bool(runs),
            "state" to state,
        )
    }

    private fun waiting(reason: String, message: String?) =
        fields("waiting" to present("message" to message?.let(::text), "reason" to text(reason)))

    private fun containerItems(containers: List<DemoContainer>) = FieldNode.Items(
        containers.map { container ->
            val port = container.port?.let { fields("containerPort" to number(it), "protocol" to text("TCP")) }
            val mounts = container.mounts.map { fields("mountPath" to text(it.path), "name" to text(it.volume)) }
            present(
                "image" to text(container.image),
                "name" to text(container.name),
                "ports" to port?.let { items(it) },
                "resources" to fields("requests" to fields("cpu" to text(container.cpu), "memory" to text(container.memory))),
                "volumeMounts" to mounts.takeIf { it.isNotEmpty() }?.let { FieldNode.Items(it) },
            )
        },
    )

    private fun serviceSpec(service: DemoService) = present(
        "clusterIP" to text(service.address),
        "ports" to items(
            fields("port" to number(service.port), "protocol" to text("TCP"), "targetPort" to number(service.targetPort)),
        ),
        "selector" to service.app?.let { fields("app" to text(it)) },
        "type" to text("ClusterIP"),
    )

    private fun eventFields(event: DemoEvent): Array<Pair<String, FieldNode>> {
        val involved = event.involved
        val type = DemoCatalog.kinds.find(involved.kind)?.gvk
        return arrayOf(
            "count" to number(event.count),
            "firstTimestamp" to time(event.firstSeen),
            "involvedObject" to present(
                "apiVersion" to type?.let { text(it.apiVersion) },
                "kind" to text(involved.kind.kind),
                "name" to text(involved.name),
                "namespace" to involved.namespace?.let(::text),
                "uid" to text(DemoMeta.uid(involved)),
            ),
            "lastTimestamp" to time(event.lastSeen),
            "message" to text(event.message),
            "reason" to text(event.reason),
            "source" to fields("component" to text(event.source)),
            "type" to text(typeOf(event)),
        )
    }

    private fun measured(item: DemoObject): Array<Pair<String, FieldNode>> =
        arrayOf("timestamp" to time(item.meta.createdAt), "window" to text(DemoUsage.EVERY.toString()))

    private fun usage(usage: Usage) = fields("cpu" to text(DemoUsage.cpu(usage)), "memory" to text(DemoUsage.memory(usage)))

    private fun containerUsage(pod: DemoPodMetrics) =
        FieldNode.Items(pod.containers.map { (name, used) -> fields("name" to text(name), "usage" to usage(used)) })

    private fun issuerSpec(issuer: DemoIssuer) =
        issuer.caSecret?.let { fields("ca" to fields("secretName" to text(it))) } ?: fields("selfSigned" to FieldNode.Fields.Empty)

    private fun issuerRef(issuer: ObjectRef) =
        fields("group" to text(issuer.kind.group), "kind" to text(issuer.kind.kind), "name" to text(issuer.name))

    private fun certificateSpec(certificate: DemoCertificate) = present(
        "commonName" to text(certificate.commonName),
        "dnsNames" to certificate.dnsNames.takeIf { it.isNotEmpty() }?.let { names -> FieldNode.Items(names.map(::text)) },
        "duration" to text("${certificate.lasts.inWholeHours}h"),
        "isCA" to FieldNode.Bool(certificate.isCa),
        "issuerRef" to issuerRef(certificate.issuer),
        "secretName" to text(certificate.secret),
    )

    private fun certificateStatus(certificate: DemoCertificate) = fields(
        "conditions" to conditionItems(),
        "notAfter" to time(certificate.issuedAt + certificate.lasts),
        "notBefore" to time(certificate.issuedAt),
        "renewalTime" to time(certificate.issuedAt + certificate.lasts * 2 / 3),
        "revision" to number(certificate.revision),
    )

    private fun issuer(issuer: DemoIssuer): List<Condition> {
        val reason = if (issuer.caSecret == null) "IsReady" else "KeyPairVerified"
        val message = if (issuer.caSecret == null) "" else "Signing CA verified"
        return listOf(Condition("Ready", true, reason, message, issuer.meta.createdAt))
    }

    /** The certificate stays valid while the next one is made. */
    private fun certificate(certificate: DemoCertificate): List<Condition> {
        val ready = "Certificate is up to date and has not expired"
        return listOf(Condition("Ready", true, "Ready", ready, certificate.meta.createdAt)) + listOfNotNull(
            certificate.renewing?.let { Condition("Issuing", true, DemoRenewal.REASON, DemoRenewal.MESSAGE, it) },
        )
    }

    private fun certificateRequest(request: DemoCertificateRequest): List<Condition> {
        val at = request.meta.createdAt
        return listOf(
            Condition("Approved", true, "cert-manager.io", "Certificate request has been approved by cert-manager.io", at),
            Condition("Ready", true, "Issued", "Certificate fetched from issuer successfully", at),
        )
    }

    private fun node(node: DemoNode): List<Condition> {
        val since = node.meta.createdAt
        return listOf(
            Condition("MemoryPressure", false, "KubeletHasSufficientMemory", "kubelet has sufficient memory available", since),
            Condition("DiskPressure", false, "KubeletHasNoDiskPressure", "kubelet has no disk pressure", since),
            Condition("PIDPressure", false, "KubeletHasSufficientPID", "kubelet has sufficient PID available", since),
            Condition("Ready", true, "KubeletReady", "kubelet is posting ready status", since),
        )
    }

    private fun pod(pod: DemoPod): List<Condition> {
        val unready = pod.containers.filterNot(pod::runs).joinToString(" ") { it.name }
        val reason = if (pod.ready) "" else "ContainersNotReady"
        val message = if (pod.ready) "" else "containers with unready status: [$unready]"
        return listOf(
            Condition("PodScheduled", true, "", "", pod.meta.createdAt),
            Condition("Initialized", true, "", "", pod.meta.createdAt),
            Condition("ContainersReady", pod.ready, reason, message, pod.run.since),
            Condition("Ready", pod.ready, reason, message, pod.run.since),
        )
    }

    private fun deployment(deployment: DemoDeployment): List<Condition> {
        val available = readyPods >= deployment.replicas
        val rolledOut = updatedPods == deployment.replicas && pods.size == updatedPods && pods.none { it.run is DemoRun.Starting }
        return listOf(
            Condition(
                "Available",
                available,
                if (available) "MinimumReplicasAvailable" else "MinimumReplicasUnavailable",
                if (available) "Deployment has minimum availability." else "Deployment does not have minimum availability.",
                deployment.readinessSince,
            ),
            Condition(
                "Progressing",
                true,
                if (rolledOut) "NewReplicaSetAvailable" else "ReplicaSetUpdated",
                "ReplicaSet \"${state.currentReplicaSet(deployment.ref)?.meta?.name}\" " +
                    if (rolledOut) "has successfully progressed." else "is progressing.",
                deployment.meta.createdAt,
            ),
        )
    }

    private fun facts(): KindFacts? = when (item) {
        is DemoNode -> KindFacts.Node(unschedulable = false)
        is DemoPod -> KindFacts.Pod(
            phase = if (item.run is DemoRun.Starting) "Pending" else "Running",
            containers = item.containers.map { container ->
                val runs = item.runs(container)
                val crashing = (item.run as? DemoRun.Crashing)?.takeIf { !runs }
                val state = if (runs) ContainerState.Running else ContainerState.Waiting(if (crashing != null) CRASH_LOOP else CREATING)
                ContainerFacts(container.name, runs, crashing?.restarts ?: 0, state)
            },
        )
        is DemoDeployment -> KindFacts.Replicas(item.replicas, readyPods, updatedPods, readyPods)
        is DemoReplicaSet -> KindFacts.Replicas(item.replicas, readyPods, available = readyPods)
        else -> null
    }

    private fun Condition.view() =
        ConditionView(type, if (status) "True" else "False", reason.takeIf { it.isNotEmpty() }, message.takeIf { it.isNotEmpty() })

    private fun conditionItems() = FieldNode.Items(
        conditions.map {
            val view = it.view()
            present(
                "lastTransitionTime" to time(it.since),
                "message" to view.message?.let(::text),
                "reason" to view.reason?.let(::text),
                "status" to text(view.status),
                "type" to text(view.type),
            )
        },
    )

    companion object {
        const val REVISION = "deployment.kubernetes.io/revision"
        const val CHANGE_CAUSE = "kubernetes.io/change-cause"
        const val RESTARTED_AT = "kubectl.kubernetes.io/restartedAt"
        const val CRASH_LOOP = "CrashLoopBackOff"
        const val CREATING = "ContainerCreating"
        const val BACK_OFF = "back-off 5m0s restarting failed container"

        fun typeOf(event: DemoEvent): String = if (event.type == EventType.WARNING) "Warning" else "Normal"
    }
}
