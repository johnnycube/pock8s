package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.first

/**
 * Makes the demo cluster, once it was added, the active one on its Deployments, in the namespace its row starts in. The kind is
 * written before the cluster becomes active, so who observes the browse context sees one change, and the shell opens that list.
 * Without the demo's row it fails and changes nothing.
 */
@Inject
class OpenDemoCluster(private val clusters: ClusterRepository, private val navigation: NavigationStateStore) {
    suspend operator fun invoke(): Outcome<Unit> = caught(saving = true) {
        val id = ClusterId.DEMO
        if (clusters.find(id) == null) return@caught Outcome.Failure(KubeFailure.UnknownCluster(id))
        navigation.saveClusterState(id, navigation.clusterState(id).first().withKind(GroupKind.DEPLOYMENT))
        navigation.touchRecent(id, HistoryType.KIND, GroupKind.DEPLOYMENT.toString())
        navigation.saveSelection(navigation.selection().first().select(id))
        Outcome.Success(Unit)
    }
}
