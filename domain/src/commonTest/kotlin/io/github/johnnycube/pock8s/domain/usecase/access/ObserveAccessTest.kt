package io.github.johnnycube.pock8s.domain.usecase.access

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObserveAccessTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val observe = ObserveAccess(sessions)

    @Test
    fun listsTheRulesOfTheNamespaceAsKubectlDoes() = runTest {
        sessions.session(cluster).actAs(AccessRoles.narrow, "shop")
        observe(cluster, "shop").test {
            assertEquals(AccessReviewState.Loading, awaitItem())
            val ready = assertIs<AccessReviewState.Ready>(awaitItem())
            assertEquals("shop", ready.namespace)
            assertEquals(AccessRoles.narrow.subject, ready.subject)
            assertEquals(
                listOf(
                    "selfsubjectreviews.authentication.k8s.io create",
                    "selfsubjectaccessreviews.authorization.k8s.io create",
                    "selfsubjectrulesreviews.authorization.k8s.io create",
                    "pods get list watch",
                    "deployments.apps get list watch",
                    "deployments.apps/scale get patch",
                ),
                ready.rows.filterNot { it.isNonResource || it.resourceName != null }.map { "${it.resource} ${it.verbs.joinToString(" ")}" },
            )
            assertEquals("app-config", ready.rows.single { it.resource == "configmaps" }.resourceName)
            assertEquals(false, ready.incomplete)
        }
    }

    @Test
    fun anIncompleteReviewSaysSoWithTheServersReason() = runTest {
        val session = sessions.session(cluster)
        val reason = "webhook authorizer does not support user rule resolution"
        session.access.rules["shop"] = AccessRoles.narrow.rules.copy(incomplete = true, evaluationError = reason)
        observe(cluster, "shop").test {
            awaitItem()
            val ready = assertIs<AccessReviewState.Ready>(awaitItem())
            assertTrue(ready.incomplete)
            assertEquals(reason, ready.evaluationError)
            assertNull(ready.subject)
        }
    }

    @Test
    fun aFailedReviewIsAFailureAndARefreshAsksAgain() = runTest {
        val session = sessions.session(cluster)
        session.access.failure = KubeFailureException(KubeFailure.Timeout)
        observe(cluster, "shop").test {
            assertEquals(AccessReviewState.Loading, awaitItem())
            assertEquals(AccessReviewState.Failed(KubeFailure.Timeout), awaitItem())
            session.access.failure = null
            session.actAs(AccessRoles.clusterAdmin, "shop")
            InvalidateAccess(sessions)(cluster, "shop")
            assertEquals(AccessReviewState.Loading, awaitItem())
            assertEquals("*.*", assertIs<AccessReviewState.Ready>(awaitItem()).rows.first().resource)
        }
    }

    @Test
    fun aClusterThatCannotOpenShowsWhy() = runTest {
        sessions.failures[cluster] = KubeFailure.Timeout
        observe(cluster, "shop").test { assertEquals(AccessReviewState.Failed(KubeFailure.Timeout), awaitItem()) }
    }
}
