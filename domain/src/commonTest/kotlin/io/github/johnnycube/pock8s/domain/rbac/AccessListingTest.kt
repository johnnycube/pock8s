package io.github.johnnycube.pock8s.domain.rbac

import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The listing must read like `kubectl auth can-i --list`; `LiveAccessTest` in data-kube compares with the real one. */
class AccessListingTest {
    private fun lines(rules: AccessRules): List<String> = AccessListing.of(rules).map { row ->
        listOf(row.resource, row.nonResourceUrl.orEmpty(), row.resourceName.orEmpty(), row.verbs.joinToString(" ")).joinToString("|")
    }

    @Test
    fun combinesGroupResourceAndSubresourceAsKubectlDoes() {
        val rules = AccessRules(
            listOf(
                ResourceRule(setOf("patch"), setOf("apps"), setOf("deployments/scale")),
                ResourceRule(setOf("get"), setOf(""), setOf("pods/log")),
                ResourceRule(setOf("*"), setOf("*"), setOf("*")),
            ),
        )
        assertEquals(listOf("*.*|||*", "pods/log|||get", "deployments.apps/scale|||patch"), lines(rules))
    }

    @Test
    fun breaksRulesDownAndMergesTheVerbsOfEqualTargetsInServerOrder() {
        val rules = AccessRules(
            listOf(
                ResourceRule(setOf("get", "list"), setOf("", "apps"), setOf("pods", "deployments")),
                ResourceRule(setOf("watch", "get"), setOf(""), setOf("pods")),
            ),
        )
        assertEquals(
            listOf("pods|||get list watch", "deployments|||get list", "deployments.apps|||get list", "pods.apps|||get list"),
            lines(rules),
        )
    }

    @Test
    fun resourceNamesGetALineEach() {
        val rules = AccessRules(listOf(ResourceRule(setOf("get"), setOf(""), setOf("configmaps"), setOf("b", "a"))))
        assertEquals(listOf("configmaps||a|get", "configmaps||b|get"), lines(rules))
    }

    @Test
    fun nonResourceUrlsGetALinePerVerbAndShowOnce() {
        val rules = AccessRules(
            rules = listOf(ResourceRule(setOf("get"), setOf(""), setOf("pods"))),
            nonResourceRules = listOf(
                NonResourceRule(setOf("get", "post"), setOf("/healthz")),
                NonResourceRule(setOf("get"), setOf("/healthz", "/version")),
            ),
        )
        // kubectl sorts by verbs, then group and resource: the empty resource of a URL line sorts before `pods`.
        assertEquals(listOf("|/healthz||get", "|/version||get", "pods|||get", "|/healthz||post"), lines(rules))
        assertTrue(AccessListing.of(rules).first().isNonResource)
    }

    @Test
    fun theCommandToCopyTakesOnlyAValidNamespace() {
        val ada = AccessSubject("ada@example.com", listOf("system:authenticated"))
        assertEquals("kubectl auth can-i --list -n shop --as=ada@example.com", AccessListing.kubectl("shop", ada))
        assertEquals(null, AccessListing.kubectl("shop; rm -rf ~", ada))
        assertEquals(null, AccessListing.kubectl(" shop", ada))
        assertEquals(null, AccessListing.kubectl("", ada))
        assertEquals(null, AccessListing.kubectl("shop", null), "nobody to ask for")
    }

    @Test
    fun sortsByVerbsThenGroupThenResource() {
        val viewer = lines(AccessRoles.namespaceViewer.rules)
        // `create` before `get list watch` before `get`; within the verbs the core group first, a subresource before its resource.
        assertEquals("selfsubjectreviews.authentication.k8s.io|||create", viewer.first())
        assertTrue(viewer.indexOf("pods/log|||get list watch") < viewer.indexOf("pods|||get list watch"))
        assertTrue(viewer.indexOf("services|||get list watch") < viewer.indexOf("deployments.apps|||get list watch"))
        assertEquals("|/version||get", viewer.last())
        assertEquals("*.*|||*", lines(AccessRoles.clusterAdmin.rules).first())
        assertEquals("|*||*", lines(AccessRoles.clusterAdmin.rules)[1])
    }
}
