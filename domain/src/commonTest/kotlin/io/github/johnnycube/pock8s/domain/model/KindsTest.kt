package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KindsTest {
    @Test
    fun coreGroupIsNormalisedToEmpty() {
        assertEquals(GroupKind("", "Pod"), GroupKind("core", "Pod"))
        assertEquals("", GroupKind(" Core ", "Pod").group)
        assertEquals(GroupKind("apps", "Deployment"), GroupKind("Apps", " Deployment "))
        assertTrue(GroupKind.POD.isCore)
        assertFalse(GroupKind.DEPLOYMENT.isCore)
        assertEquals("Pod", GroupKind.POD.toString())
        assertEquals("Deployment.apps", GroupKind.DEPLOYMENT.toString())
    }

    @Test
    fun readsApiVersions() {
        assertEquals(GroupKind.DEPLOYMENT, GroupKind.fromApiVersion("apps/v1", "Deployment"))
        assertEquals(GroupKind.SECRET, GroupKind.fromApiVersion("v1", "Secret"))
        assertEquals(GroupVersionKind(GroupKind.POD, "v1"), GroupVersionKind.fromApiVersion("v1", "Pod"))
        assertEquals(GroupVersionKind(GroupKind.DEPLOYMENT, "v1"), GroupVersionKind.fromApiVersion("apps/v1", "Deployment"))
        assertEquals("apps/v1", GroupVersionKind(GroupKind.DEPLOYMENT, "v1").apiVersion)
        assertNull(GroupVersionKind.fromApiVersion("a/b/c", "X"))
        assertNull(GroupVersionKind.fromApiVersion("", "X"))
    }

    @Test
    fun findsThePreferredVersionOfAKind() {
        val catalog = Fixtures.catalog
        assertEquals(Fixtures.widgets, catalog.find(GroupKind("example.com", "Widget")))
        assertEquals(1, catalog.preferred.count { it.groupKind == Fixtures.widgets.groupKind })
        assertEquals(Fixtures.widgetsV1beta1, KindCatalog(listOf(Fixtures.widgetsV1beta1)).find(Fixtures.widgets.groupKind))
        assertNull(catalog.find(GroupKind("example.com", "Gadget")))
    }

    @Test
    fun typesExposeWhatTheUiNeeds() {
        assertEquals("deployments.apps", Fixtures.deployments.qualifiedName)
        assertEquals("pods", Fixtures.pods.qualifiedName)
        assertEquals(setOf("deployments", "deployment", "deploy"), Fixtures.deployments.names)
        assertTrue(Fixtures.widgets.hasScale)
        assertEquals(NamespaceScope.ClusterWide, NamespaceScope.effective(Fixtures.nodes, NamespaceScope.Named("shop")))
        assertEquals(NamespaceScope.All, NamespaceScope.effective(Fixtures.pods, NamespaceScope.ClusterWide))
        assertEquals(NamespaceScope.Named("shop"), NamespaceScope.effective(Fixtures.pods, NamespaceScope.Named("shop")))
    }
}
