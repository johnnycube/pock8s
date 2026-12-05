package io.github.johnnycube.pock8s.domain.usecase.resource

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.usecase.resolveName
import kotlinx.coroutines.flow.first

/**
 * Resolves what the user typed (`po`, `deploy`, `hr`, `widgets.example.com`) against the cluster's discovery with the
 * palette's rules: core wins a clash, a clash between other groups fails as [KubeFailure.AmbiguousKind] with the
 * qualified names to choose from. Waits for discovery when it is still loading.
 */
@Inject
class ResolveKind(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, input: String): Outcome<ResourceType> {
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Failure -> return opened
            is Outcome.Success -> opened.value
        }
        return when (val discovery = session.discovery.catalog().first { it != DiscoveryState.Loading }) {
            is DiscoveryState.Ready -> discovery.catalog.resolveName(input)
            is DiscoveryState.Failed -> Outcome.Failure(discovery.failure)
            DiscoveryState.Loading -> Outcome.Failure(KubeFailure.Unexpected("discovery still loading"))
        }
    }
}
