package io.github.johnnycube.pock8s.domain.usecase.manifest

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PreviewWrite

/**
 * "Take them over" after a field-manager conflict (M4-8 design 5.4): a new dry run of the same body
 * with `force=true`, which the guard makes T3, so the review names each field it takes and from whom, and the name is
 * typed. The only use case that builds a forced apply, and it takes nothing but a [ManifestConflict], which only the
 * domain makes from a real 409: no screen can ask for `force` on a first preview. The receipt of its dry run binds
 * `force`.
 */
@Inject
class ForceManifest private constructor(private val preview: PreviewWrite, private val plan: PlanWrite) {
    suspend operator fun invoke(cluster: ClusterId, conflict: ManifestConflict): ManifestPreview =
        forcedDryRun(preview, plan, cluster, conflict)

    companion object {
        /** For `domain-testing`'s `TestWriteAuthority` only; the app's graph builds the one instance. */
        @SecondWriteAuthority
        fun forTests(preview: PreviewWrite, plan: PlanWrite): ForceManifest = ForceManifest(preview, plan)
    }
}
