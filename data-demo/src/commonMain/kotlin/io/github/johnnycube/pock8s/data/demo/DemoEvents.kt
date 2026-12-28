package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The events of the demo: of what began within the last hour, as a server keeps no older ones, and of what still crashes. */
internal object DemoEvents {
    val KEPT = 1.hours

    /** Between two times the kubelet says that it waits with a restart. */
    private val BACK_OFF_EVERY = 13_650.milliseconds

    /** The events the workloads of [state] have caused up to [now]; those of a crashing pod are [crashing]. */
    fun of(state: DemoState, now: Instant): List<DemoEvent> = state.objects.flatMap { item ->
        when {
            now - item.meta.createdAt > KEPT -> emptyList()
            item is DemoPod -> started(item)
            item is DemoReplicaSet -> state.podsOf(item.ref).map { created(item, it) }
            item is DemoDeployment -> state.replicaSetsOf(item.ref).map { scaled(it, 0, it.replicas, it.meta.createdAt) }
            else -> emptyList()
        }
    }

    /** What the Deployment of [replicaSet] says when it changes how many pods that one has. */
    fun scaled(replicaSet: DemoReplicaSet, from: Int, to: Int, at: Instant) = event(
        checkNotNull(replicaSet.meta.owner),
        "ScalingReplicaSet",
        "Scaled ${if (to > from) "up" else "down"} replica set ${replicaSet.meta.name} from $from to $to",
        "deployment-controller",
        at,
    )

    fun created(replicaSet: DemoReplicaSet, pod: DemoPod) =
        event(replicaSet.ref, "SuccessfulCreate", "Created pod: ${pod.meta.name}", "replicaset-controller", pod.meta.createdAt)

    /** The pod of a ReplicaSet that is to have fewer goes [at] that moment. */
    fun deleted(replicaSet: ObjectRef, pod: DemoPod, at: Instant) =
        event(replicaSet, "SuccessfulDelete", "Deleted pod: ${pod.meta.name}", "replicaset-controller", at)

    /** The containers of [pod] are stopped, whoever wants the pod gone. */
    fun stopped(pod: DemoPod, at: Instant): List<DemoEvent> =
        pod.containers.filter(pod::runs).map { event(pod.ref, "Killing", "Stopping container ${it.name}", KUBELET, at) }

    /** From the node to the running containers; the last ones are due when the pod runs. */
    fun started(pod: DemoPod): List<DemoEvent> {
        val at = pod.meta.createdAt
        val name = pod.meta.name
        return listOf(
            event(pod.ref, "Scheduled", "Successfully assigned ${pod.meta.namespace}/$name to ${pod.node}", "default-scheduler", at),
        ) + pod.containers.flatMap { container ->
            listOf(
                event(pod.ref, "Pulled", "Container image \"${container.image}\" already present on machine", KUBELET, at + 2.seconds),
                event(pod.ref, "Created", "Created container: ${container.name}", KUBELET, at + 3.seconds),
                event(pod.ref, "Started", "Started container ${container.name}", KUBELET, at + DemoRun.STARTS_IN),
            )
        }
    }

    /** What cert-manager says of the certificate [certificate] waits for, once it is there. */
    fun issued(certificate: DemoCertificate): List<DemoEvent> {
        val at = certificate.due ?: return emptyList()
        val request = "Created new CertificateRequest resource \"${certificate.meta.name}-${certificate.revision + 1}\""
        return listOf(
            event(certificate.ref, "Requested", request, "cert-manager-certificates-request-manager", at),
            event(certificate.ref, "Issuing", "The certificate has been successfully issued", "cert-manager-certificates-issuing", at),
        )
    }

    /** What is said of [pod] again and again while it crashes, as often as it was by [now]; nothing of a pod that does not. */
    fun crashing(pod: DemoPod, now: Instant): List<DemoEvent> {
        val run = pod.run as? DemoRun.Crashing ?: return emptyList()
        val container = pod.containers.first()
        val times = ((now - run.began) / BACK_OFF_EVERY).toInt().coerceAtLeast(1)
        val last = (run.began + BACK_OFF_EVERY * times).wholeSeconds()
        val inPod = "${pod.meta.name}_${pod.meta.namespace}(${pod.meta.uid})"
        val backOff = "Back-off restarting failed container ${container.name} in pod $inPod"
        val pulled = "Container image \"${container.image}\" already present on machine"
        return listOf(
            event(pod.ref, "BackOff", backOff, KUBELET, run.began, last, EventType.WARNING, count = times),
            event(pod.ref, "Pulled", pulled, KUBELET, run.began, run.lastStart, count = run.restarts + 1),
        )
    }

    private fun event(
        involved: ObjectRef,
        reason: String,
        message: String,
        source: String,
        first: Instant,
        last: Instant = first,
        type: EventType = EventType.NORMAL,
        count: Int = 1,
    ): DemoEvent {
        val suffix = "$reason $message".hashCode().toUInt().toString(radix = 16).padStart(8, '0')
        val meta = DemoMeta(GroupKind.EVENT, involved.namespace, "${involved.name}.$suffix", first, version = 199L + count)
        return DemoEvent(meta, involved, type, reason, message, count, first, last, source)
    }

    /** The newest first, of one namespace or all of them, and of one object when [involved] is given. */
    fun list(state: DemoState, namespace: String?, involved: ObjectRef?): List<KubeEvent> = state.list(GroupKind.EVENT, namespace)
        .map { it as DemoEvent }
        .filter { involved == null || it.involved == involved }
        .sortedByDescending { it.lastSeen }
        .map { KubeEvent(it.meta.uid, it.involved, it.type, it.reason, it.message, it.count, it.firstSeen, it.lastSeen, it.source) }

    private const val KUBELET = "kubelet"
}
