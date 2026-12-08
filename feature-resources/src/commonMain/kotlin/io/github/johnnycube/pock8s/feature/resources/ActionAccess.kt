package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery

/**
 * Answers one permission question for the list's cluster. `ResourceListUseCases` binds it to `CheckAccess`, which
 * asks the permission cache of the cluster's session; a function type keeps the ViewModel free of the cluster id
 * plumbing and lets a test answer without a session. The questions come from the domain's one table
 * (`OfferedActions`, `ActionPermissions`), so the sheet, the detail and the palette disable an action for the same
 * reason.
 */
fun interface ActionAccess {
    suspend fun check(namespace: String?, query: AccessQuery): AccessAnswer

    companion object {
        /** No RBAC information: nothing is disabled for a missing permission, the server decides. */
        val Unknown: ActionAccess = ActionAccess { _, _ -> AccessAnswer.Unknown }
    }
}
