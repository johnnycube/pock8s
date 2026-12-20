package io.github.johnnycube.pock8s.domain.usecase.edit

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.edit.ObjectDiff
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.DryRunReceipt
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.PreparedEdit
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PreviewWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress

/** What the dry run of an edit gave: the diff to confirm, or why there is none. */
sealed interface EditPreview {
    /**
     * The server accepted the dry run of exactly [request]: [diff] shows what it will store, with the server's
     * [warnings] (text from the cluster) above it, and the confirmation asks for [friction]. [receipt] goes into the
     * confirmation the sheet makes; the guard accepts it for this request, for ten minutes, until the app locks or goes to
     * the background. Only [PreviewEdit] makes one, so [ApplyEdit] sends exactly what was previewed.
     */
    class Ready private constructor(
        val base: EditBase,
        /** What the dry run sent and the save sends: internal, because its body may hold a Secret's values (review L2). */
        internal val request: ActionRequest,
        val receipt: DryRunReceipt,
        val diff: ObjectDiff,
        val warnings: List<String>,
        val warningsTruncated: Boolean,
        val tier: RiskTier,
        val friction: Friction,
        /** Whether [diff] is the server's answer; false when the server sent no object back and it shows the edit itself. */
        val fromServer: Boolean,
        /**
         * The object as the dry run says the server will store it, masked: what the line diff draws against the base. A
         * masked value is its length and fingerprint, never its value.
         */
        val stored: FieldNode.Fields,
    ) : EditPreview {
        override fun toString(): String = "Ready(${base.ref.label}, ${diff.entries.size} changes, $tier, $friction)"

        internal companion object {
            fun of(
                base: EditBase,
                request: ActionRequest,
                receipt: DryRunReceipt,
                diff: ObjectDiff,
                warnings: List<String>,
                warningsTruncated: Boolean,
                tier: RiskTier,
                friction: Friction,
                fromServer: Boolean,
                stored: FieldNode.Fields,
            ): Ready = Ready(base, request, receipt, diff, warnings, warningsTruncated, tier, friction, fromServer, stored)
        }
    }

    /** The cluster is read-only until a write window opens; the dry run needs it too. The draft is untouched. */
    data object RequiresWriteWindow : EditPreview

    /** The object changed since it was opened: the conflict view ([ReadEditConflict]) comes before any confirmation. */
    data object Stale : EditPreview

    /** The server refused the object as invalid, with its reasons per field. */
    data class Invalid(val causes: List<InvalidCause>) : EditPreview

    /** The server refused the dry run otherwise (strict validation, permissions, an apply schema error). */
    data class Refused(val failure: KubeFailure) : EditPreview

    /** The guard does not let the request proceed as it stands. */
    data class Rejected(val reason: String) : EditPreview

    /** "The preview did not finish. Nothing was changed. Try again." No answer, or the dry run never went out. */
    data class NotFinished(val result: WriteResult?) : EditPreview
}

/**
 * The dry run of a prepared edit and its diff (M4-1 design 3.6, 3.7): the request goes to the server as a dry run with
 * strict field validation through [PreviewWrite], and the guard's receipt of the accepted dry run binds exactly its
 * bytes. A refused, unanswered or stale dry run cannot be confirmed.
 *
 * The request is the domain's: an update of the one object, the prepared body as it is, and the floor of the base or the
 * one [EditFloors] keeps for the object at that version (T3 after an overwrite). A screen cannot set another floor or `force` on it.
 */
@Inject
class PreviewEdit(private val preview: PreviewWrite, private val plan: PlanWrite, private val floors: EditFloors) {
    suspend operator fun invoke(cluster: ClusterId, edit: PreparedEdit): EditPreview {
        val base = edit.base
        val request = ActionRequest.edit(
            ActionVerb.UPDATE,
            base.ref.kind,
            base.ref.namespace,
            base.ref.name,
            edit.body,
            // The base's floor, and the one the domain keeps for this object at this version (review L1).
            minimumTier = floors.of(base),
        )
        val (tier, friction) = when (val planned = plan(cluster, request)) {
            is WritePlan.Ready -> planned.tier to planned.friction
            is WritePlan.NeedsWriteWindow -> return EditPreview.RequiresWriteWindow
            is WritePlan.Refused -> return EditPreview.Rejected(planned.reason)
            is WritePlan.Failed -> return EditPreview.Refused(planned.failure)
        }
        val dryRun = preview.dryRun(cluster, request)
        val result = when (val progress = dryRun.progress) {
            is WriteProgress.Finished -> progress.result
            WriteProgress.RequiresWriteWindow -> return EditPreview.RequiresWriteWindow
            is WriteProgress.Rejected -> return EditPreview.Rejected(progress.reason)
            else -> return EditPreview.NotFinished(null)
        }
        return when (result) {
            is WriteResult.Accepted -> {
                val receipt = dryRun.receipt ?: return EditPreview.NotFinished(result)
                val answer = result.answer
                // Masked in the write channel already; again here, so a channel that slipped cannot show a Secret value.
                val stored = answer?.content?.let { SecretMasking.mask(it, SecretMasking.policyFor(base.ref.kind)) } ?: edit.content
                val diff = ObjectDiff.of(
                    base.content,
                    edit.content,
                    stored,
                    base.ref.kind,
                    base.listKeys,
                    base.ownership,
                    base.statusSubresource,
                )
                EditPreview.Ready.of(
                    base, request, receipt, diff, answer?.warnings.orEmpty(), answer?.warningsTruncated == true, tier, friction,
                    fromServer = answer != null,
                    stored = stored,
                )
            }
            is WriteResult.Failed -> when (val failure = result.failure) {
                is KubeFailure.Conflict -> if (failure.reason == ConflictReason.Stale) EditPreview.Stale else EditPreview.Refused(failure)
                is KubeFailure.Invalid -> EditPreview.Invalid(failure.causes)
                else -> EditPreview.Refused(failure)
            }
            else -> EditPreview.NotFinished(result)
        }
    }
}
