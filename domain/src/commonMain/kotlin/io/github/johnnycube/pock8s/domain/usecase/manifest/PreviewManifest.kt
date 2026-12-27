package io.github.johnnycube.pock8s.domain.usecase.manifest

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.edit.ControlNotice
import io.github.johnnycube.pock8s.domain.edit.ControlNotices
import io.github.johnnycube.pock8s.domain.edit.EditNotice
import io.github.johnnycube.pock8s.domain.edit.EditNotices
import io.github.johnnycube.pock8s.domain.edit.ObjectDiff
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.DryRunReceipt
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwnership
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListKeys
import io.github.johnnycube.pock8s.domain.model.PreparedManifest
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PreviewWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress

/**
 * A field-manager conflict of one prepared manifest: the server refused its dry run or its apply with a 409 that names
 * [fields] other managers own. The view offers to leave them to their owners ([LeaveFieldsToOwners]) or to take them
 * over ([ForceManifest], T3). Only the domain makes one, from such an answer to exactly [manifest]'s request, so
 * `force` is asked only as its own step after a real conflict: the constructor is private, the factory internal.
 * [owned] are the fields other managers own, as the server named them.
 */
class ManifestConflict private constructor(val manifest: PreparedManifest, val owned: List<FieldManagerConflict>) {
    override fun toString(): String = "ManifestConflict(${manifest.ref.label}, ${owned.size} fields)"

    internal companion object {
        fun of(manifest: PreparedManifest, owned: List<FieldManagerConflict>): ManifestConflict = ManifestConflict(manifest, owned)
    }
}

/** What the dry run of one manifest object gave: the diff to confirm, or why there is none. */
sealed interface ManifestPreview {
    /**
     * The server accepted the dry run of exactly [request]: [diff] shows what it will store, with the server's
     * [warnings] (text from the cluster) above it, and the confirmation asks for [friction]. [receipt] goes into the
     * confirmation the sheet makes; the guard accepts it for this request, for ten minutes, until the app locks or goes
     * to the background. Only [PreviewManifest] and [ForceManifest] make one, so [ApplyManifest] sends exactly what was
     * previewed.
     */
    class Ready private constructor(
        val manifest: PreparedManifest,
        /** What the dry run sent and the apply sends: internal, because its body may hold a Secret's values. */
        internal val request: ActionRequest,
        val receipt: DryRunReceipt,
        val diff: ObjectDiff,
        val warnings: List<String>,
        val warningsTruncated: Boolean,
        val tier: RiskTier,
        val friction: Friction,
        /** Whether [diff] is the server's answer; false when the server sent no object back and it shows the manifest. */
        val fromServer: Boolean,
        /** The object as the dry run says the server will store it, masked: what the line diff draws. */
        val stored: FieldNode.Fields,
        /** What the object controls in the cluster, said above the review without more friction. */
        val control: ControlNotice?,
        /** The live object's notices: a controller that owns it, GitOps, `kubectl apply`. None for a new object. */
        val notices: List<EditNotice>,
        /** The fields this apply takes over: those of the conflict it was forced after. Empty unless [forced]. */
        val takesOver: List<FieldManagerConflict>,
    ) : ManifestPreview {
        /** Whether the apply takes over other managers' fields (`force`): only after a conflict, always T3. */
        val forced: Boolean get() = request.force

        override fun toString(): String =
            "Ready(${manifest.ref.label}, ${diff.entries.size} changes, $tier, $friction${if (forced) ", forced" else ""})"

        internal companion object {
            fun of(
                manifest: PreparedManifest,
                request: ActionRequest,
                receipt: DryRunReceipt,
                diff: ObjectDiff,
                warnings: List<String>,
                warningsTruncated: Boolean,
                tier: RiskTier,
                friction: Friction,
                fromServer: Boolean,
                stored: FieldNode.Fields,
                control: ControlNotice?,
                notices: List<EditNotice>,
                takesOver: List<FieldManagerConflict>,
            ): Ready = Ready(
                manifest, request, receipt, diff, warnings, warningsTruncated, tier, friction, fromServer, stored, control, notices,
                takesOver,
            )
        }
    }

    /** The dry run changes nothing the user can see: "Nothing to change". No apply is offered. */
    data object NoChange : ManifestPreview

    /** The cluster is read-only until a write window opens; the dry run needs it too. The text is untouched. */
    data object RequiresWriteWindow : ManifestPreview

    /** The object changed since the manifest was prepared: "The object changed since your preview", prepare again. */
    data object Stale : ManifestPreview

    /** The object did not exist when the manifest was prepared and does now: "The object exists now", prepare again. */
    data object ExistsNow : ManifestPreview

    /** Other managers own fields the manifest sets: leave them to their owners, force, or cancel. */
    class Conflict(val conflict: ManifestConflict) : ManifestPreview {
        override fun toString(): String = "Conflict($conflict)"
    }

    /** The server refused the object as invalid, with its reasons per field. */
    data class Invalid(val causes: List<InvalidCause>) : ManifestPreview

    /**
     * The server refused the dry run otherwise: strict validation, permissions, a namespace that does not exist (404), a
     * 409 that names no field ([ConflictReason.Unlisted], which offers no `force`). A [KubeFailure.Forbidden] of a `get`
     * comes from the channel's read of a new object: the screen says it needs `get` on the kind to check the object
     * is still new.
     */
    data class Refused(val failure: KubeFailure) : ManifestPreview

    /** The guard does not let the request proceed as it stands. */
    data class Rejected(val reason: String) : ManifestPreview

    /** "The preview did not finish. Nothing was changed. Try again." No answer, or the dry run never went out. */
    data class NotFinished(val result: WriteResult?) : ManifestPreview
}

/**
 * The dry run of one prepared manifest object and its diff: a server-side apply of exactly its body with the field
 * manager `pock8s`, strict field validation and no `force`, through [PreviewWrite], whose receipt binds those bytes. A
 * new object and an existing one are tiered alike; a field-manager conflict comes back as a [ManifestConflict], the
 * only way to [ForceManifest].
 */
@Inject
class PreviewManifest(private val preview: PreviewWrite, private val plan: PlanWrite) {
    suspend operator fun invoke(cluster: ClusterId, manifest: PreparedManifest): ManifestPreview =
        dryRunManifest(preview, plan, cluster, manifest)
}

/** The field manager of every write of the app, as the server names it in `managedFields`. */
internal const val FIELD_MANAGER = "pock8s"

/** Why a manifest prepared on another cluster is refused: its document was read, and its object read, on that one. */
internal const val OTHER_CLUSTER = "The manifest was prepared for another cluster; prepare it again here"

/** The dry run of [manifest] as [PreviewManifest] runs it: no `force`. */
internal suspend fun dryRunManifest(
    preview: PreviewWrite,
    plan: PlanWrite,
    cluster: ClusterId,
    manifest: PreparedManifest,
): ManifestPreview =
    dryRun(preview, plan, cluster, manifest, conflict = null)

/**
 * The dry run with `force` as [ForceManifest] runs it, after [conflict], whose fields it takes over. Only a
 * [ManifestConflict] asks for it, and only the domain makes one, from a real 409.
 */
internal suspend fun forcedDryRun(preview: PreviewWrite, plan: PlanWrite, cluster: ClusterId, conflict: ManifestConflict): ManifestPreview =
    dryRun(preview, plan, cluster, conflict.manifest, conflict)

/**
 * The request is the domain's: an apply of the one object, the prepared body as it is, no floor, `force` exactly when
 * there is a [conflict]; the guard tiers it (T3 with `force`).
 */
private suspend fun dryRun(
    preview: PreviewWrite,
    plan: PlanWrite,
    cluster: ClusterId,
    manifest: PreparedManifest,
    conflict: ManifestConflict?,
): ManifestPreview {
    // Prepared on another cluster: its object, its version and its default namespace are that cluster's.
    if (manifest.cluster != cluster) return ManifestPreview.Rejected(OTHER_CLUSTER)
    val ref = manifest.ref
    val force = conflict != null
    val request = ActionRequest.edit(
        ActionVerb.APPLY,
        ref.kind,
        ref.namespace,
        ref.name,
        manifest.body,
        minimumTier = RiskTier.T0_READ,
        force = force,
    )
    val (tier, friction) = when (val planned = plan(cluster, request)) {
        is WritePlan.Ready -> planned.tier to planned.friction
        is WritePlan.NeedsWriteWindow -> return ManifestPreview.RequiresWriteWindow
        is WritePlan.Refused -> return ManifestPreview.Rejected(planned.reason)
        is WritePlan.Failed -> return ManifestPreview.Refused(planned.failure)
    }
    val dryRun = preview.dryRun(cluster, request)
    val result = when (val progress = dryRun.progress) {
        is WriteProgress.Finished -> progress.result
        WriteProgress.RequiresWriteWindow -> return ManifestPreview.RequiresWriteWindow
        is WriteProgress.Rejected -> return ManifestPreview.Rejected(progress.reason)
        else -> return ManifestPreview.NotFinished(null)
    }
    val live = manifest.live
    return when (result) {
        is WriteResult.Accepted -> {
            val receipt = dryRun.receipt ?: return ManifestPreview.NotFinished(result)
            val answer = result.answer
            // The object was not there when the manifest was prepared, and other managers wrote it now: an apply would add
            // the manifest's fields to an object the user did not see. The channel names the answer's managers; its
            // content holds no `managedFields`.
            if (live == null && answer != null && writtenByOthers(answer)) return ManifestPreview.ExistsNow
            // Masked in the write channel already; again here, so a channel that slipped cannot show a Secret value.
            val stored = answer?.content?.let { SecretMasking.mask(it, SecretMasking.policyFor(ref.kind)) } ?: manifest.content
            val keys = ListKeys(manifest.listKeys.byList + live?.listKeys?.byList.orEmpty())
            val diff = ObjectDiff.ofApply(
                live?.content,
                manifest.content,
                stored,
                ref.kind,
                keys,
                live?.ownership ?: FieldOwnership.NONE,
                manifest.statusSubresource || live?.statusSubresource == true,
            ).let { diff ->
                // Without the server's object there is only the manifest, whose template lacks the defaults of the live one:
                // the difference says nothing about a rollout.
                if (answer == null) diff.copy(startsRollout = false) else diff
            }
            if (diff.isEmpty) return ManifestPreview.NoChange
            ManifestPreview.Ready.of(
                manifest, request, receipt, diff, answer?.warnings.orEmpty(), answer?.warningsTruncated == true, tier, friction,
                fromServer = answer != null,
                stored = stored,
                control = ControlNotices.of(ref.kind, existing = live != null),
                notices = live?.let(EditNotices::of).orEmpty(),
                takesOver = conflict?.owned.orEmpty(),
            )
        }
        is WriteResult.Failed -> failed(result.failure, manifest, force)
        else -> ManifestPreview.NotFinished(result)
    }
}

private fun failed(failure: KubeFailure, manifest: PreparedManifest, forced: Boolean): ManifestPreview = when (failure) {
    is KubeFailure.Conflict -> when (val reason = failure.reason) {
        ConflictReason.Stale -> ManifestPreview.Stale
        is ConflictReason.FieldManagers -> {
            val (owned) = reason
            when {
                // A new object has no owners: someone created it since it was prepared. Forcing would take fields of an
                // object the user never saw.
                manifest.isNew -> ManifestPreview.ExistsNow
                forced || owned.isEmpty() -> ManifestPreview.Refused(failure)
                else -> ManifestPreview.Conflict(ManifestConflict.of(manifest, owned))
            }
        }
        ConflictReason.Unlisted -> ManifestPreview.Refused(failure)
    }
    // The channel read the target before an apply without a version and found it.
    is KubeFailure.Changed -> if (manifest.isNew) ManifestPreview.ExistsNow else ManifestPreview.Stale
    is KubeFailure.Invalid -> ManifestPreview.Invalid(failure.causes)
    else -> ManifestPreview.Refused(failure)
}

/** Whether a manager other than `pock8s` wrote the object the server answered with. */
internal fun writtenByOthers(answer: WriteAnswer): Boolean = answer.managers.any { it.manager != FIELD_MANAGER }
