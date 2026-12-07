package io.github.johnnycube.pock8s.domain.usecase.browse

import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.palette.PaletteVerb
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CheckPaletteVerbTest {
    private val lab = Fixtures.cluster()
    private val sessions = FakeClusterSessions()
    private val check = CheckPaletteVerb(CheckAccess(sessions))
    private val resolve = ResolvePaletteCommand(ActionGuard(WriteWindow(TestTime()), FakeSha256))
    private val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
    private val deployment = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")

    private fun context(selection: ObjectRef? = pod) = PaletteContext(
        browse = BrowseContext(lab, NamespaceScope.Named("shop"), GroupKind.POD),
        catalog = Fixtures.catalog,
        clusters = listOf(lab),
        selection = selection,
    )

    private fun actAs(role: AccessRole) = sessions.session(lab.id).actAs(role, "shop")

    /** Acceptance M4-3 for the palette verb: of the three roles only the narrow one may not read logs. */
    @Test
    fun logsAreNamedAsDeniedForTheRoleWithoutThem() = runTest {
        val missing = MissingPermission(ActionPermissions.logs(pod), "shop", AccessRoles.narrow.subject)
        val roles = listOf(AccessRoles.clusterAdmin to false, AccessRoles.namespaceViewer to false, AccessRoles.narrow to true)
        for ((role, denied) in roles) {
            actAs(role)
            sessions.session(lab.id).accessCache.invalidateAll()
            val checked = check("logs", context())
            val expected = if (denied) {
                PaletteResolution.Denied(PaletteVerb.LOGS, missing)
            } else {
                PaletteResolution.Navigate(NavTarget.Logs(lab.id, LogTarget.Pod(pod)))
            }
            assertEquals(expected, resolve("logs", checked), role.name)
        }
    }

    @Test
    fun aWorkloadsLogNeedsThePodsLogToo() = runTest {
        actAs(AccessRoles.narrow)
        val missing = MissingPermission(ActionPermissions.logs(deployment), "shop", AccessRoles.narrow.subject)
        assertEquals(mapOf(PaletteVerb.LOGS to missing), check(":log", context(deployment)).denied)
    }

    /** A log granted for one pod by `resourceNames` runs there, is missing on another pod and unknown on a workload. */
    @Test
    fun aLogGrantedByNameRunsOnThatPod() = runTest {
        val session = sessions.session(lab.id)
        session.access.rules["shop"] = AccessRules(
            listOf(ResourceRule(setOf("get"), setOf(""), setOf("pods/log"), resourceNames = setOf("api-1"))),
        )
        assertEquals(emptyMap(), check("logs", context(pod)).denied)
        val other = ObjectRef(GroupKind.POD, "shop", "web-1")
        val missing = MissingPermission(ActionPermissions.logs(other), "shop")
        assertEquals(mapOf(PaletteVerb.LOGS to missing), check("logs", context(other)).denied)
        assertEquals(emptyMap(), check("logs", context(deployment)).denied, "the pods of the workload are not known: unknown")
        assertTrue(session.access.preciseCalls.isEmpty(), "and no review without a name is asked, it would say no")
    }

    @Test
    fun everyVerbWithAnActionIsCheckedThroughTheSameTable() = runTest {
        actAs(AccessRoles.narrow)
        val restart = ActionPermissions.of(PaletteVerb.RESTART.actionVerb!!, Fixtures.deployments, deployment.name)
        // The narrow role scales deployments but may not patch them.
        assertEquals(emptyMap(), check("scale 3", context(deployment)).denied)
        val missing = MissingPermission(restart, "shop", AccessRoles.narrow.subject)
        assertEquals(mapOf(PaletteVerb.RESTART to missing), check("restart", context(deployment)).denied)
    }

    @Test
    fun whatIsNotAVerbOnAnObjectAsksNothing() = runTest {
        actAs(AccessRoles.narrow)
        val session = sessions.session(lab.id)
        for (line in listOf("po", "yaml", "", "ns shop", "access")) {
            val context = context()
            assertSame(context, check(line, context), line)
        }
        val unselected = context(selection = null)
        assertSame(unselected, check("logs", unselected))
        assertEquals(0, session.access.rulesCalls)
    }

    @Test
    fun unknownIsNotDenied() = runTest {
        // No rules for the namespace: the review fails and the server stays the authority.
        val context = context()
        assertSame(context, check("logs", context))
    }
}
