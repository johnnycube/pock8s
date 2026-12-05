package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.first

sealed interface ClusterTarget {
    data class To(val id: ClusterId) : ClusterTarget

    /** Long press on the chip, `ctx -`. */
    data object Previous : ClusterTarget
}

/**
 * Makes a cluster the active one. Instant and offline: no session is opened here. Lists open it lazily, and whatever
 * the session gate needs (unlock, consent, login, CA confirmation) shows up as the list's state, where the user can
 * act on it. An unreachable cluster can therefore always be selected and shows its calm unreachable state.
 */
@Inject
class SwitchCluster(
    private val clusters: ClusterRepository,
    private val navigation: NavigationStateStore,
) {
    suspend operator fun invoke(target: ClusterTarget): Outcome<ClusterId> {
        val selection = navigation.selection().first()
        val id = when (target) {
            is ClusterTarget.To -> target.id
            ClusterTarget.Previous -> selection.previous ?: return Outcome.Failure(KubeFailure.Unexpected("No previous cluster"))
        }
        if (clusters.find(id) == null) return Outcome.Failure(KubeFailure.UnknownCluster(id))
        navigation.saveSelection(selection.select(id))
        return Outcome.Success(id)
    }
}
