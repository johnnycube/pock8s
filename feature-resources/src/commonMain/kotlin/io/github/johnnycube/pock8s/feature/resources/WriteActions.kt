package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions

/**
 * Answers one permission question for the list's cluster. `ResourceListUseCases` binds it to `CheckAccess`, which
 * asks the permission cache of the cluster's session; a function type keeps the ViewModel free of the cluster id
 * plumbing and lets a test answer without a session.
 */
fun interface ActionAccess {
    suspend fun check(namespace: String?, query: AccessQuery): AccessAnswer

    companion object {
        /** No RBAC information: nothing is disabled for a missing permission, the server decides. */
        val Unknown: ActionAccess = ActionAccess { _, _ -> AccessAnswer.Unknown }
    }
}

/**
 * The write actions a kind offers, with the permission each needs from the one table in the domain
 * (`ActionPermissions`), so the sheet, the detail and the palette disable an action for the same reason. Until 0.3
 * they are listed disabled, so users see what exists and, once RBAC answered, what they would lack. Delete comes
 * last, as the spec's sheet order demands.
 */
internal object WriteActions {
    private val restartable = setOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)

    /** [name] is the object the actions are offered on. */
    fun of(type: ResourceType, name: String): List<Pair<WriteVerb, AccessQuery>> = buildList {
        if (type.groupKind in restartable) add(WriteVerb.RESTART to ActionPermissions.of(ActionVerb.RESTART, type, name))
        if (type.hasScale) add(WriteVerb.SCALE to ActionPermissions.of(ActionVerb.SCALE, type, name))
        add(WriteVerb.EDIT to ActionPermissions.of(ActionVerb.PATCH, type, name))
        add(WriteVerb.DELETE to ActionPermissions.of(ActionVerb.DELETE, type, name))
    }
}
