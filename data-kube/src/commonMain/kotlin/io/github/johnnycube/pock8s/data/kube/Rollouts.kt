package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.time.Instant

/**
 * A Deployment's rollout history as `kubectl rollout history` reads it, and the request of `kubectl rollout undo`. Pure:
 * no client here, the reads are in [KubeResourcePort] and the write in [KubeWritePort].
 */
internal object Rollouts {
    const val REVISION = "deployment.kubernetes.io/revision"
    const val CHANGE_CAUSE = "kubernetes.io/change-cause"

    /** The label the Deployment controller adds to tell its ReplicaSets apart; the template it goes back to must not keep it. */
    const val TEMPLATE_HASH = "pod-template-hash"

    /** The ReplicaSets [deployment] controls by uid and that carry a revision, newest first. */
    fun history(deployment: KubeObject, replicaSets: List<KubeObject>): List<RolloutRevision> {
        val uid = deployment.uid ?: return emptyList()
        val current = deployment.annotations[REVISION]?.toLongOrNull()
        return replicaSets
            .filter { it.controller?.uid == uid }
            .mapNotNull { replicaSet ->
                val revision = replicaSet.annotations[REVISION]?.toLongOrNull() ?: return@mapNotNull null
                val name = replicaSet.name ?: return@mapNotNull null
                RolloutRevision(
                    revision = revision,
                    replicaSet = name,
                    createdAt = replicaSet.creationTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() },
                    images = images(replicaSet),
                    changeCause = replicaSet.annotations[CHANGE_CAUSE],
                    current = revision == current,
                )
            }
            .sortedByDescending { it.revision }
    }

    /**
     * The JSON patch of `kubectl rollout undo`, which puts the pod template of [replicaSet] back on [deployment] after a
     * `test` of the Deployment's uid: `replace` of `/spec/template` without the template hash label, then `replace` of
     * `/metadata/annotations` with the ReplicaSet's annotations, except those of [ROLLBACK_SKIPPED_ANNOTATIONS], which keep
     * the Deployment's values (kubectl's `annotationsToSkip`). The second op carries the change cause and the tool
     * annotations of that revision back, as kubectl does (M4-2 review L2).
     *
     * Null when the ReplicaSet is no longer that Deployment's or no longer carries [revision], or the Deployment is not
     * the one with [deploymentUid]: then nothing is sent, because it is not what the user confirmed.
     */
    fun undoBody(deploymentUid: String, deployment: KubeObject, revision: Long, replicaSet: KubeObject): String? {
        if (deployment.uid != deploymentUid) return null
        if (replicaSet.controller?.uid != deploymentUid) return null
        if (replicaSet.annotations[REVISION]?.toLongOrNull() != revision) return null
        val template = replicaSet.objectAt("spec", "template") ?: return null
        val metadata = template["metadata"] as? JsonObject ?: JsonObject(emptyMap())
        val labels = (metadata["labels"] as? JsonObject)?.let { JsonObject(it - TEMPLATE_HASH) }
        val cleaned = JsonObject(template + ("metadata" to JsonObject(metadata + listOfNotNull(labels?.let { "labels" to it }))))
        val kept = deployment.annotations.filterKeys { it in ROLLBACK_SKIPPED_ANNOTATIONS }
        val restored = replicaSet.annotations.filterKeys { it !in ROLLBACK_SKIPPED_ANNOTATIONS }
        val annotations = JsonObject((kept + restored).mapValues { (_, value) -> JsonPrimitive(value) })
        return buildJsonArray {
            // The server applies a JSON patch only when every `test` holds: a Deployment recreated under this name is refused.
            add(op("test", "/metadata/uid", JsonPrimitive(deploymentUid)))
            add(op("replace", "/spec/template", cleaned))
            add(op("replace", "/metadata/annotations", annotations))
        }.toString()
    }

    /**
     * kubectl's `annotationsToSkip` of `rollout undo`: the Deployment's own bookkeeping, never copied from a ReplicaSet. The
     * last three are kubectl master's newer keys of workload-aware scheduling (M4-2 review N3): the workload and pod
     * group a Deployment belongs to are its own, and an old ReplicaSet's values would move it to another.
     */
    val ROLLBACK_SKIPPED_ANNOTATIONS = setOf(
        "kubectl.kubernetes.io/last-applied-configuration",
        REVISION,
        "deployment.kubernetes.io/revision-history",
        "deployment.kubernetes.io/desired-replicas",
        "deployment.kubernetes.io/max-replicas",
        "deprecated.deployment.rollback.to",
        "scheduling.k8s.io/workload-name",
        "scheduling.k8s.io/group-template-name",
        "scheduling.k8s.io/parent-compositepodgroup",
    )

    private fun op(op: String, path: String, value: JsonElement) = buildJsonObject {
        put("op", JsonPrimitive(op))
        put("path", JsonPrimitive(path))
        put("value", value)
    }

    private fun images(replicaSet: KubeObject): List<String> =
        (replicaSet.arrayAt("spec", "template", "spec", "containers") ?: JsonArray(emptyList()))
            .mapNotNull { (it as? JsonObject)?.string("image") }
}
