package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Names
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.first

sealed interface NamespaceTarget {
    data class To(val scope: NamespaceScope) : NamespaceTarget

    /** Long press on the chip, `ns -`. */
    data object Previous : NamespaceTarget
}

/**
 * Sets the namespace of a cluster. Replaces the list in place, adds no back stack entry, and is remembered per cluster
 * across restarts. Manual entry is validated here because the picker accepts free text when listing is forbidden.
 */
@Inject
class SwitchNamespace(private val navigation: NavigationStateStore) {
    suspend operator fun invoke(cluster: ClusterId, target: NamespaceTarget): Outcome<NamespaceScope> {
        val state = navigation.clusterState(cluster).first()
        val scope = when (target) {
            is NamespaceTarget.To -> target.scope
            NamespaceTarget.Previous -> state.previousNamespace ?: return Outcome.Failure(KubeFailure.Unexpected("No previous namespace"))
        }
        if (scope is NamespaceScope.Named && !Names.isDns1123Label(scope.name)) return Outcome.Failure(KubeFailure.InvalidName(scope.name))
        // Cluster-wide is a property of a kind, not a choice the user makes for a cluster.
        if (scope == NamespaceScope.ClusterWide) return Outcome.Failure(KubeFailure.Unexpected("Cluster-wide is not a namespace choice"))
        navigation.saveClusterState(cluster, state.withNamespace(scope))
        if (scope is NamespaceScope.Named) navigation.touchRecent(cluster, HistoryType.NAMESPACE, scope.name)
        return Outcome.Success(scope)
    }
}
