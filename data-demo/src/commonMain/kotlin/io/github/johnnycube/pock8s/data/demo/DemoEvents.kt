package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The events of the demo: of what began within the last hour, as a server keeps no older ones, and of what still crashes. */
internal object DemoEvents {
    private val KEPT = 1.hours

    /** The events the workloads of [state] have caused up to [now]. */
    fun of(state: DemoState, now: Instant): List<DemoEvent> = state.objects.flatMap { item ->
        when {
            item is DemoPod && item.run is DemoRun.Crashing -> crashing(item, item.run, now)
            now - item.meta.createdAt > KEPT -> emptyList()
            item is DemoPod -> started(item)
            item is DemoReplicaSet -> state.podsOf(item.ref).map { created(item, it) }
            item is DemoDeployment -> listOfNotNull(state.currentReplicaSet(item.ref)?.let { scaled(item, it) })
            else -> emptyList()
        }
    }

    private fun scaled(deployment: DemoDeployment, to: DemoReplicaSet) = event(
        deployment.ref,
        "ScalingReplicaSet",
        "Scaled up replica set ${to.meta.name} from 0 to ${to.replicas}",
        "deployment-controller",
        to.meta.createdAt,
    )

    private fun created(replicaSet: DemoReplicaSet, pod: DemoPod) =
        event(replicaSet.ref, "SuccessfulCreate", "Created pod: ${pod.meta.name}", "replicaset-controller", pod.meta.createdAt)

    private fun started(pod: DemoPod): List<DemoEvent> {
        val at = pod.meta.createdAt
        val name = pod.meta.name
        return listOf(
            event(pod.ref, "Scheduled", "Successfully assigned ${pod.meta.namespace}/$name to ${pod.node}", "default-scheduler", at),
        ) + pod.containers.flatMap { container ->
            listOf(
                event(pod.ref, "Pulled", "Container image \"${container.image}\" already present on machine", KUBELET, at + 2.seconds),
                event(pod.ref, "Created", "Created container: ${container.name}", KUBELET, at + 3.seconds),
                event(pod.ref, "Started", "Started container ${container.name}", KUBELET, at + 4.seconds),
            )
        }
    }

    private fun crashing(pod: DemoPod, run: DemoRun.Crashing, now: Instant): List<DemoEvent> {
        val container = pod.containers.first()
        val began = now - 71.minutes
        val inPod = "${pod.meta.name}_${pod.meta.namespace}(${pod.meta.uid})"
        val backOff = "Back-off restarting failed container ${container.name} in pod $inPod"
        val pulled = "Container image \"${container.image}\" already present on machine"
        return listOf(
            event(pod.ref, "BackOff", backOff, KUBELET, began, run.since + 5.seconds, EventType.WARNING, count = 312),
            event(pod.ref, "Pulled", pulled, KUBELET, began, run.lastStart, count = run.restarts + 1),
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
        val meta = DemoMeta(GroupKind.EVENT, involved.namespace, "${involved.name}.$suffix", first, version = 200)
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
