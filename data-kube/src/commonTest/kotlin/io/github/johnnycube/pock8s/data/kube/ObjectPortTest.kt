package io.github.johnnycube.pock8s.data.kube

import app.cash.turbine.test
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.WatchEvent
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.pod
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.secret
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MaskingPolicy
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObjectPortTest {
    private val podsResource = GroupVersionResource("", "v1", "pods")
    private val secretsResource = GroupVersionResource("", "v1", "secrets")
    private val deploymentsResource = GroupVersionResource("apps", "v1", "deployments")
    private val podRef = ObjectRef(GroupKind("", "Pod"), "team-a", "web-1")
    private val secretRef = ObjectRef(GroupKind.SECRET, "team-a", "db")

    private class Rig(scope: TestScope) {
        val client = FakeKubeClient()
        val resources = KubeResourcePort(
            ClientHolder { client },
            FakeDiscoveryPort(DiscoveryState.Ready(KubeFixtures.CATALOG)),
            TestTime(),
            AuthContext.None,
            scope.backgroundScope,
        )
    }

    @Test
    fun anObjectIsObservedAsAFieldTreeWithoutManagedFields() = runTest {
        val rig = Rig(this)
        rig.client.put(podsResource, pod("web-1"), pod("web-2"))
        rig.resources.observe(podRef).test {
            assertEquals(ObjectState.Loading, awaitItem())
            val detail = assertIs<ObjectState.Ready>(awaitItem()).detail
            assertEquals(podRef, detail.ref)
            assertEquals("uid-web-1", detail.uid)
            assertEquals(FieldNode.Text("Running"), detail.content.at("status", "phase"))
            assertNull(detail.content.at("metadata", "managedFields"))
            assertEquals(listOf("Ready"), detail.conditions.map { it.type })
            assertEquals("web-7d9f", detail.owners.single().ref.name)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aDeletedObjectKeepsItsLastKnownState() = runTest {
        val rig = Rig(this)
        rig.client.put(podsResource, pod("web-1"))
        rig.resources.observe(podRef).test {
            awaitItem()
            val ready = assertIs<ObjectState.Ready>(awaitItem()).detail
            rig.client.awaitWatch().send(WatchEvent.Deleted(pod("web-1", resourceVersion = "12")))
            assertEquals(ObjectState.Deleted(ready), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun secretValuesNeverReachTheDetail() = runTest {
        val rig = Rig(this)
        rig.client.put(secretsResource, secret("db", value = "c3VwZXJzZWNyZXQ="))
        rig.resources.observe(secretRef).test {
            awaitItem()
            val detail = assertIs<ObjectState.Ready>(awaitItem()).detail
            assertIs<FieldNode.Masked>(detail.content.at("data", "password"))
            assertIs<FieldNode.Masked>(detail.content.at("stringData", "token"))
            assertEquals(SecretMasking.MASK, detail.annotations[SecretMasking.LAST_APPLIED])
            assertEquals(SecretMasking.MASK, detail.annotations["team"], "every annotation value of a Secret is masked")
            assertFalse("c3VwZXJzZWNyZXQ" in detail.toString())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aForbiddenObjectNamesTheListPermission() = runTest {
        val rig = Rig(this)
        rig.client.failNext(Verb.LIST, KubeFixtures.apiError(403, "Forbidden"))
        rig.resources.observe(secretRef).test {
            awaitItem()
            assertEquals(ObjectState.Forbidden(KubeFailure.Forbidden(AccessQuery("list", "", "secrets"), "team-a")), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anUnknownKindFailsWithoutAClientCall() = runTest {
        val rig = Rig(this)
        rig.resources.observe(ObjectRef(GroupKind("example.com", "Widget"), "team-a", "w")).test {
            assertIs<KubeFailure.UnknownKind>(assertIs<ObjectState.Failed>(awaitItem()).failure)
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(rig.client.calls.isEmpty())
    }

    @Test
    fun yamlMasksSecretsAndTheLastAppliedCopyAndDropsManagedFields() = runTest {
        val rig = Rig(this)
        rig.client.put(secretsResource, secret("db", value = "c3VwZXJzZWNyZXQ="))
        val yaml = assertIs<Outcome.Success<String>>(rig.resources.yaml(secretRef, MaskingPolicy(emptySet(), emptySet()))).value
        assertFalse("c3VwZXJzZWNyZXQ" in yaml, yaml)
        assertFalse("plain-" in yaml, yaml)
        assertFalse("managedFields" in yaml, yaml)
        assertTrue("password: '***'" in yaml || "password: \"***\"" in yaml, yaml)
        assertFalse("payments" in yaml, yaml)
        assertTrue("team: '***'" in yaml || "team: \"***\"" in yaml, yaml)
        assertTrue("kind: Secret" in yaml, yaml)
    }

    @Test
    fun yamlOfAPodKeepsNumbersAndMasksTheLastAppliedAnnotation() = runTest {
        val rig = Rig(this)
        val annotated = pod("web-1").raw.let { raw ->
            val metadata = raw.getValue("metadata") as JsonObject
            val annotations = JsonObject(mapOf(SecretMasking.LAST_APPLIED to JsonPrimitive("""{"env":"secret"}""")))
            KubeObject(JsonObject(raw + ("metadata" to JsonObject(metadata + ("annotations" to annotations)))))
        }
        rig.client.put(podsResource, annotated)
        val yaml = assertIs<Outcome.Success<String>>(rig.resources.yaml(podRef, MaskingPolicy(emptySet(), emptySet()))).value
        assertTrue("restartCount: 0" in yaml, yaml)
        assertFalse("\"env\"" in yaml, yaml)
    }

    @Test
    fun yamlOfAMissingObjectIsNotFound() = runTest {
        val rig = Rig(this)
        assertIs<KubeFailure.NotFound>(rig.resources.yaml(podRef, MaskingPolicy(emptySet(), emptySet())).failureOrNull())
    }

    @Test
    fun theScaleSelectorComesFromTheScaleSubresource() = runTest {
        val rig = Rig(this)
        val deployment = ObjectRef(GroupKind("apps", "Deployment"), "team-a", "web")
        rig.client.put(
            deploymentsResource,
            KubeObject(
                buildJsonObject {
                    put("apiVersion", "apps/v1")
                    put("kind", "Deployment")
                    putJsonObject("metadata") {
                        put("name", "web")
                        put("namespace", "team-a")
                    }
                },
            ),
        )
        // The fake has no subresources, so the scale call is scripted as a failure and the mapping checked.
        rig.client.failNext(Verb.GET, KubeFixtures.apiError(403, "Forbidden"))
        val failure = assertIs<KubeFailure.Forbidden>(rig.resources.scaleSelector(deployment).failureOrNull())
        assertEquals(AccessQuery("get", "apps", "deployments", subresource = "scale", name = "web"), failure.query)
        assertEquals(Outcome.Success(null), rig.resources.scaleSelector(podRef))
    }
}
