package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.data.kube.EditFixtures.CONFIG_MAPS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.CONFIG_MAP_REF
import io.github.johnnycube.pock8s.data.kube.EditFixtures.Rig
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRETS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRET_REF
import io.github.johnnycube.pock8s.data.kube.EditFixtures.replaceLine
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * What the edit port refuses with a reason the user can act on, rather than a check that fails later for no visible
 * cause: objects the editor cannot carry, text that cannot go out as it reads, and a schema reader that fails.
 */
class EditRefusalsTest {
    private fun named(kind: String, name: String, data: JsonObject): KubeObject = KubeObject(
        buildJsonObject {
            put("apiVersion", "v1")
            put("kind", kind)
            put(
                "metadata",
                buildJsonObject {
                    put("name", name)
                    put("namespace", "team-a")
                    put("uid", "uid-$name")
                    put("resourceVersion", "5")
                },
            )
            put("data", data)
        },
    )

    private fun configMap(data: JsonObject) = named("ConfigMap", CONFIG_MAP_REF.name, data)

    private fun secret(data: JsonObject) = named("Secret", SECRET_REF.name, data)

    private suspend fun Rig.openFailure(resource: GroupVersionResource, obj: KubeObject): String {
        client.put(resource, obj)
        val ref = if (resource == SECRETS_RESOURCE) SECRET_REF else CONFIG_MAP_REF
        return assertIs<KubeFailure.Unexpected>(openOutcome(ref).failureOrNull()).message
    }

    @Test
    fun theTokensMarkerInTheClustersTextRefusesTheEditorAtOnce() = runTest {
        val value = Rig().openFailure(CONFIG_MAPS_RESOURCE, configMap(buildJsonObject { put("note", "see ⟪masked:abc:0⟫") }))
        assertTrue("hidden values" in value, value)
        val key = Rig().openFailure(CONFIG_MAPS_RESOURCE, configMap(buildJsonObject { put("⟪masked:key", "v") }))
        assertTrue("hidden values" in key, key)
        // A Secret's value is masked and never shown, but its key is shown as it is.
        val secretKey = Rig().openFailure(SECRETS_RESOURCE, secret(buildJsonObject { put("⟪masked:x", "eA==") }))
        assertTrue("hidden values" in secretKey, secretKey)
        // In a masked value the marker is nobody's business: the value is a token in the text.
        val rig = Rig().apply { client.put(SECRETS_RESOURCE, secret(buildJsonObject { put("password", "⟪masked:abc:0⟫") })) }
        val base = rig.open(SECRET_REF)
        val edit = rig.ready(base, base.text)
        assertEquals(EditFixtures.canonical(rig.client.objects(SECRETS_RESOURCE).single()), edit.body)
    }

    @Test
    fun anObjectTheEditorCannotReadBackIsRefusedAtOnce() = runTest {
        val long = "k".repeat(5_000)
        val inConfigMap = Rig().openFailure(CONFIG_MAPS_RESOURCE, configMap(buildJsonObject { put(long, "v") }))
        assertTrue("4,096" in inConfigMap, inConfigMap)
        val inSecret = Rig().openFailure(SECRETS_RESOURCE, secret(buildJsonObject { put(long, "eA==") }))
        assertTrue("4,096" in inSecret, inSecret)
    }

    @Test
    fun aLoneSurrogateIsRefusedBecauseUtf8CannotCarryIt() = runTest {
        val rig = Rig().apply { client.put(CONFIG_MAPS_RESOURCE, configMap(buildJsonObject { put("mode", "on") })) }
        val base = rig.open(CONFIG_MAP_REF)
        val text = replaceLine(base.text, "mode:", "  mode: \"\\ud800\"")
        val failed = assertIs<EditPreparation.Failed>(rig.prepare(base, text))
        assertTrue("UTF-8" in assertIs<KubeFailure.Unexpected>(failed.failure).message)
        // A character outside the basic plane, a pair of surrogates, is text like any other.
        rig.ready(base, replaceLine(base.text, "mode:", "  mode: \"\\ud83d\\ude80\""))
    }

    @Test
    fun aFailingSchemaReaderGivesNoAdviceAndBlocksNothing() = runTest {
        val rig = Rig(SchemaReader { _, _ -> error("the reader failed") })
        rig.client.put(CONFIG_MAPS_RESOURCE, configMap(buildJsonObject { put("mode", "on") }))
        val base = rig.open(CONFIG_MAP_REF)
        val edit = rig.ready(base, replaceLine(base.text, "mode:", "  mode: \"off\""))
        assertEquals(emptyList(), edit.hints)
    }
}
