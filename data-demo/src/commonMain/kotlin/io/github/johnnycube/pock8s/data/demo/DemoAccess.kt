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
 * show: reading its kinds and logs, changing Deployments and their scale, deleting pods, and a shell in a pod.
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
                rule(setOf("get"), "", "pods/log"),
                rule(setOf("get", "create"), "", "pods/exec"),
                rule(setOf("delete"), "", "pods"),
                rule(setOf("patch"), "apps", "deployments"),
                rule(setOf("get", "patch"), "apps", "deployments/scale"),
            ),
            nonResourceRules = listOf(
                NonResourceRule(setOf("get"), setOf("/api", "/api/*", "/apis", "/apis/*", "/healthz", "/livez", "/readyz", "/version")),
            ),
        )

        private fun rule(verbs: Set<String>, group: String, vararg resources: String) = ResourceRule(verbs, setOf(group), resources.toSet())
    }
}
