package io.github.johnnycube.pock8s.domain.usecase.logs

import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelectors
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** The pods and containers of a target as the follow sees them at one moment. */
internal sealed interface Topology {
    data object Resolving : Topology

    data class Ready(val pods: List<PodInfo>) : Topology

    data class Failed(val failure: LogFailure) : Topology
}

internal data class PodInfo(
    val name: String,
    val uid: String?,
    val containers: List<ContainerInfo>,
    /** The pod reached `Succeeded` or `Failed`: its containers will not run again, so a stream that ended stays ended. */
    val finished: Boolean = false,
)

internal data class ContainerInfo(val name: String, val init: Boolean = false, val restarts: Int? = null)

/**
 * Pods and containers of a [LogTarget], from the ports that already exist: the pod itself for a pod or container target,
 * the workload's selector and pod template plus the live pod list for a workload. Workload pods share the template's
 * containers, so following a hundred pods costs one pod watch, not a hundred.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal object LogTopology {
    /** What the pod list of a workload keeps of each pod: the table's Status column names reasons, not the phase. */
    private val POD_PHASE = ObjectPath(listOf(ObjectPath.Step.Key("status"), ObjectPath.Step.Key("phase")))

    fun observe(session: ClusterSession, target: LogTarget): Flow<Topology> = when (target) {
        is LogTarget.Container -> container(session, target)
        is LogTarget.Pod -> session.resources.observe(target.pod).map { state ->
            when (state) {
                ObjectState.Loading -> Topology.Resolving
                is ObjectState.Ready -> Topology.Ready(listOf(pod(state.detail, target.includeInit)))
                is ObjectState.Deleted -> if (state.lastKnown == null) Topology.Failed(LogFailure.NotFound) else Topology.Ready(emptyList())
                is ObjectState.Forbidden -> Topology.Failed(LogFailure.Forbidden(state.failure))
                is ObjectState.Unreachable -> state.stale?.let { Topology.Ready(listOf(pod(it, target.includeInit))) }
                    ?: Topology.Failed(LogFailure.ConnectionLost(state.cause))
                is ObjectState.Failed -> Topology.Failed(LogFailure.of(state.failure))
            }
        }
        is LogTarget.Workload -> workload(session, target)
    }

    /**
     * A container target knows its one source before the pod is read, so streaming starts at once. The pod adds its
     * restart count and tells when it is gone; when reading the pod is denied or fails, the stream still speaks for itself.
     */
    private fun container(session: ClusterSession, target: LogTarget.Container): Flow<Topology> {
        val fallback = Topology.Ready(listOf(PodInfo(target.pod.name, null, listOf(ContainerInfo(target.container)))))
        return session.resources.observe(target.pod).map { state ->
            when (state) {
                is ObjectState.Ready -> {
                    val pod = pod(state.detail, includeInit = true)
                    val container = pod.containers.firstOrNull { it.name == target.container } ?: ContainerInfo(target.container)
                    Topology.Ready(listOf(pod.copy(containers = listOf(container))))
                }
                is ObjectState.Deleted -> if (state.lastKnown == null) Topology.Failed(LogFailure.NotFound) else Topology.Ready(emptyList())
                ObjectState.Loading, is ObjectState.Forbidden, is ObjectState.Unreachable, is ObjectState.Failed -> fallback
            }
        }
    }

    private fun workload(session: ClusterSession, target: LogTarget.Workload): Flow<Topology> =
        session.resources.observe(target.workload)
            .map { state -> template(state, target) }
            .distinctUntilChanged()
            .flatMapLatest { template ->
                when (template) {
                    is Template.Pending -> flowOf(Topology.Resolving)
                    is Template.Broken -> flowOf(Topology.Failed(template.failure))
                    is Template.Known -> pods(session, target.namespace, template)
                }
            }

    private sealed interface Template {
        data object Pending : Template

        data class Broken(val failure: LogFailure) : Template

        data class Known(val selector: String, val containers: List<ContainerInfo>) : Template
    }

    private fun template(state: ObjectState, target: LogTarget.Workload): Template = when (state) {
        ObjectState.Loading -> Template.Pending
        is ObjectState.Ready -> known(state.detail, target)
        is ObjectState.Unreachable -> state.stale?.let { known(it, target) } ?: Template.Broken(LogFailure.ConnectionLost(state.cause))
        is ObjectState.Deleted -> Template.Broken(LogFailure.NotFound)
        is ObjectState.Forbidden -> Template.Broken(LogFailure.Forbidden(state.failure))
        is ObjectState.Failed -> Template.Broken(LogFailure.of(state.failure))
    }

    /** An empty selector would select every pod of the namespace, so a workload without one fails instead. */
    private fun known(detail: ObjectDetail, target: LogTarget.Workload): Template {
        val selector = LabelSelectors.fromLabelSelector(detail.content.at("spec", "selector"))
            ?: return Template.Broken(LogFailure.Other(KubeFailure.Unexpected("${target.workload.label} has no pod selector")))
        val podSpec = detail.content.at("spec", "template", "spec") as? FieldNode.Fields
        return Template.Known(selector, containers(podSpec, null, target.includeInit))
    }

    private fun pods(session: ClusterSession, namespace: String, template: Template.Known): Flow<Topology> = flow {
        val catalog = session.discovery.current()
        val type = when (catalog) {
            is DiscoveryState.Ready -> catalog.catalog.find(GroupKind.POD)
            is DiscoveryState.Failed -> return@flow emit(Topology.Failed(LogFailure.of(catalog.failure)))
            DiscoveryState.Loading -> null
        } ?: return@flow emit(Topology.Failed(LogFailure.Other(KubeFailure.UnknownKind(GroupKind.POD.toString()))))
        val pods = session.resources.watchTable(
            type,
            NamespaceScope.Named(namespace),
            Selectors(labels = template.selector),
            keep = setOf(POD_PHASE),
        )
        emitAll(
            pods.map { state ->
                when (state) {
                    is ListState.Syncing -> state.previous?.let { podsOf(it, template) } ?: Topology.Resolving
                    is ListState.Ready -> podsOf(state.table, template)
                    is ListState.Unreachable -> state.stale?.let { podsOf(it, template) }
                        ?: Topology.Failed(LogFailure.ConnectionLost(state.cause))
                    is ListState.Forbidden -> Topology.Failed(LogFailure.Forbidden(state.failure))
                    is ListState.Failed -> Topology.Failed(LogFailure.of(state.failure))
                }
            },
        )
    }

    private fun podsOf(table: ResourceTable, template: Template.Known): Topology = Topology.Ready(
        table.rows.sortedBy { it.ref.name }.map { row ->
            PodInfo(row.ref.name, row.uid, template.containers, finished = finished(row.kept))
        },
    )

    private fun pod(detail: ObjectDetail, includeInit: Boolean): PodInfo = PodInfo(
        name = detail.ref.name,
        uid = detail.uid.ifEmpty { null },
        containers = containers(
            detail.content["spec"] as? FieldNode.Fields,
            detail.content["status"] as? FieldNode.Fields,
            includeInit,
        ),
        finished = finished(detail.content),
    )

    private fun finished(pod: FieldNode.Fields?): Boolean = text(pod?.at("status", "phase")) in setOf("Succeeded", "Failed")

    /** Init containers first, as they run; then the containers; then ephemeral debug containers, which also log. */
    private fun containers(spec: FieldNode.Fields?, status: FieldNode.Fields?, includeInit: Boolean): List<ContainerInfo> {
        val groups = buildList {
            if (includeInit) add(Triple("initContainers", "initContainerStatuses", true))
            add(Triple("containers", "containerStatuses", false))
            add(Triple("ephemeralContainers", "ephemeralContainerStatuses", false))
        }
        return groups.flatMap { (specKey, statusKey, init) ->
            val restarts = items(status?.get(statusKey)).associate { entry ->
                text(entry["name"]) to (entry["restartCount"] as? FieldNode.Numeric)?.literal?.toIntOrNull()
            }
            items(spec?.get(specKey)).mapNotNull { container ->
                val name = text(container["name"]) ?: return@mapNotNull null
                ContainerInfo(name, init, restarts[name])
            }
        }
    }

    private fun items(node: FieldNode?): List<FieldNode.Fields> =
        (node as? FieldNode.Items)?.values.orEmpty().filterIsInstance<FieldNode.Fields>()

    private fun text(node: FieldNode?): String? = (node as? FieldNode.Text)?.value
}
