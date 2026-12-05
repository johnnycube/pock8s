package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.status.HealthState

/**
 * Containers of a Pod from its content: init, regular and ephemeral containers with their status. The Pod drill of
 * the spec lands here ("Pod leads to containers").
 */
internal object Containers {
    private val failingWaits = setOf(
        "CrashLoopBackOff",
        "ErrImagePull",
        "ImagePullBackOff",
        "CreateContainerConfigError",
        "InvalidImageName",
    )

    fun of(content: FieldNode.Fields): List<ContainerModel> {
        val spec = content["spec"] as? FieldNode.Fields
        val status = content["status"] as? FieldNode.Fields
        return listOf(
            Triple("initContainers", "initContainerStatuses", ContainerKind.INIT),
            Triple("containers", "containerStatuses", ContainerKind.MAIN),
            Triple("ephemeralContainers", "ephemeralContainerStatuses", ContainerKind.EPHEMERAL),
        ).flatMap { (specKey, statusKey, kind) ->
            val statuses = items(status?.get(statusKey)).associateBy { text(it["name"]) }
            items(spec?.get(specKey)).map { container ->
                val name = text(container["name"]).orEmpty()
                model(name, kind, text(container["image"]), container, statuses[name])
            }
        }
    }

    private fun model(
        name: String,
        kind: ContainerKind,
        image: String?,
        spec: FieldNode.Fields,
        status: FieldNode.Fields?,
    ): ContainerModel {
        val ready = (status?.get("ready") as? FieldNode.Bool)?.value ?: false
        val restarts = (status?.get("restartCount") as? FieldNode.Numeric)?.literal?.toIntOrNull() ?: 0
        val state = status?.get("state") as? FieldNode.Fields
        val waiting = state?.get("waiting") as? FieldNode.Fields
        val terminated = state?.get("terminated") as? FieldNode.Fields
        val (health, reason) = when {
            status == null || state == null -> HealthState.UNKNOWN to null
            state["running"] != null -> when {
                ready || kind != ContainerKind.MAIN -> HealthState.HEALTHY to "Running"
                else -> HealthState.PROGRESSING to "Running, not ready"
            }
            waiting != null -> {
                val why = text(waiting["reason"])
                (if (why in failingWaits) HealthState.FAILED else HealthState.PROGRESSING) to why
            }
            terminated != null -> {
                val exit = (terminated["exitCode"] as? FieldNode.Numeric)?.literal?.toIntOrNull()
                val why = text(terminated["reason"]) ?: exit?.let { "Exit $it" }
                (if (exit == 0) HealthState.HEALTHY else HealthState.FAILED) to why
            }
            else -> HealthState.UNKNOWN to null
        }
        val ports = items(spec["ports"]).mapNotNull { port ->
            val number = (port["containerPort"] as? FieldNode.Numeric)?.literal ?: return@mapNotNull null
            val protocol = text(port["protocol"]) ?: "TCP"
            (text(port["name"])?.let { "$it " } ?: "") + "$number/$protocol"
        }
        return ContainerModel(name, kind, image, health, reason, ready, restarts, ports)
    }

    private fun items(node: FieldNode?): List<FieldNode.Fields> =
        (node as? FieldNode.Items)?.values.orEmpty().filterIsInstance<FieldNode.Fields>()

    private fun text(node: FieldNode?): String? = (node as? FieldNode.Text)?.value
}
