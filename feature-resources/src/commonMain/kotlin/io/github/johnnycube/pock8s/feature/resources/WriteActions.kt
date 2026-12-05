package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery

/**
 * Answers one permission question for the current cluster. The app binds it to the cluster graph's `CheckAccess`;
 * a function type keeps the ViewModel free of the cluster graph, which is created per live session.
 */
fun interface ActionAccess {
    suspend fun check(namespace: String?, query: AccessQuery): AccessAnswer

    companion object {
        /** No RBAC information: actions show only why they are disabled in this release. */
        val Unknown: ActionAccess = ActionAccess { _, _ -> AccessAnswer.Unknown }
    }
}

/**
 * The write actions a kind offers, with the API call each needs. v0.1 lists them disabled so users see what exists
 * and, once RBAC answered, what they would lack. Delete comes last, as the spec's sheet order demands.
 */
internal object WriteActions {
    private val restartable = setOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)

    fun of(type: ResourceType): List<Pair<WriteVerb, AccessQuery>> = buildList {
        if (type.groupKind in restartable) add(WriteVerb.RESTART to AccessQuery("patch", type.group, type.plural))
        if (type.hasScale) add(WriteVerb.SCALE to AccessQuery("patch", type.group, type.plural, subresource = "scale"))
        add(WriteVerb.EDIT to AccessQuery("patch", type.group, type.plural))
        add(WriteVerb.DELETE to AccessQuery("delete", type.group, type.plural))
    }
}
