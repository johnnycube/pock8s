package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessIdentity
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.NonResourceRule
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule

/**
 * One test identity: who the server says it is and the rules review it gets in the namespaces it is bound in.
 * [clusterWide] says whether the same rules hold without a namespace (a ClusterRoleBinding) or not (a RoleBinding).
 */
data class AccessRole(val name: String, val subject: AccessSubject, val rules: AccessRules, val clusterWide: Boolean)

/**
 * The three roles every RBAC state is tested with (backlog M4-3), shaped like the answers of a real API server: the
 * rules every authenticated user has (the self-subject reviews, the discovery URLs) plus the role's own.
 *
 * - [clusterAdmin]: everything, everywhere.
 * - [namespaceViewer]: the built-in `view` ClusterRole bound in a namespace. Reads workloads and their logs, cannot
 *   read Secrets, nodes or custom resources, writes nothing.
 * - [narrow]: partial verbs. Reads pods and deployments and may scale a deployment, but may not restart, edit or
 *   delete it, read a log or list anything else; one ConfigMap is readable by name only.
 *
 * `LiveAccessTest` in `data-kube` creates the same three on a real cluster and compares with `kubectl auth can-i`.
 */
object AccessRoles {
    private val read = setOf("get", "list", "watch")

    private val everyone = listOf(
        ResourceRule(setOf("create"), setOf("authorization.k8s.io"), setOf("selfsubjectaccessreviews", "selfsubjectrulesreviews")),
        ResourceRule(setOf("create"), setOf("authentication.k8s.io"), setOf("selfsubjectreviews")),
    )

    private val discovery = listOf(
        NonResourceRule(
            setOf("get"),
            setOf("/api", "/api/*", "/apis", "/apis/*", "/healthz", "/livez", "/openapi", "/openapi/*", "/readyz"),
        ),
        NonResourceRule(setOf("get"), setOf("/version", "/version/")),
    )

    val clusterAdmin: AccessRole = AccessRole(
        name = "cluster-admin",
        subject = AccessSubject("system:admin", listOf("system:masters", "system:authenticated")),
        rules = AccessRules(
            rules = listOf(ResourceRule(setOf("*"), setOf("*"), setOf("*"))) + everyone,
            nonResourceRules = listOf(NonResourceRule(setOf("*"), setOf("*"))) + discovery,
        ),
        clusterWide = true,
    )

    val namespaceViewer: AccessRole = AccessRole(
        name = "viewer",
        subject = serviceAccount("shop", "viewer"),
        rules = AccessRules(
            rules = everyone + listOf(
                ResourceRule(
                    read,
                    setOf(""),
                    setOf(
                        "configmaps", "endpoints", "events", "limitranges", "namespaces", "namespaces/status", "persistentvolumeclaims",
                        "persistentvolumeclaims/status", "pods", "pods/log", "pods/status", "replicationcontrollers",
                        "replicationcontrollers/scale", "resourcequotas", "serviceaccounts", "services", "services/status",
                    ),
                ),
                ResourceRule(
                    read,
                    setOf("apps"),
                    setOf(
                        "controllerrevisions", "daemonsets", "daemonsets/status", "deployments", "deployments/scale",
                        "deployments/status", "replicasets", "replicasets/scale", "replicasets/status", "statefulsets",
                        "statefulsets/scale", "statefulsets/status",
                    ),
                ),
                ResourceRule(read, setOf("autoscaling"), setOf("horizontalpodautoscalers", "horizontalpodautoscalers/status")),
                ResourceRule(read, setOf("batch"), setOf("cronjobs", "cronjobs/status", "jobs", "jobs/status")),
                ResourceRule(read, setOf("discovery.k8s.io"), setOf("endpointslices")),
                ResourceRule(read, setOf("events.k8s.io"), setOf("events")),
                ResourceRule(read, setOf("networking.k8s.io"), setOf("ingresses", "ingresses/status", "networkpolicies")),
                ResourceRule(read, setOf("policy"), setOf("poddisruptionbudgets", "poddisruptionbudgets/status")),
            ),
            nonResourceRules = discovery,
        ),
        clusterWide = false,
    )

    val narrow: AccessRole = AccessRole(
        name = "narrow",
        subject = serviceAccount("shop", "scaler"),
        rules = AccessRules(
            rules = everyone + listOf(
                ResourceRule(read, setOf(""), setOf("pods")),
                ResourceRule(read, setOf("apps"), setOf("deployments")),
                ResourceRule(setOf("get", "patch"), setOf("apps"), setOf("deployments/scale")),
                ResourceRule(setOf("get"), setOf(""), setOf("configmaps"), resourceNames = setOf("app-config")),
            ),
            nonResourceRules = discovery,
        ),
        clusterWide = false,
    )

    val all: List<AccessRole> = listOf(clusterAdmin, namespaceViewer, narrow)

    private fun serviceAccount(namespace: String, name: String) = AccessSubject(
        "system:serviceaccount:$namespace:$name",
        listOf("system:serviceaccounts", "system:serviceaccounts:$namespace", "system:authenticated"),
    )
}

/**
 * Makes the session answer as [role] in [namespaces]: the rules review there, the subject, and the precise reviews,
 * which follow the same rules inside those namespaces and, without a namespace, only for a cluster-wide role.
 */
fun FakeClusterSession.actAs(role: AccessRole, vararg namespaces: String) {
    access.identity = AccessIdentity("user:${role.subject.username}")
    access.subject = role.subject
    namespaces.forEach { access.rules[it] = role.rules }
    val decide = { namespace: String?, query: AccessQuery ->
        when {
            namespace == null -> role.clusterWide
            namespace in namespaces -> role.rules.check(query, namespace) is AccessAnswer.Allowed
            else -> role.clusterWide
        }
    }
    access.decide = decide
    // The lists Home reads are refused by the same rules, as an API server refuses them.
    summary.decide = decide
}
