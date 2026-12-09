package io.github.johnnycube.pock8s.domain.rbac

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ActionPermissionsTest {
    private val deployments = Fixtures.deployments

    @Test
    fun anActionNeedsTheApiCallItEndsIn() {
        fun of(verb: ActionVerb) = ActionPermissions.of(verb, deployments)
        assertEquals(AccessQuery("patch", "apps", "deployments"), of(ActionVerb.RESTART))
        assertEquals(AccessQuery("patch", "apps", "deployments", "scale"), of(ActionVerb.SCALE))
        assertEquals(AccessQuery("delete", "apps", "deployments"), of(ActionVerb.DELETE))
        // A workload's log is the log of its pods, whose names nobody knows here.
        assertEquals(AccessQuery("get", "", "pods", "log", anyName = true), of(ActionVerb.LOGS))
        assertEquals(AccessQuery("create", "", "pods", "exec", anyName = true), of(ActionVerb.EXEC))
    }

    /** RBAC grants by `resourceNames` too, so a question about an object carries its name. */
    @Test
    fun anActionOnAnObjectAsksAboutThatObject() {
        fun of(verb: ActionVerb) = ActionPermissions.of(verb, deployments, "api")
        assertEquals(AccessQuery("patch", "apps", "deployments", name = "api"), of(ActionVerb.RESTART))
        assertEquals(AccessQuery("patch", "apps", "deployments", "scale", "api"), of(ActionVerb.SCALE))
        assertEquals(AccessQuery("delete", "apps", "deployments", name = "api"), of(ActionVerb.DELETE))
        assertEquals(AccessQuery("get", "apps", "deployments", name = "api"), of(ActionVerb.GET))
        // A list and a create have no object, whatever name is at hand.
        assertEquals(AccessQuery("list", "apps", "deployments"), of(ActionVerb.LIST))
        assertEquals(AccessQuery("create", "apps", "deployments"), of(ActionVerb.CREATE))
        // The log of a pod is that pod's; of a deployment, its pods'.
        assertEquals(AccessQuery("get", "", "pods", "log", "db-0"), ActionPermissions.of(ActionVerb.LOGS, Fixtures.pods, "db-0"))
        assertEquals(AccessQuery("get", "", "pods", "log", "db-0"), ActionPermissions.logs(ObjectRef(GroupKind.POD, "shop", "db-0")))
        assertEquals(of(ActionVerb.LOGS), ActionPermissions.logs(ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")))
    }

    /** Seen on k3s v1.37: `can-i delete configmaps` no, `can-i delete configmaps/app-config` yes. */
    @Test
    fun aGrantByNameReachesTheActionsOfThatObjectOnly() {
        val configMaps = Fixtures.pods.copy(gvk = Fixtures.gvk("", "v1", "ConfigMap"), plural = "configmaps")
        val rules = AccessRules(
            listOf(
                ResourceRule(setOf("get", "delete", "patch"), setOf(""), setOf("configmaps"), resourceNames = setOf("app-config")),
                ResourceRule(setOf("get"), setOf(""), setOf("pods/log"), resourceNames = setOf("db-0")),
            ),
        )
        fun allowed(verb: ActionVerb, type: ResourceType, name: String?) = rules.check(ActionPermissions.of(verb, type, name), "shop")
        assertEquals(AccessAnswer.Allowed, allowed(ActionVerb.DELETE, configMaps, "app-config"))
        assertEquals(AccessAnswer.Allowed, allowed(ActionVerb.PATCH, configMaps, "app-config"))
        assertIs<AccessAnswer.Denied>(allowed(ActionVerb.DELETE, configMaps, "other"))
        assertIs<AccessAnswer.Denied>(allowed(ActionVerb.DELETE, configMaps, null))
        assertIs<AccessAnswer.Denied>(allowed(ActionVerb.LIST, configMaps, "app-config"))
        assertEquals(AccessAnswer.Allowed, allowed(ActionVerb.LOGS, Fixtures.pods, "db-0"))
        assertIs<AccessAnswer.Denied>(allowed(ActionVerb.LOGS, Fixtures.pods, "web-1"))
        assertEquals(AccessAnswer.Unknown, allowed(ActionVerb.LOGS, deployments, "db"))
    }

    @Test
    fun theThreeRolesDifferWhereTheSpecSaysTheyDo() {
        fun answers(rules: AccessRules) = listOf(
            ActionVerb.LIST,
            ActionVerb.LOGS,
            ActionVerb.SCALE,
            ActionVerb.RESTART,
            ActionVerb.DELETE,
        ).map { rules.check(ActionPermissions.of(it, deployments), "shop") is AccessAnswer.Allowed }
        assertEquals(listOf(true, true, true, true, true), answers(AccessRoles.clusterAdmin.rules))
        assertEquals(listOf(true, true, false, false, false), answers(AccessRoles.namespaceViewer.rules))
        assertEquals(listOf(true, false, true, false, false), answers(AccessRoles.narrow.rules))
    }

    /** Over WebSocket a shell needs `get` on `pods/exec`, and from Kubernetes 1.35 `create` as well; both name the pod. */
    @Test
    fun aShellNeedsBothVerbsOnTheExecOfThatPod() {
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        assertEquals(
            listOf(AccessQuery("get", "", "pods", "exec", "api-1"), AccessQuery("create", "", "pods", "exec", "api-1")),
            ActionPermissions.shell(pod),
        )
    }

    /** A forward needs `get` and `create` on `pods/portforward` of that pod, as kube-kmp measured on 1.37. */
    @Test
    fun aForwardNeedsBothVerbsOnThePortForwardOfThatPod() {
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        assertEquals(
            listOf(AccessQuery("get", "", "pods", "portforward", "api-1"), AccessQuery("create", "", "pods", "portforward", "api-1")),
            ActionPermissions.forwarding(pod),
        )
    }
}
