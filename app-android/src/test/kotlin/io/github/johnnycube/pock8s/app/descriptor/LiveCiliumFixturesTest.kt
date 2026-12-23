package io.github.johnnycube.pock8s.app.descriptor

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The Cilium pack's fixtures against Cilium's own CRDs (M6-3, step A6c). The owner chose to check the Cilium pack by
 * fixtures only: no Cilium agent or operator runs, so the fixtures are written from the CRDs' schemas and Cilium's code,
 * not recorded (`descriptors/packs/fixtures/cilium/README.md`). This test has the API server say that each of them is an
 * object Cilium's CRDs admit, unchanged: on a k3d cluster with the CRDs and nothing else of Cilium
 * (`POCK8S_RIG_PACKS=cilium tools/pack-rig.sh up <dir>`), each fixture is created with strict field validation (an
 * unknown field fails instead of being dropped), its status is then written through the `status` subresource the same
 * way where the CRD has one, and the object read back must be the fixture exactly: nothing pruned, nothing defaulted,
 * no CEL rule or pattern broken.
 *
 * Only the metadata the server owns is left out of the comparison (uid, resourceVersion, creationTimestamp, generation)
 * and the owner references, which name a Pod or Node that is not there, so the garbage collector would delete the object.
 * A namespaced fixture is made in `pock8s-it-cilium-<its namespace>`, a cluster-wide one carries the label
 * `pock8s-it=cilium`; both are deleted first and last. `POCK8S_IT_KUBECONFIG` and `POCK8S_IT_CILIUM_CONTEXT` name the
 * cluster; the test is skipped without them, and [LiveClusterGuard] refuses any cluster that is not a throwaway k3d one.
 */
class LiveCiliumFixturesTest {
    private val cluster = LiveFluxCluster(context = System.getenv("POCK8S_IT_CILIUM_CONTEXT").orEmpty())
    private val fixtures = File(PackRig.packsDir, "fixtures/cilium")

    @Test
    fun everyCiliumFixtureIsAnObjectCiliumsCrdsAdmitUnchanged() = runBlocking<Unit> {
        cluster.assumeCluster()
        val files = fixtures.listFiles { file -> file.extension == "json" }.orEmpty().sortedBy { it.name }
        assertTrue(files.size >= MINIMUM_FIXTURES, "fixtures missing in ${fixtures.absolutePath}")
        val subresources = statusSubresources()
        cleanUp()
        try {
            val problems = files.mapNotNull { file ->
                runCatching { check(file, subresources) }.exceptionOrNull()?.let { "${file.name}: ${it.message}" }
            }
            if (problems.isNotEmpty()) fail("fixtures the CRDs do not admit unchanged:\n${problems.joinToString("\n")}")
        } finally {
            cleanUp()
        }
    }

    /** Creates one fixture, writes its status, reads it back and compares. */
    private fun check(file: File, subresources: Set<String>) {
        val fixture = Json.parseToJsonElement(file.readText()).jsonObject
        val kind = fixture.getValue("kind").jsonPrimitive.content
        val metadata = fixture.getValue("metadata").jsonObject
        val namespace = metadata["namespace"]?.jsonPrimitive?.content?.let { "$PREFIX-$it" }
        val name = metadata.getValue("name").jsonPrimitive.content
        val expected = JsonObject(
            fixture + ("metadata" to JsonObject(metadata.filterKeys { it !in SERVER_OWNED }.withScope(namespace))),
        )
        val scope = namespace?.let {
            ensureNamespace(it)
            listOf("-n", it)
        }.orEmpty()
        val created = Json.parseToJsonElement(
            cluster.kubectl(
                *(listOf("create", "--validate=strict", "-o", "json", "-f", "-") + scope).toTypedArray(),
                input = expected.toString(),
            ),
        ).jsonObject
        if ("status" in expected && kind in subresources) {
            val version = created.getValue("metadata").jsonObject.getValue("resourceVersion")
            val update = JsonObject(
                expected + ("metadata" to JsonObject(expected.getValue("metadata").jsonObject + ("resourceVersion" to version))),
            )
            cluster.kubectl(
                *(listOf("replace", "--subresource=status", "--validate=strict", "-o", "name", "-f", "-") + scope).toTypedArray(),
                input = update.toString(),
            )
        }
        val read = Json.parseToJsonElement(cluster.kubectl(*(listOf("get", "$kind.cilium.io", name, "-o", "json") + scope).toTypedArray()))
            .jsonObject
        val actual = JsonObject(read + ("metadata" to JsonObject(read.getValue("metadata").jsonObject.filterKeys { it !in SERVER_OWNED })))
        assertEquals(canonical(expected), canonical(actual), "the server's object differs")
    }

    /** The kinds whose CRD has a `status` subresource, as the cluster serves them. */
    private fun statusSubresources(): Set<String> {
        val crds = Json.parseToJsonElement(cluster.kubectl("get", "crd", "-o", "json")).jsonObject.getValue("items") as JsonArray
        return crds.map { it.jsonObject }.filter { it.at("spec", "group") == "cilium.io" }.filter { crd ->
            (crd.getValue("spec").jsonObject.getValue("versions") as JsonArray)
                .any { version -> version.jsonObject["subresources"]?.jsonObject?.containsKey("status") == true }
        }.map { it.at("spec", "names", "kind").orEmpty() }.toSet()
    }

    private fun ensureNamespace(namespace: String) {
        if (cluster.kubectl("get", "namespace", namespace, "--ignore-not-found", "-o", "name").isEmpty()) {
            cluster.kubectl("create", "namespace", namespace)
            cluster.kubectl("label", "namespace", namespace, "$LABEL=cilium")
        }
    }

    private fun cleanUp() {
        cluster.kubectl("delete", "namespace", "-l", "$LABEL=cilium", "--ignore-not-found", "--wait=true")
        for (kind in CLUSTER_WIDE) cluster.kubectl("delete", "$kind.cilium.io", "-l", "$LABEL=cilium", "--ignore-not-found")
    }

    /** A namespaced object in its test namespace; a cluster-wide one labelled as the test's. */
    private fun Map<String, JsonElement>.withScope(namespace: String?): Map<String, JsonElement> = if (namespace != null) {
        this + ("namespace" to JsonPrimitive(namespace))
    } else {
        this + ("labels" to JsonObject((this["labels"]?.jsonObject ?: JsonObject(emptyMap())) + (LABEL to JsonPrimitive("cilium"))))
    }

    private fun JsonObject.at(vararg keys: String): String? {
        var node: JsonElement = this
        for (key in keys) node = (node as? JsonObject)?.get(key) ?: return null
        return (node as? JsonPrimitive)?.content
    }

    /** JSON with every object's keys sorted, so the comparison names the field that differs in a readable diff. */
    private fun canonical(element: JsonElement): String = when (element) {
        is JsonObject -> element.entries.sortedBy { it.key }.joinToString(",\n", "{", "}") { "\"${it.key}\": ${canonical(it.value)}" }
        is JsonArray -> element.joinToString(", ", "[", "]") { canonical(it) }
        else -> element.toString()
    }

    private companion object {
        const val MINIMUM_FIXTURES = 27
        const val PREFIX = "pock8s-it-cilium"
        const val LABEL = "pock8s-it"
        val SERVER_OWNED = setOf("uid", "resourceVersion", "creationTimestamp", "generation", "managedFields", "ownerReferences")
        val CLUSTER_WIDE = listOf("ciliumclusterwidenetworkpolicies", "ciliumnodes", "ciliumidentities", "ciliumloadbalancerippools")
    }
}
