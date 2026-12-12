package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.session.ClusterOpenRequests
import io.github.johnnycube.pock8s.domain.session.ClusterOpenSignal
import kotlinx.coroutines.flow.Flow

/** When to look for another app's request ([OpenRequestedCluster]) and when a lock drops what the shell asks about it. */
@Inject
class ObserveClusterOpens(private val requests: ClusterOpenRequests) {
    operator fun invoke(): Flow<ClusterOpenSignal> = requests.signals
}
