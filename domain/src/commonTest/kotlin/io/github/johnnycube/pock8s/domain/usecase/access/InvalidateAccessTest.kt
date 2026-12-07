package io.github.johnnycube.pock8s.domain.usecase.access

import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InvalidateAccessTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id

    @Test
    fun theNextQuestionAsksTheServerAgain() = runTest {
        val session = sessions.session(cluster)
        session.actAs(AccessRoles.namespaceViewer, "shop")
        val check = CheckAccess(sessions)
        check(cluster, "shop", ActionPermissions.LOGS)
        InvalidateAccess(sessions)(cluster, "shop")
        check(cluster, "shop", ActionPermissions.LOGS)
        assertEquals(2, session.access.rulesCalls)
    }

    @Test
    fun aClusterWithoutALiveSessionHasNothingToForget() = runTest {
        InvalidateAccess(sessions)(cluster, "shop")
        assertTrue(sessions.opened.isEmpty())
    }
}
