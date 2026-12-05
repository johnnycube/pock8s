package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KindsTest {
    @Test
    fun coreGroupIsNormalisedToEmpty() {
        assertEquals(GroupKind("", "Pod"), GroupKind("core", "Pod"))
        assertEquals("", GroupKind(" core ", "Pod").group)
        assertEquals("Pod", GroupKind.Pod.toString())
        assertEquals("Deployment.apps", GroupKind.Deployment.toString())
    }

    @Test
    fun readsApiVersions() {
        assertEquals(GroupVersionKind(GroupKind.Pod, "v1"), GroupVersionKind.fromApiVersion("v1", "Pod"))
        assertEquals(GroupVersionKind(GroupKind.Deployment, "v1"), GroupVersionKind.fromApiVersion("apps/v1", "Deployment"))
        assertEquals("apps/v1", GroupVersionKind(GroupKind.Deployment, "v1").apiVersion)
        assertNull(GroupVersionKind.fromApiVersion("a/b/c", "X"))
        assertNull(GroupVersionKind.fromApiVersion("", "X"))
    }

    @Test
    fun resolvesNamesAsKubectlDoes() {
        val catalog = Fixtures.catalog
        assertEquals(Fixtures.pods, catalog.resolve("po"))
        assertEquals(Fixtures.pods, catalog.resolve("Pods"))
        assertEquals(Fixtures.pods, catalog.resolve("pod"))
        assertEquals(Fixtures.deployments, catalog.resolve("deploy"))
        assertEquals(Fixtures.deployments, catalog.resolve("deployments.apps"))
        assertEquals(Fixtures.deployments, catalog.resolve("Deployment"))
        assertNull(catalog.resolve("nope"))
        assertNull(catalog.resolve("  "))
    }

    @Test
    fun coreKindsWinOverACrdThatReusesTheirName() {
        val catalog = KindCatalog(listOf(Fixtures.potatoes, Fixtures.pods))
        assertEquals(Fixtures.pods, catalog.resolve("po"))
        assertEquals(listOf(Fixtures.pods, Fixtures.potatoes), catalog.resolveAll("po"))
        assertEquals(Fixtures.potatoes, catalog.resolve("po.farm.example.com"))
    }

    @Test
    fun unknownCrdsResolveByShortNameAndPreferTheirPreferredVersion() {
        val catalog = Fixtures.catalog
        assertEquals(Fixtures.widgets, catalog.resolve("wd"))
        assertEquals(Fixtures.widgets, catalog.resolve("widgets.example.com"))
        assertEquals(Fixtures.widgetsV1beta1, catalog.resolve("widgets.v1beta1.example.com"))
        assertEquals(Fixtures.widgets, catalog.find(GroupKind("example.com", "Widget")))
        assertEquals(1, catalog.preferred.count { it.groupKind == Fixtures.widgets.groupKind })
    }

    @Test
    fun typesExposeWhatTheUiNeeds() {
        assertEquals("deployments.apps", Fixtures.deployments.qualifiedName)
        assertEquals("pods", Fixtures.pods.qualifiedName)
        assertEquals(setOf("deployments", "deployment", "deploy"), Fixtures.deployments.names)
        assertEquals(true, Fixtures.widgets.hasScale)
        assertEquals(NamespaceScope.ClusterWide, NamespaceScope.effective(Fixtures.nodes, NamespaceScope.Named("shop")))
        assertEquals(NamespaceScope.All, NamespaceScope.effective(Fixtures.pods, NamespaceScope.ClusterWide))
        assertEquals(NamespaceScope.Named("shop"), NamespaceScope.effective(Fixtures.pods, NamespaceScope.Named("shop")))
    }
}
