package io.github.johnnycube.pock8s.domain.usecase.manifest

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FieldsLeft
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * "Leave those fields to their owners" after a field-manager conflict (M4-8 design 5.4): the read gateway takes the
 * conflict's fields out of the document's text, visibly, for the editor, which marks the removed lines and can undo it.
 * Nothing is sent; the new text is reviewed and dry-run again. A field the gateway cannot place is listed for the user.
 */
@Inject
class LeaveFieldsToOwners(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, conflict: ManifestConflict): Outcome<FieldsLeft> {
        if (conflict.manifest.cluster != cluster) return Outcome.Failure(KubeFailure.Unexpected(OTHER_CLUSTER))
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return opened
        }
        val left = session.manifests.leave(conflict.manifest.document, conflict.owned)
        val done = (left as? Outcome.Success)?.value ?: return left
        // The gateway lists only fields of this conflict, so the screen names no owner the server did not name.
        return if (done.unplaced.all {
                it in conflict.owned
            }
        ) {
            left
        } else {
            Outcome.Failure(KubeFailure.Unexpected("The fields left are not the conflict's"))
        }
    }
}
