package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.model.GroupKind

/**
 * Update and apply requests (M4-1) for the write channel's tests, in any shape: only the edit use cases build one in main
 * code, and they alone set `force`, so a test that shows the channel refuses `force` on an update, or sends it only on an
 * apply, builds its request here, behind the test fixtures' marker.
 */
@WriteAuthorityFixture
object EditRequests {
    fun request(
        verb: ActionVerb,
        kind: GroupKind,
        namespace: String?,
        name: String,
        body: String,
        force: Boolean = false,
        subresource: String? = null,
        patchType: PatchType? = null,
        names: List<String> = listOf(name),
    ): ActionRequest = ActionRequest.forTests(verb, kind, namespace, names, subresource, patchType, body, force = force)
}
