package io.github.johnnycube.pock8s.domain.usecase.edit

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.usecase.write.EditFacts
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.Flow

/**
 * Saves a previewed edit (M4-1 design 3.8, 3.12): exactly the request of [EditPreview.Ready] through [WriteGate], with the
 * user's [Confirmation], which carries the preview's receipt. The guard confirms it only on that receipt, so the diff the
 * user accepted is the diff of the bytes that go out; a lock, an edit of the text or ten minutes since need a new dry
 * run. A conflict, an unknown outcome or a lapse is never sent again by itself.
 */
@Inject
class ApplyEdit(private val gate: WriteGate) {
    operator fun invoke(cluster: ClusterId, preview: EditPreview.Ready, confirmation: Confirmation): Flow<WriteProgress> =
        gate.sendEdit(cluster, preview.request, confirmation, EditFacts(preview.diff.entries.size, preview.base.resourceVersion))
}
