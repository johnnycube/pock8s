package io.github.johnnycube.pock8s.domain.rbac

import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.descriptor.DeclaredCall
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ResourceType

/**
 * The permission each action needs, as the API call it ends in. One table for the action sheet, the detail and the
 * palette, so an action is disabled for the same reason wherever it is offered.
 *
 * The verbs follow what the app sends: a restart, a suspend and an edit are patches of the object, a scale patches
 * the `scale` subresource, logs, exec and port-forward are subresources of pods whatever the object on screen is
 * (a workload's log is the log of its pods).
 *
 * A question about an object carries its name, because RBAC grants by `resourceNames` too: `delete configmaps` may be
 * denied while `delete configmaps/app-config` is allowed. Where the action reaches pods that are not known here (the
 * log of a workload, the evictions of a drain) the query says so ([AccessQuery.anyName]) and a grant by name answers
 * unknown instead of denied.
 *
 * Verified against a server: list, get, logs, the patches, deletes and creates of the standard actions (M4-2; a run
 * now creates a Job from a CronJob, so it asks for `create jobs`), and exec ([shell]) and port-forward ([forwarding]),
 * both verbs each, as kube-kmp measured them. To verify when its action is built: DRAIN with its backlog step (it also
 * patches the node to cordon it).
 */
object ActionPermissions {
    /**
     * [type] is the kind of the object the action is offered on and [name] that object's name; without a name the
     * question is about the kind as a whole, which a grant by `resourceNames` never covers. [subresource] is the one a
     * declared patch writes (`status`), asked as `patch <plural>/status`, which a grant of `patch <plural>` does not
     * cover (0.5 design, section 5); the other verbs ask their own subresource, whatever is passed.
     */
    fun of(verb: ActionVerb, type: ResourceType, name: String? = null, subresource: String? = null): AccessQuery {
        fun onObject(query: AccessQuery) = name?.let(query::named) ?: query

        // The pod itself when the action is offered on one, else pods this object leads to and nobody has listed yet.
        fun onPods(podVerb: String, subresource: String) = when {
            type.groupKind == GroupKind.POD && name != null -> AccessQuery(podVerb, GroupKind.CORE_GROUP, "pods", subresource, name)
            else -> AccessQuery(podVerb, GroupKind.CORE_GROUP, "pods", subresource, anyName = true)
        }
        return when (verb) {
            ActionVerb.LIST -> AccessQuery("list", type.group, type.plural)
            ActionVerb.GET -> onObject(AccessQuery("get", type.group, type.plural))
            ActionVerb.EVENTS -> AccessQuery("list", GroupKind.CORE_GROUP, "events")
            ActionVerb.LOGS -> onPods("get", "log")
            // The newer of the two verbs a shell needs; [shell] asks both.
            ActionVerb.EXEC -> onPods("create", "exec")
            // The newer of the two verbs a forward needs; [forwarding] asks both.
            ActionVerb.PORT_FORWARD -> onPods("create", PORT_FORWARD_SUBRESOURCE)
            ActionVerb.DRAIN -> AccessQuery("create", GroupKind.CORE_GROUP, "pods", subresource = "eviction", anyName = true)
            ActionVerb.SCALE -> onObject(AccessQuery("patch", type.group, type.plural, subresource = "scale"))
            ActionVerb.RESTART,
            ActionVerb.PAUSE_ROLLOUT,
            ActionVerb.RESUME_ROLLOUT,
            ActionVerb.UNDO_ROLLOUT,
            ActionVerb.LABEL,
            ActionVerb.ANNOTATE,
            ActionVerb.CORDON,
            ActionVerb.UNCORDON,
            ActionVerb.SUSPEND,
            ActionVerb.RESUME,
            ActionVerb.RECONCILE,
            ActionVerb.APPLY,
            -> onObject(AccessQuery("patch", type.group, type.plural))
            ActionVerb.PATCH -> onObject(AccessQuery("patch", type.group, type.plural, subresource = subresource))
            ActionVerb.UPDATE -> onObject(AccessQuery("update", type.group, type.plural))
            ActionVerb.CREATE -> AccessQuery("create", type.group, type.plural)
            // The Job lands in the CronJob's namespace under a name made up at send time: create on the kind, not a name.
            ActionVerb.RUN_NOW -> AccessQuery("create", GroupKind.JOB.group, "jobs")
            ActionVerb.DELETE -> onObject(AccessQuery("delete", type.group, type.plural))
        }
    }

    /**
     * The permission a descriptor action's one call needs, asked as it is sent (0.5 design, section 5): [target] is the
     * type discovery serves for the call's target kind, so a create asks `create` on the created kind's plural, not on the
     * kind of the object the action is offered on; a patch asks its subresource (`patch <plural>/status`), a scale
     * `patch <plural>/scale`, each by the object's name. A create asks without a name: RBAC's `resourceNames` never limits
     * a create. The question comes with the namespace it is asked in, the call's ([CallPreview.namespace]), and none for a
     * cluster-scoped kind, so no screen asks a namespaced question about a cluster-wide create (0.5 A4a review). [target]
     * must be the call's target kind.
     */
    fun of(call: CallPreview, target: ResourceType): CallPermission {
        require(call.target == target.groupKind) { "The type of ${call.target} is needed, not of ${target.groupKind}" }
        val query = when (call.verb) {
            ActionVerb.CREATE -> AccessQuery("create", target.group, target.plural)
            else -> of(call.verb, target, call.name, call.subresource)
        }
        return CallPermission(query, if (target.namespaced) call.namespace else null)
    }

    /**
     * The permission [call], as an action declares it, needs on [obj] before anything is rendered (0.5 step A4b): what
     * [of] asks of the rendered call, since a vetted call patches, scales or deletes exactly [obj], or creates in its
     * namespace (in none for a kind the descriptor declares cluster-scoped). The detail offers a pack's action only when
     * this is allowed. Null when [kinds] does not serve the call's target, so there is nothing to ask and nothing to offer.
     */
    fun declared(call: DeclaredCall, obj: ObjectRef, kinds: KindCatalog): CallPermission? {
        val target = kinds.find(call.target) ?: return null
        if (call.verb == ActionVerb.CREATE) {
            val namespace = if (target.namespaced && !call.clusterScoped) obj.namespace else null
            return CallPermission(AccessQuery("create", target.group, target.plural), namespace)
        }
        return CallPermission(of(call.verb, target, obj.name, call.subresource), if (target.namespaced) obj.namespace else null)
    }

    /**
     * A shell in [pod]. Over WebSocket the API server authorizes the upgrade as `get` on `pods/exec`, and from 1.35 asks
     * for `create` as well (measured by kube-kmp on 1.34 and 1.37), so both are needed; `get` first, because every
     * server asks for it.
     */
    fun shell(pod: ObjectRef): List<AccessQuery> = listOf(
        AccessQuery("get", GroupKind.CORE_GROUP, "pods", EXEC_SUBRESOURCE, pod.name),
        AccessQuery("create", GroupKind.CORE_GROUP, "pods", EXEC_SUBRESOURCE, pod.name),
    )

    /**
     * A port-forward to [pod]. Over WebSocket the API server authorizes it as `get` on `pods/portforward`, and from 1.35
     * as `create` as well; kube-kmp measured both refused alone on 1.37. `get` first, because every server asks for it.
     */
    fun forwarding(pod: ObjectRef): List<AccessQuery> = listOf(
        AccessQuery("get", GroupKind.CORE_GROUP, "pods", PORT_FORWARD_SUBRESOURCE, pod.name),
        AccessQuery("create", GroupKind.CORE_GROUP, "pods", PORT_FORWARD_SUBRESOURCE, pod.name),
    )

    /** The log of [ref]: of that pod by name, or of the pods of a workload, whose names are not known here. */
    fun logs(ref: ObjectRef): AccessQuery = if (ref.kind == GroupKind.POD) LOGS.named(ref.name) else LOGS_OF_SOME_PODS

    /**
     * The permission a log read needs, without a pod: `kubectl auth can-i get pods --subresource=log`. This is what a
     * 403 of the log endpoint is reported as; to ask ahead of time, use [logs].
     */
    val LOGS: AccessQuery = AccessQuery("get", GroupKind.CORE_GROUP, "pods", subresource = "log")

    private const val EXEC_SUBRESOURCE = "exec"
    private const val PORT_FORWARD_SUBRESOURCE = "portforward"

    private val LOGS_OF_SOME_PODS = AccessQuery("get", GroupKind.CORE_GROUP, "pods", subresource = "log", anyName = true)
}

/** The permission a descriptor's call needs: [query], asked in [namespace] (null for a cluster-scoped kind). */
data class CallPermission(val query: AccessQuery, val namespace: String?)
