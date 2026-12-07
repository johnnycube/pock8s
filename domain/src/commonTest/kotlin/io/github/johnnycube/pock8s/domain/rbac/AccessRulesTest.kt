package io.github.johnnycube.pock8s.domain.rbac

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AccessRulesTest {
    private val rules = AccessRules(
        listOf(
            ResourceRule(setOf("get", "list", "watch"), setOf(""), setOf("pods", "pods/log")),
            ResourceRule(setOf("patch"), setOf("apps"), setOf("deployments/scale")),
            ResourceRule(setOf("get"), setOf(""), setOf("secrets"), resourceNames = setOf("tls-cert")),
            ResourceRule(setOf("*"), setOf("helm.toolkit.fluxcd.io"), setOf("*")),
            ResourceRule(setOf("get"), setOf("*"), setOf("*/status")),
        ),
    )

    private fun check(query: AccessQuery) = rules.check(query, "shop")

    private fun denied(query: AccessQuery) = AccessAnswer.Denied(MissingPermission(query, "shop"))

    @Test
    fun matchesVerbsGroupsAndResources() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("list", "", "pods")))
        assertEquals(denied(AccessQuery("delete", "", "pods")), check(AccessQuery("delete", "", "pods")))
        assertEquals(denied(AccessQuery("list", "apps", "pods")), check(AccessQuery("list", "apps", "pods")))
    }

    @Test
    fun theCoreGroupHasOneSpelling() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("list", "core", "pods")))
        assertEquals("", AccessQuery("list", "core", "pods").group)
    }

    @Test
    fun subresourcesAreSeparatePermissions() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("get", "", "pods", subresource = "log")))
        assertTrue(check(AccessQuery("create", "", "pods", subresource = "exec")) is AccessAnswer.Denied)
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("patch", "apps", "deployments", subresource = "scale")))
        assertTrue(check(AccessQuery("patch", "apps", "deployments")) is AccessAnswer.Denied)
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("get", "batch", "jobs", subresource = "status")))
    }

    @Test
    fun aLoneWildcardCoversResourcesAndTheirSubresources() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("delete", "helm.toolkit.fluxcd.io", "helmreleases")))
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("patch", "helm.toolkit.fluxcd.io", "helmreleases", "status")))
    }

    // RBAC knows a lone star and a star before the slash, nothing else: a star after the slash grants nothing. Seen on
    // k3s v1.37: a role on the resource "pods" + "/" + "*" with get answers `can-i get pods --subresource=log` with no.
    @Test
    fun aWildcardAfterTheSlashGrantsNothing() {
        fun rule(resource: String) = AccessRules(listOf(ResourceRule(setOf("get", "patch"), setOf("*"), setOf(resource))))
        val log = AccessQuery("get", "", "pods", subresource = "log")
        val scale = AccessQuery("patch", "apps", "deployments", subresource = "scale")
        assertIs<AccessAnswer.Denied>(rule("pods/*").check(log, "shop"))
        assertIs<AccessAnswer.Denied>(rule("pods/*").check(AccessQuery("get", "", "pods"), "shop"))
        assertIs<AccessAnswer.Denied>(rule("*/*").check(log, "shop"))
        assertIs<AccessAnswer.Denied>(rule("*/*").check(scale, "shop"))
        assertEquals(AccessAnswer.Allowed, rule("*/scale").check(scale, "shop"))
        assertIs<AccessAnswer.Denied>(rule("*/scale").check(log, "shop"))
        assertIs<AccessAnswer.Denied>(rule("*/scale").check(AccessQuery("patch", "apps", "deployments"), "shop"))
    }

    @Test
    fun resourceNamesNeverGrantTheCollection() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("get", "", "secrets", name = "tls-cert")))
        assertTrue(check(AccessQuery("get", "", "secrets", name = "db-password")) is AccessAnswer.Denied)
        assertTrue(check(AccessQuery("get", "", "secrets")) is AccessAnswer.Denied)
    }

    @Test
    fun incompleteRulesMeanUnknown() {
        val incomplete = rules.copy(incomplete = true)
        assertEquals(AccessAnswer.Unknown, incomplete.check(AccessQuery("delete", "", "pods"), "shop"))
        assertEquals(AccessAnswer.Allowed, incomplete.check(AccessQuery("list", "", "pods"), "shop"))
    }

    @Test
    fun aDenialNamesTheMissingPermissionInKubectlsSpelling() {
        val query = AccessQuery("patch", "apps", "deployments", subresource = "scale")
        val ada = AccessSubject("ada@example.com", listOf("system:authenticated"))
        val missing = MissingPermission(query, "shop", ada)
        assertEquals("kubectl auth can-i patch deployments.apps --subresource=scale -n shop --as=ada@example.com", missing.kubectl())
        // One spelling for one permission: the one My Access and `kubectl auth can-i --list` show.
        assertEquals("deployments.apps/scale", query.target)
        assertEquals("pods/log", AccessQuery("get", "", "pods", "log").target)
        assertEquals("nodes", AccessQuery("list", "core", "nodes").target)
        assertEquals(
            "kubectl auth can-i list nodes -A --as=ada@example.com",
            MissingPermission(AccessQuery("list", "", "nodes"), null, ada).kubectl(),
        )
    }

    /**
     * A question about objects whose names nobody knows yet (the pods of a workload) cannot be denied by a rule that
     * grants by name: it is unknown. The same question about one object is answered.
     */
    @Test
    fun aGrantByNameIsUnknownForObjectsWithoutAName() {
        val byName = AccessRules(listOf(ResourceRule(setOf("get"), setOf(""), setOf("pods/log"), resourceNames = setOf("db-0"))))
        val log = AccessQuery("get", "", "pods", "log")
        assertEquals(AccessAnswer.Allowed, byName.check(log.named("db-0"), "shop"))
        assertIs<AccessAnswer.Denied>(byName.check(log.named("web-1"), "shop"))
        assertIs<AccessAnswer.Denied>(byName.check(log, "shop"), "the collection is not granted")
        val ofSomePods = AccessQuery("get", "", "pods", "log", anyName = true)
        assertEquals(AccessAnswer.Unknown, byName.check(ofSomePods, "shop"))
        assertTrue(byName.grantsSomeName(ofSomePods))
        assertIs<AccessAnswer.Denied>(AccessRules(emptyList()).check(ofSomePods, "shop"), "no rule at all is still a no")
        assertIs<AccessAnswer.Denied>(byName.check(AccessQuery("delete", "", "pods", "log", anyName = true), "shop"))
    }
}
