package io.github.johnnycube.pock8s.domain.usecase.manifest

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.usecase.write.EditFacts
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/** Where the apply of one manifest object stands. The last value of the flow is one of the terminal states. */
sealed interface ManifestApplying {
    /** Not finished: [WriteProgress.Confirmed], while a cancel still stops it, or [WriteProgress.Sending]. */
    data class Sending(val progress: WriteProgress) : ManifestApplying

    /**
     * Terminal: applied. [appearedSincePreview] when the preview found no object and the server's answer names other
     * managers: someone created it between the preview and the apply, and the manifest's fields were added to theirs
     * ("Applied over an object that appeared since your preview", design 4.3). Informative: the channel reads right before
     * it sends, and the attempt that applies follows that read at once (kube-kmp 0.5.0 neither waits for a 429 nor sends
     * again after a 401), but an object can still be made in between.
     *
     * False is no proof that the object was new: one that another pock8s user or device created names only `pock8s` too,
     * and one without `managedFields` names nobody. Only the server's 201 or 200 tells, which kube-kmp does not report yet.
     */
    data class Applied(val result: WriteResult.Accepted, val appearedSincePreview: Boolean) : ManifestApplying

    /** Terminal: the object changed since the preview (a stale 409). Nothing was changed; preview again. */
    data object Stale : ManifestApplying

    /** Terminal: the object did not exist at the preview and does now; the channel sent nothing. Preview again. */
    data object ExistsNow : ManifestApplying

    /** Terminal: another manager applied the manifest's fields since the preview. The conflict view comes next. */
    class Conflict(val conflict: ManifestConflict) : ManifestApplying {
        override fun toString(): String = "Conflict($conflict)"
    }

    /** Terminal: any other end, as the gate says: not confirmed, refused, failed, not sent or unknown. */
    data class Ended(val progress: WriteProgress) : ManifestApplying
}

/**
 * Applies a previewed manifest object (M4-8 design 5.3): exactly the request of [ManifestPreview.Ready] through
 * [WriteGate], with the user's [Confirmation], which carries the preview's receipt, so the diff the user accepted is the
 * diff of the bytes that go out. Logged with the apply's facts (design 9): the body's hash (not for a Secret), the
 * number of changed values, the live `resourceVersion` or `new`, and `force`. A conflict, an unknown outcome or a lapse is
 * never sent again by itself.
 *
 * A CustomResourceDefinition that was applied, or may have been (an unknown outcome), is noted in the cluster's live
 * session ([io.github.johnnycube.pock8s.domain.port.ManifestPort.definitionApplied]): its kind may be served soon, so
 * reading the text refreshes discovery for it again (M4-8 A2 re-review). Without a live session there is nothing to tell:
 * a new one reads discovery afresh.
 */
@Inject
class ApplyManifest(private val gate: WriteGate, private val sessions: ClusterSessions) {
    operator fun invoke(cluster: ClusterId, preview: ManifestPreview.Ready, confirmation: Confirmation): Flow<ManifestApplying> {
        val manifest = preview.manifest
        val facts = EditFacts(preview.diff.entries.size, manifest.live?.resourceVersion)
        return gate.sendEdit(cluster, preview.request, confirmation, facts).onEach { progress ->
            val result = (progress as? WriteProgress.Finished)?.result
            val mayBeApplied = result is WriteResult.Accepted || result is WriteResult.Unknown
            if (mayBeApplied && manifest.ref.kind == GroupKind.CUSTOM_RESOURCE_DEFINITION) {
                sessions.live.value.firstOrNull { it.clusterId == cluster }?.manifests?.definitionApplied(manifest.ref.name)
            }
        }.map { progress ->
            when (progress) {
                is WriteProgress.Confirmed, WriteProgress.Sending -> ManifestApplying.Sending(progress)
                is WriteProgress.Finished -> when (val result = progress.result) {
                    is WriteResult.Accepted -> ManifestApplying.Applied(
                        result,
                        appearedSincePreview = manifest.isNew && result.answer?.let(::writtenByOthers) == true,
                    )
                    is WriteResult.Failed -> failed(result.failure, preview) ?: ManifestApplying.Ended(progress)
                    else -> ManifestApplying.Ended(progress)
                }
                else -> ManifestApplying.Ended(progress)
            }
        }
    }

    private fun failed(failure: KubeFailure, preview: ManifestPreview.Ready): ManifestApplying? = when {
        failure is KubeFailure.Conflict && failure.reason == ConflictReason.Stale -> ManifestApplying.Stale
        failure is KubeFailure.Changed -> if (preview.manifest.isNew) ManifestApplying.ExistsNow else ManifestApplying.Stale
        // A new object has no owners: a conflict says someone created it since the preview (review M1).
        failure is KubeFailure.Conflict && failure.reason is ConflictReason.FieldManagers && preview.manifest.isNew ->
            ManifestApplying.ExistsNow
        failure is KubeFailure.Conflict && !preview.forced -> (failure.reason as? ConflictReason.FieldManagers)
            ?.let { (owned) -> owned.takeIf { it.isNotEmpty() } }
            ?.let { ManifestApplying.Conflict(ManifestConflict.of(preview.manifest, it)) }
        else -> null
    }
}
