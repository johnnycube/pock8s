package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Names
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.first

/**
 * Makes the cluster, the namespace and the kind of one object the context, for a tap on an object of another cluster
 * (Home's "Needs attention"). Like [SwitchCluster] it is instant and offline: no session is opened here.
 *
 * Namespace and kind are written together and before the cluster becomes active, so observers of the browse context
 * see one change, the final one, never a namespace of the old kind in between. A cluster-scoped object leaves the
 * namespace as it was: it stays chosen for the next namespaced kind. The previous values are kept as the single
 * switches keep them, so a long press on a chip leads back.
 */
@Inject
class SwitchToObject(
    private val clusters: ClusterRepository,
    private val navigation: NavigationStateStore,
) {
    suspend operator fun invoke(cluster: ClusterId, ref: ObjectRef): Outcome<Unit> {
        if (clusters.find(cluster) == null) return Outcome.Failure(KubeFailure.UnknownCluster(cluster))
        val namespace = ref.namespace
        // The reference comes from a cluster's answer. A namespace no API server could have is not written anywhere.
        if (namespace != null && !Names.isDns1123Label(namespace)) return Outcome.Failure(KubeFailure.InvalidName(namespace))
        val state = navigation.clusterState(cluster).first()
        val withKind = state.withKind(ref.kind)
        val next = if (namespace == null) withKind else withKind.withNamespace(NamespaceScope.Named(namespace))
        if (next != state) navigation.saveClusterState(cluster, next)
        if (namespace != null) navigation.touchRecent(cluster, HistoryType.NAMESPACE, namespace)
        navigation.touchRecent(cluster, HistoryType.KIND, ref.kind.toString())
        navigation.saveSelection(navigation.selection().first().select(cluster))
        return Outcome.Success(Unit)
    }
}
