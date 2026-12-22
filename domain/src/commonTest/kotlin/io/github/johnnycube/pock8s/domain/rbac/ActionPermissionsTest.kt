package io.github.johnnycube.pock8s.domain.rbac

import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    /**
     * 0.5 design, section 5 (A4 plant "a missing subresource in the RBAC check"): a descriptor's call asks what it sends.
     * A `status` patch asks `patch <plural>/status`, which a grant of `patch <plural>` alone does not cover; a create asks
     * `create` on the created kind's plural, not on the kind of the object it is offered on, and without a name.
     */
    @Test
    fun aDescriptorsCallAsksItsSubresourceAndItsTargetsPlural() {
        val certificates =
            ResourceType(Fixtures.gvk("cert-manager.io", "v1", "Certificate"), "certificates", namespaced = true, verbs = emptySet())
        val backups = ResourceType(Fixtures.gvk("postgresql.cnpg.io", "v1", "Backup"), "backups", namespaced = true, verbs = emptySet())
        val status = ActionRequest(
            ActionVerb.PATCH,
            certificates.groupKind,
            "shop",
            listOf("web-tls"),
            subresource = "status",
            patchType = PatchType.MERGE,
            body = "{}",
        )
        assertEquals(
            AccessQuery("patch", "cert-manager.io", "certificates", "status", "web-tls"),
            ActionPermissions.of(CallPreview.of(status), certificates).query,
        )
        val patch =
            ActionRequest(ActionVerb.PATCH, certificates.groupKind, "shop", listOf("web-tls"), patchType = PatchType.MERGE, body = "{}")
        assertEquals(
            AccessQuery("patch", "cert-manager.io", "certificates", name = "web-tls"),
            ActionPermissions.of(CallPreview.of(patch), certificates).query,
        )
        val scale = ActionRequest(ActionVerb.SCALE, certificates.groupKind, "shop", listOf("w"), subresource = "scale", body = "{}")
        assertEquals(
            AccessQuery("patch", "cert-manager.io", "certificates", "scale", "w"),
            ActionPermissions.of(CallPreview.of(scale), certificates).query,
        )
        val create = ActionRequest(ActionVerb.CREATE, backups.groupKind, "shop", listOf("db-20261222100000"), body = "{}")
        assertEquals(AccessQuery("create", "postgresql.cnpg.io", "backups"), ActionPermissions.of(CallPreview.of(create), backups).query)
        val delete = ActionRequest(ActionVerb.DELETE, backups.groupKind, "shop", listOf("old"))
        assertEquals(
            AccessQuery("delete", "postgresql.cnpg.io", "backups", name = "old"),
            ActionPermissions.of(CallPreview.of(delete), backups).query,
        )
        // The namespace comes with the question: the call's for a namespaced kind, none for a cluster-scoped one (A4a review).
        assertEquals("shop", ActionPermissions.of(CallPreview.of(create), backups).namespace)
        val nodePools = ResourceType(Fixtures.gvk("example.com", "v1", "Pool"), "pools", namespaced = false, verbs = emptySet())
        val pool = ActionRequest(ActionVerb.CREATE, nodePools.groupKind, null, listOf("p-1"), body = "{}")
        assertEquals(
            CallPermission(AccessQuery("create", "example.com", "pools"), null),
            ActionPermissions.of(CallPreview.of(pool), nodePools),
        )
        // The type must be the call's target: the plural of the object on screen would ask the wrong question.
        assertFailsWith<IllegalArgumentException> { ActionPermissions.of(CallPreview.of(create), certificates) }

        // As RBAC answers it: `patch certificates` alone does not grant `patch certificates/status`.
        val rules = AccessRules(listOf(ResourceRule(setOf("patch"), setOf("cert-manager.io"), setOf("certificates"))))
        assertEquals(AccessAnswer.Allowed, rules.check(ActionPermissions.of(CallPreview.of(patch), certificates).query, "shop"))
        assertIs<AccessAnswer.Denied>(rules.check(ActionPermissions.of(CallPreview.of(status), certificates).query, "shop"))
        val withStatus = AccessRules(listOf(ResourceRule(setOf("patch"), setOf("cert-manager.io"), setOf("certificates/status"))))
        assertEquals(AccessAnswer.Allowed, withStatus.check(ActionPermissions.of(CallPreview.of(status), certificates).query, "shop"))
        // The subresource is a declared patch's only: the other verbs ask their own.
        assertEquals(
            AccessQuery("patch", "apps", "deployments", "scale"),
            ActionPermissions.of(ActionVerb.SCALE, deployments, subresource = "status"),
        )
        assertEquals(
            AccessQuery("delete", "apps", "deployments"),
            ActionPermissions.of(ActionVerb.DELETE, deployments, subresource = "status"),
        )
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
