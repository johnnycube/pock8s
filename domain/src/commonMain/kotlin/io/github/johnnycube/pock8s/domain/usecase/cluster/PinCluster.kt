package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository

/**
 * Pins or unpins a cluster. Pinned clusters sort first and are the ones Home asks when it opens; every other cluster
 * is asked when the user says so (spec, "Home across clusters"). The pin touches neither trust nor guard rails, so no
 * re-authentication.
 */
@Inject
class PinCluster(private val clusters: ClusterRepository) {
    suspend operator fun invoke(id: ClusterId, pinned: Boolean): Outcome<Unit> = caught("Pinning the cluster") {
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        if (config.pinned != pinned) clusters.save(config.copy(pinned = pinned))
        return Outcome.Success(Unit)
    }
}
