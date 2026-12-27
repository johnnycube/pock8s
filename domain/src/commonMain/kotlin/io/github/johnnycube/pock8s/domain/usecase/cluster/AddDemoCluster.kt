package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.DemoCluster
import kotlin.time.Clock

/**
 * Adds the demo cluster, only ever because the user asked for it. It saves the one row and nothing else: it is no import, and
 * there is no vault entry to write, since the demo has no credential. A demo that is there already stays as it is.
 */
@Inject
class AddDemoCluster(private val clusters: ClusterRepository, private val demo: DemoCluster, private val clock: Clock) {
    suspend operator fun invoke(): Outcome<ClusterId> = caught(saving = true) {
        if (clusters.find(ClusterId.DEMO) == null) clusters.save(demo.addedAt(clock.now()))
        Outcome.Success(ClusterId.DEMO)
    }
}
