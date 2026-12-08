package io.github.johnnycube.pock8s.domain.usecase.write

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * The revisions an undo can go back to: the Deployment's history, newest first, as `kubectl rollout history` lists it.
 * A read; the choice goes to `PrepareAction`, which checks it against the history again.
 */
@Inject
class ReadRolloutHistory(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, deployment: ObjectRef): Outcome<List<RolloutRevision>> {
        if (deployment.kind != GroupKind.DEPLOYMENT) return Outcome.Failure(KubeFailure.UnknownKind(deployment.kind.toString()))
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return opened
        }
        return when (val read = session.resources.rolloutHistory(deployment)) {
            is Outcome.Success -> Outcome.Success(read.value.sortedByDescending { it.revision })
            is Outcome.Failure -> read
        }
    }
}
