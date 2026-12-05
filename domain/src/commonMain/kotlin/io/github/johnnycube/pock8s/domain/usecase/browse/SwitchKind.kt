package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.first

sealed interface KindTarget {
    data class To(val kind: GroupKind) : KindTarget

    data object Previous : KindTarget
}

/** Sets the kind of a cluster. Same rules as [SwitchNamespace]: in place, remembered, recents updated. */
@Inject
class SwitchKind(private val navigation: NavigationStateStore) {
    suspend operator fun invoke(cluster: ClusterId, target: KindTarget): Outcome<GroupKind> {
        val state = navigation.clusterState(cluster).first()
        val kind = when (target) {
            is KindTarget.To -> target.kind
            KindTarget.Previous -> state.previousKind ?: return Outcome.Failure(KubeFailure.Unexpected("No previous kind"))
        }
        navigation.saveClusterState(cluster, state.withKind(kind))
        navigation.touchRecent(cluster, HistoryType.KIND, kind.toString())
        return Outcome.Success(kind)
    }
}
