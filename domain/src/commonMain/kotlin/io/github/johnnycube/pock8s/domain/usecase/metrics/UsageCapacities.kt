package io.github.johnnycube.pock8s.domain.usecase.metrics

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelectors
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.Quantities
import io.github.johnnycube.pock8s.domain.model.UsageCapacity
import io.github.johnnycube.pock8s.domain.model.UsageTarget

/**
 * Which usage a detail shows and what it is measured against (M7-3), from the object's own fields: a node's
 * `status.allocatable`, a pod's container requests and limits, a workload's pod template times the pods measured.
 * A request is the sum of the containers that set one; a limit is known only when every container sets one, since one
 * without a limit may use the whole node. Init containers are not counted, as `kubectl top` does not.
 */
object UsageCapacities {
    /** The kinds whose detail shows the usage of their pods, selected by `spec.selector`. */
    val WORKLOADS: Set<GroupKind> =
        setOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET, GroupKind.REPLICA_SET, GroupKind.JOB)

    /** The usage target of [detail], or null for a kind that has none (or a workload that selects nothing). */
    fun targetOf(detail: ObjectDetail): UsageTarget? {
        val ref = detail.ref
        return when {
            ref.kind == GroupKind.NODE -> UsageTarget.Node(ref.name)
            ref.kind == GroupKind.POD && ref.namespace != null -> UsageTarget.Pod(ref.namespace, ref.name)
            ref.kind in WORKLOADS && ref.namespace != null ->
                LabelSelectors.fromLabelSelector(detail.content.at("spec", "selector"))?.let { UsageTarget.Workload(ref, it) }
            else -> null
        }
    }

    /** What [detail] may use; [pods] is the number of pods a workload's usage summed. */
    fun of(detail: ObjectDetail, pods: Int? = null): UsageCapacity = when {
        detail.ref.kind == GroupKind.NODE -> node(detail.content)
        detail.ref.kind == GroupKind.POD -> containers(detail.content.at("spec", "containers"), 1)
        detail.ref.kind in WORKLOADS && pods != null && pods > 0 ->
            containers(detail.content.at("spec", "template", "spec", "containers"), pods.toLong())
        else -> UsageCapacity.Unknown
    }

    private fun node(content: FieldNode.Fields): UsageCapacity {
        val allocatable = content.at("status", "allocatable") as? FieldNode.Fields ?: return UsageCapacity.Unknown
        return UsageCapacity(
            cpuAllocatable = text(allocatable["cpu"])?.let(Quantities::cpuNanocores),
            memoryAllocatable = text(allocatable["memory"])?.let(Quantities::bytes),
        )
    }

    private fun containers(node: FieldNode?, times: Long): UsageCapacity {
        val list = (node as? FieldNode.Items)?.values?.filterIsInstance<FieldNode.Fields>().orEmpty()
        if (list.isEmpty()) return UsageCapacity.Unknown
        fun sum(section: String, resource: String, parse: (String) -> Long?, all: Boolean): Long? {
            val values = list.map { container -> text(container.at("resources", section, resource))?.let(parse) }
            if (all && values.any { it == null }) return null
            val known = values.filterNotNull()
            if (known.isEmpty()) return null
            // A sum or product that does not fit a Long is unknown: wrapped round, it would hide the line.
            var sum = 0L
            for (value in known) sum = Quantities.addOrNull(sum, value) ?: return null
            return Quantities.timesOrNull(sum, times)
        }
        return UsageCapacity(
            cpuRequest = sum("requests", "cpu", Quantities::cpuNanocores, all = false),
            cpuLimit = sum("limits", "cpu", Quantities::cpuNanocores, all = true),
            memoryRequest = sum("requests", "memory", Quantities::bytes, all = false),
            memoryLimit = sum("limits", "memory", Quantities::bytes, all = true),
        )
    }

    private fun text(node: FieldNode?): String? = when (node) {
        is FieldNode.Text -> node.value
        is FieldNode.Numeric -> node.literal
        else -> null
    }
}
