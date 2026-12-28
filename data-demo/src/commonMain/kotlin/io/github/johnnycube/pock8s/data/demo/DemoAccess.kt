package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessIdentity
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessReviewPort
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.NonResourceRule
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule

/**
 * What the demo's account may do, the same in every namespace. The app greys out by itself whatever is not in here, with the
 * permission that is missing, so the demo explains its own limits as a real cluster would. It grants exactly what the demo can
 * show: reading its kinds, their usage and logs, changing Deployments and their scale, deleting pods, renewing certificates, and a
 * shell in a pod or a port-forward to it. Of the Secrets it may list the names and read those of the demo's Helm releases, as Helm
 * needs it, and no other.
 */
internal class DemoAccess(private val isClosed: () -> Boolean) : AccessReviewPort {
    override suspend fun identity(): AccessIdentity = AccessIdentity(SUBJECT.username)

    override suspend fun subject(): AccessSubject = SUBJECT

    override suspend fun rules(namespace: String): AccessRules = open { RULES }

    override suspend fun canI(namespace: String?, query: AccessQuery): Boolean =
        open { RULES.check(query, namespace) == AccessAnswer.Allowed }

    private fun <T> open(answer: () -> T): T = if (isClosed()) throw KubeFailureException(KubeFailure.SessionClosed) else answer()

    companion object {
        val SUBJECT = AccessSubject("demo-user", listOf("system:authenticated"))

        private val read = setOf("get", "list", "watch")

        val RULES = AccessRules(
            rules = listOf(
                rule(setOf("create"), "authorization.k8s.io", "selfsubjectaccessreviews", "selfsubjectrulesreviews"),
                rule(setOf("create"), "authentication.k8s.io", "selfsubjectreviews"),
                rule(read, "", "configmaps", "events", "namespaces", "nodes", "pods", "services"),
                rule(read, "apps", "deployments", "replicasets"),
                rule(read, "cert-manager.io", "certificaterequests", "certificates", "clusterissuers", "issuers"),
                rule(setOf("get", "list"), "metrics.k8s.io", "nodes", "pods"),
                rule(setOf("list"), "", "secrets"),
                ResourceRule(setOf("get"), setOf(""), setOf("secrets"), DemoHelm.SECRETS),
                rule(setOf("get"), "", "pods/log"),
                rule(setOf("get", "create"), "", "pods/exec"),
                rule(setOf("get", "create"), "", "pods/portforward"),
                rule(setOf("delete"), "", "pods"),
                rule(setOf("patch"), "apps", "deployments"),
                rule(setOf("get", "patch"), "apps", "deployments/scale"),
                rule(setOf("patch"), "cert-manager.io", "certificates/status"),
            ),
            nonResourceRules = listOf(
                NonResourceRule(setOf("get"), setOf("/api", "/api/*", "/apis", "/apis/*", "/healthz", "/livez", "/readyz", "/version")),
            ),
        )

        private fun rule(verbs: Set<String>, group: String, vararg resources: String) = ResourceRule(verbs, setOf(group), resources.toSet())
    }
}
