package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.drill.DrillRules
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextChange
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelectors
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.map
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import kotlinx.coroutines.flow.first

/** Where a tap on a row body leads. */
sealed interface DrillResolution {
    /** Push one drill level. */
    data class Navigate(val target: NavTarget) : DrillResolution

    /** A Namespace row sets the namespace chip instead of pushing. */
    data class ChangeContext(val context: ContextChange) : DrillResolution
}

/**
 * Resolves a row tap with [DrillRules] and fills in what the target needs: the workload's label selector, the node
 * name, the owner uid. Without a usable selector the row opens its detail: an empty selector would list every pod.
 *
 * v0.1 limits: pods mounting a claim, managed objects of GitOps kinds (descriptors, M6) and container logs (M5) open the
 * detail view instead.
 */
@Inject
class ResolveDrill(private val sessions: ClusterSessions) {
    suspend operator fun invoke(
        cluster: ClusterId,
        type: ResourceType,
        row: ResourceRow,
        descriptorTarget: DrillTarget? = null,
    ): Outcome<DrillResolution> {
        val ref = row.ref
        val detail = DrillResolution.Navigate(NavTarget.Detail(cluster, ref))
        val target = DrillRules.resolve(type.group, type.kind, descriptorTarget, hasScaleSelector = type.hasScale)
        val resolution = when (target) {
            DrillTarget.PodsBySelector -> {
                val session = when (val opened = sessions.open(cluster)) {
                    is Outcome.Failure -> return opened
                    is Outcome.Success -> opened.value
                }
                val selector = when (val found = selectorOf(session, type, ref)) {
                    is Outcome.Failure -> return found
                    is Outcome.Success -> found.value
                }
                selector?.let { podsList(cluster, ref.namespace, ListFilter.Label(it)) } ?: detail
            }
            DrillTarget.PodsOnNode -> DrillResolution.Navigate(
                NavTarget.ResourceList(cluster, GroupKind.POD, NamespaceScope.All, fieldSelector = "spec.nodeName=${ref.name}"),
            )
            DrillTarget.OwnedJobs -> row.uid?.let { uid ->
                DrillResolution.Navigate(NavTarget.ResourceList(cluster, GroupKind.JOB, scopeOf(ref.namespace), ownerUid = uid))
            } ?: detail
            DrillTarget.Containers -> DrillResolution.Navigate(NavTarget.Detail(cluster, ref, DetailTab.CONTAINERS))
            DrillTarget.SetNamespace -> DrillResolution.ChangeContext(ContextChange(namespace = NamespaceScope.Named(ref.name)))
            DrillTarget.PodsMountingClaim, DrillTarget.ManagedObjects, DrillTarget.Logs, DrillTarget.None -> detail
        }
        return Outcome.Success(resolution)
    }

    private suspend fun selectorOf(session: ClusterSession, type: ResourceType, ref: ObjectRef): Outcome<String?> {
        val kind = type.groupKind
        return when {
            kind in MAP_SELECTOR_KINDS -> contentOf(session, ref).map { LabelSelectors.fromMap(it.at("spec", "selector")) }
            kind in LABEL_SELECTOR_KINDS -> contentOf(session, ref).map { LabelSelectors.fromLabelSelector(it.at("spec", "selector")) }
            // Unknown kinds with a scale subresource publish their selector there, as `kubectl scale` relies on.
            else -> session.resources.scaleSelector(ref)
        }
    }

    private suspend fun contentOf(session: ClusterSession, ref: ObjectRef): Outcome<FieldNode.Fields> =
        when (val state = session.resources.observe(ref).first { it !is ObjectState.Loading }) {
            is ObjectState.Ready -> Outcome.Success(state.detail.content)
            is ObjectState.Deleted -> Outcome.Failure(KubeFailure.NotFound(ref))
            is ObjectState.Forbidden -> Outcome.Failure(state.failure)
            is ObjectState.Unreachable -> state.stale?.let { Outcome.Success(it.content) } ?: Outcome.Failure(state.cause)
            is ObjectState.Failed -> Outcome.Failure(state.failure)
            ObjectState.Loading -> Outcome.Failure(KubeFailure.Unexpected("still loading"))
        }

    private fun podsList(cluster: ClusterId, namespace: String?, filter: ListFilter.Label): DrillResolution =
        DrillResolution.Navigate(NavTarget.ResourceList(cluster, GroupKind.POD, scopeOf(namespace), filter = filter))

    private fun scopeOf(namespace: String?): NamespaceScope = namespace?.let { NamespaceScope.Named(it) } ?: NamespaceScope.All

    private companion object {
        val MAP_SELECTOR_KINDS = setOf(GroupKind.SERVICE, GroupKind("", "ReplicationController"))
        val LABEL_SELECTOR_KINDS = setOf(
            GroupKind.DEPLOYMENT,
            GroupKind.STATEFUL_SET,
            GroupKind.DAEMON_SET,
            GroupKind.REPLICA_SET,
            GroupKind.JOB,
        )
    }
}
