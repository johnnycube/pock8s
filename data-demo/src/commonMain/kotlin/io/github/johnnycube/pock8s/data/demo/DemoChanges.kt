package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlin.time.Instant

/**
 * What a change makes of [state] at [now]: each function returns the next state, and changes nothing by itself. Use one instance
 * for one change. What the controllers of a real cluster would do about it is done with it: a ReplicaSet makes and removes its
 * pods, and what happened is written down as events. A change that asks for what is there already changes nothing.
 */
internal class DemoChanges(val state: DemoState, private val now: Instant) {
    private val version = state.version + 1
    private val objects: MutableMap<ObjectRef, DemoObject> = state.objects.associateByTo(LinkedHashMap()) { it.ref }
    private var named = state.named
    private val gone = mutableSetOf<ObjectRef>()

    /** Of a change that makes or removes many pods, only the first ones are told about, as a server sums up events that repeat. */
    private var podsToldOf = 0

    fun scale(deployment: DemoDeployment, replicas: Int): DemoState {
        val current = state.currentReplicaSet(deployment.ref)
        if (replicas == deployment.replicas || current == null) return state
        put(deployment.copy(meta = deployment.meta.newSpec(), replicas = replicas))
        resize(current, replicas, now)
        return done(deployment.ref)
    }

    fun pause(deployment: DemoDeployment, paused: Boolean): DemoState {
        if (deployment.paused == paused) return state
        put(deployment.copy(meta = deployment.meta.newSpec(), paused = paused))
        return done(deployment.ref)
    }

    /** A new ReplicaSet with a new revision; the one before stays without pods, so there is a revision to go back to. */
    fun restart(deployment: DemoDeployment, restartedAt: String): DemoState {
        if (deployment.restartedAt == restartedAt) return state
        val asked = deployment.copy(meta = deployment.meta.newSpec(), restartedAt = restartedAt)
        val hash = newName() + newName()
        return rollOut(asked, DemoReplicaSet.of(asked, hash, newRevision(deployment), now, version))
    }

    /** Back to the pod template and the annotations of [to], which becomes the newest revision. */
    fun undo(deployment: DemoDeployment, to: DemoReplicaSet): DemoState {
        if (to == state.currentReplicaSet(deployment.ref)) return state
        val meta = deployment.meta.newSpec().copy(annotations = to.meta.annotations)
        val asked = deployment.copy(meta = meta, containers = to.containers, restartedAt = to.restartedAt)
        return rollOut(asked, to.copy(meta = to.meta.copy(version = version), revision = newRevision(deployment)))
    }

    /** Labels and annotations are no part of the spec, so the generation stays. */
    fun labels(deployment: DemoDeployment, set: Map<String, String>, remove: Set<String>): DemoState {
        val labels = deployment.meta.labels + set - remove
        return metadata(deployment, deployment.meta.copy(labels = labels))
    }

    fun annotations(deployment: DemoDeployment, set: Map<String, String>, remove: Set<String>): DemoState {
        val annotations = deployment.meta.annotations + set - remove
        // The controller copies what is new to the ReplicaSet of now, and takes nothing away there.
        state.currentReplicaSet(deployment.ref)?.takeIf { annotations != deployment.meta.annotations }?.let {
            put(it.copy(meta = it.meta.copy(annotations = it.meta.annotations + set, version = version)))
        }
        return metadata(deployment, deployment.meta.copy(annotations = annotations))
    }

    /** The pod's ReplicaSet makes another one in its place, unless a rollout was taking the pod away anyway. */
    fun delete(pod: DemoPod): DemoState {
        val replicaSet = pod.meta.owner?.let(state::find) as? DemoReplicaSet
        remove(pod)
        tell(DemoEvents.stopped(pod, now))
        if (replicaSet == null) return done(null)
        put(replicaSet.copy(meta = replicaSet.meta.copy(version = version)))
        if (pod.until == null) add(replicaSet, 1)
        val deployment = replicaSet.meta.owner?.let(state::find) as? DemoDeployment ?: return done(null)
        put(deployment.copy(meta = deployment.meta.copy(version = version)))
        return done(deployment.ref)
    }

    /** The next certificate is issued a moment later ([DemoCertificate.due]); until then the one there is stays valid. */
    fun renew(certificate: DemoCertificate): DemoState {
        val asked = certificate.copy(meta = certificate.meta.copy(version = version), renewing = now)
        put(asked)
        tell(DemoEvents.issued(asked))
        return done(null)
    }

    private fun metadata(deployment: DemoDeployment, meta: DemoMeta): DemoState {
        if (meta == deployment.meta) return state
        put(deployment.copy(meta = meta.copy(version = version)))
        return done(deployment.ref)
    }

    /** The pods of [to] start; the ready ones of the ReplicaSets before it stay until those run. */
    private fun rollOut(deployment: DemoDeployment, to: DemoReplicaSet): DemoState {
        put(deployment)
        put(to)
        resize(to, deployment.replicas, now)
        val others = state.replicaSetsOf(deployment.ref).filter { it.ref != to.ref }.sortedByDescending { it.revision }
        for (other in others) {
            if (other.replicas > 0) resize(other, 0, now + DemoRun.STARTS_IN)
        }
        // As the Deployment's revisionHistoryLimit says; one that still has pods is not old yet.
        others.drop(KEPT_REVISIONS).filter { state.podsOf(it.ref).isEmpty() }.forEach { objects.remove(it.ref) }
        return done(deployment.ref)
    }

    /** Gives [replicaSet] as many pods as [replicas]. Those too many go at [until] when they are ready, the others at once. */
    private fun resize(replicaSet: DemoReplicaSet, replicas: Int, until: Instant) {
        if (replicas == replicaSet.replicas) return
        put(replicaSet.copy(meta = replicaSet.meta.newSpec(), replicas = replicas))
        tell(listOf(DemoEvents.scaled(replicaSet, replicaSet.replicas, replicas, now)))
        val pods = state.podsOf(replicaSet.ref).filter { it.until == null }
        if (replicas > pods.size) add(replicaSet, replicas - pods.size)
        // As the ReplicaSet controller chooses: what is not ready first, then the youngest.
        val order = compareBy<DemoPod> { it.ready }.thenByDescending { it.meta.createdAt }
        for (pod in pods.sortedWith(order).take((pods.size - replicas).coerceAtLeast(0))) {
            val at = if (pod.ready) until else now
            if (at > now) put(pod.copy(meta = pod.meta.copy(version = version), until = at)) else remove(pod)
            tellOfPod { listOf(DemoEvents.deleted(replicaSet.ref, pod, at)) + DemoEvents.stopped(pod, at) }
        }
    }

    private fun add(replicaSet: DemoReplicaSet, count: Int) {
        val pods = objects.values.filterIsInstance<DemoPod>()
        val used = pods.map { it.address }.toSet()
        val free = ADDRESSES.filter { "198.51.100.$it" !in used }.ifEmpty { ADDRESSES.toList() }
        val nodes = state.objects.filterIsInstance<DemoNode>().filter { CONTROL_PLANE !in it.meta.labels }.map { it.meta.name }
        val load = nodes.associateWithTo(LinkedHashMap()) { node -> pods.count { it.node == node } }
        repeat(count) { index ->
            val node = load.minBy { it.value }.key
            load[node] = load.getValue(node) + 1
            // More pods than the range has addresses share them.
            val pod = DemoPod.of(replicaSet, newName(), now, node, free[index % free.size], DemoRun.Starting(now), version)
            put(pod)
            tellOfPod { listOf(DemoEvents.created(replicaSet, pod)) + DemoEvents.started(pod) }
        }
    }

    private fun remove(pod: DemoPod) {
        objects.remove(pod.ref)
        gone += pod.ref
    }

    private fun put(item: DemoObject) {
        objects[item.ref] = item
    }

    private fun tellOfPod(events: () -> List<DemoEvent>) {
        if (podsToldOf++ < MOST_PODS_TOLD_OF) tell(events())
    }

    /** An event that says the same again counts up, as on a server. One that was only planned is replaced. */
    private fun tell(events: List<DemoEvent>) = events.forEach { event ->
        val before = (objects[event.ref] as? DemoEvent)?.takeIf { it.firstSeen <= now }
        val told = before?.copy(count = before.count + 1, lastSeen = event.lastSeen) ?: event
        put(told.copy(meta = told.meta.copy(version = version)))
    }

    private fun done(deployment: ObjectRef?): DemoState {
        // What was still to happen to a pod that is gone does not happen.
        if (gone.isNotEmpty()) objects.values.removeAll { it is DemoEvent && it.involved in gone && it.firstSeen > now }
        // Room for what time changes in the objects ([DemoState.settled]) before the next change gives out a version.
        val next = DemoState(objects.values.toList(), version + objects.size, named)
        val before = deployment?.let(state::find) as? DemoDeployment ?: return next
        val after = next.find(before.ref) as? DemoDeployment ?: return next
        if (state.isAvailable(before) == next.isAvailable(after)) return next
        put(after.copy(readinessSince = now))
        return next.copy(objects = objects.values.toList())
    }

    private fun newRevision(deployment: DemoDeployment): Long = (state.currentReplicaSet(deployment.ref)?.revision ?: 0) + 1

    private fun DemoMeta.newSpec() = copy(version = this@DemoChanges.version, generation = (generation ?: 0) + 1)

    /** Five letters and digits as Kubernetes puts them behind a name. No two are the same until all of them were used. */
    private fun newName(): String {
        var left = (++named * SPREAD) % NAMES
        return buildString {
            repeat(NAME_LENGTH) {
                append(LETTERS[(left % LETTERS.length).toInt()])
                left /= LETTERS.length
            }
        }
    }

    companion object {
        /** `spec.revisionHistoryLimit`, as Kubernetes sets it when nobody does. */
        const val KEPT_REVISIONS = 10

        private const val MOST_PODS_TOLD_OF = 25
        private const val NAME_LENGTH = 5

        private const val LETTERS = "bcdfghjklmnpqrstvwxz2456789"

        /** 27 letters in five places. */
        private const val NAMES = 14_348_907L

        /** Shares no factor with [NAMES], so [newName] reaches every name; large, so two in a row look unlike each other. */
        private const val SPREAD = 9_176_323L
        private const val CONTROL_PLANE = "node-role.kubernetes.io/control-plane"
        private val ADDRESSES = 10..250
    }
}
