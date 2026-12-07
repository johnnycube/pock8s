package io.github.johnnycube.pock8s.domain.usecase.access

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CheckAccessTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val check = CheckAccess(sessions)
    private val listPods = AccessQuery("list", "", "pods")

    @Test
    fun asksTheCacheOfTheClustersSession() = runTest {
        sessions.session(cluster).access.rules["shop"] = AccessRules(listOf(ResourceRule(setOf("list"), setOf(""), setOf("pods"))))
        assertEquals(AccessAnswer.Allowed, check(cluster, "shop", listPods))
        assertTrue(check(cluster, "shop", AccessQuery("delete", "", "pods")) is AccessAnswer.Denied)
        assertEquals(1, sessions.session(cluster).access.rulesCalls)
    }

    @Test
    fun aClusterThatCannotOpenIsUnknownNotDenied() = runTest {
        sessions.failures[cluster] = KubeFailure.VaultLocked
        assertEquals(AccessAnswer.Unknown, check(cluster, "shop", listPods))
    }

    @Test
    fun logsAreDeniedAheadOfTimeForTheNarrowRoleOnly() = runTest {
        val roles = listOf(AccessRoles.clusterAdmin to true, AccessRoles.namespaceViewer to true, AccessRoles.narrow to false)
        for ((role, allowed) in roles) {
            val id = Fixtures.cluster(id = role.name).id
            sessions.session(id).actAs(role, "shop")
            val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
            val answer = check(id, "shop", ActionPermissions.logs(pod))
            assertEquals(allowed, answer is AccessAnswer.Allowed, role.name)
            if (!allowed) {
                val missing = assertIs<AccessAnswer.Denied>(answer).missing
                // The denial says whom it was made to: the command is for an admin, who asks for that subject.
                assertEquals(MissingPermission(ActionPermissions.LOGS.named("api-1"), "shop", role.subject), missing)
                assertEquals(
                    "kubectl auth can-i get pods/api-1 --subresource=log -n shop --as=system:serviceaccount:shop:scaler",
                    missing.kubectl(),
                )
            }
        }
    }

    @Test
    fun aQuestionAcrossAllNamespacesIsOnePreciseReview() = runTest {
        val session = sessions.session(cluster)
        session.actAs(AccessRoles.namespaceViewer, "shop")
        assertTrue(check(cluster, null, listPods) is AccessAnswer.Denied)
        assertTrue(check(cluster, null, listPods) is AccessAnswer.Denied)
        assertEquals(listOf<Pair<String?, AccessQuery>>(null to listPods), session.access.preciseCalls)
    }
}
