package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

/**
 * A Deployment's rollout history as `kubectl rollout history` reads it. Pure: no client here, the reads are in
 * [KubeResourcePort]. The request of `kubectl rollout undo` is the write channel's (`Rollbacks` in `data-kube-writes`).
 */
internal object Rollouts {
    const val REVISION = "deployment.kubernetes.io/revision"
    const val CHANGE_CAUSE = "kubernetes.io/change-cause"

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

    private fun images(replicaSet: KubeObject): List<String> =
        (replicaSet.arrayAt("spec", "template", "spec", "containers") ?: JsonArray(emptyList()))
            .mapNotNull { (it as? JsonObject)?.string("image") }
}
