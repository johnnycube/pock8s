package io.github.johnnycube.pock8s.domain.usecase.manifest

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerFieldsRemoved
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * "Remove the server's fields" (M4-8 design 3.6): a manifest copied from `kubectl get -o yaml` carries fields only the
 * server writes, each refused at its line; this one action takes them all out of the text, visibly, for the editor, which
 * marks the removed lines and can undo it. Nothing is read from the cluster and nothing is sent; the new text is read and
 * checked again like any other.
 */
@Inject
class RemoveServerFields(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, text: String): Outcome<ServerFieldsRemoved> {
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return opened
        }
        val removed = session.manifests.withoutServerFields(text)
        val done = (removed as? Outcome.Success)?.value ?: return removed
        // The gateway lists only the server's fields it left, so the screen marks no other problem as one it could fix.
        return if (done.unplaced.all { it.kind == ManifestProblem.Kind.SERVER_FIELD }) {
            removed
        } else {
            Outcome.Failure(KubeFailure.Unexpected("The fields left are not the server's"))
        }
    }
}
