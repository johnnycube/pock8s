package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.OpenApiFixtures.path
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An edit's advice from the recorded OpenAPI documents of k3s 1.37 (`OpenApiFixtures`): what is a hint and what is not. */
class SchemaReadingTest {
    private val apps = OpenApiFixtures.document("apps-v1")
    private val core = OpenApiFixtures.document("api-v1")
    private val gadgets = OpenApiFixtures.document("gadget-v1")

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun SchemaReading.paths(kind: SchemaHint.Kind): List<String> = hints.filter { it.kind == kind }.map { it.path.text }

    private val deployment = """
        {"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"team-a","labels":{"app":"web"},
        "annotations":{"a":"b"},"generation":4},
        "spec":{"replicas":2,"selector":{"matchLabels":{"app":"web"}},
        "strategy":{"type":"RollingUpdate","rollingUpdate":{"maxSurge":"25%","maxUnavailable":1}},
        "template":{"metadata":{"labels":{"app":"web"}},"spec":{"containers":[{"name":"web","image":"nginx",
        "ports":[{"containerPort":80,"protocol":"TCP"}],"resources":{"limits":{"cpu":1,"memory":"256Mi"},"requests":{"cpu":"100m"}},
        "readinessProbe":{"httpGet":{"path":"/","port":"http"}}}]}}},
        "status":{"replicas":2,"conditions":[{"type":"Available","status":"True"}]}}
    """.trimIndent()

    @Test
    fun aValidDeploymentHasNoAdviceAndItsListKeysAreRead() {
        val reading = assertNotNull(apps.read(OpenApiFixtures.DEPLOYMENT, json(deployment)))
        assertEquals(emptyList(), reading.hints.map { it.path.text })
        assertEquals(listOf("name"), reading.listKeys[path("spec.template.spec.containers")])
        assertEquals(listOf("containerPort", "protocol"), reading.listKeys[path("spec.template.spec.containers[].ports")])
    }

    @Test
    fun anUnknownFieldAndAValueOfAnotherTypeAreAdvice() {
        val edited = deployment
            .replace("\"replicas\":2,\"selector\"", "\"replicas\":\"2\",\"replicass\":2,\"selector\"")
            .replace("\"image\":\"nginx\"", "\"image\":\"nginx\",\"imagePullPolicy\":[\"Always\"],\"tty\":\"yes\"")
        val reading = assertNotNull(apps.read(OpenApiFixtures.DEPLOYMENT, json(edited)))
        assertEquals(listOf("spec.replicass"), reading.paths(SchemaHint.Kind.UNKNOWN_FIELD))
        assertEquals(
            listOf("spec.replicas", "spec.template.spec.containers[0].imagePullPolicy", "spec.template.spec.containers[0].tty"),
            reading.paths(SchemaHint.Kind.TYPE_MISMATCH),
        )
        assertTrue(reading.hints.single { it.path == ObjectPath.of("spec", "replicass") }.toString().let { "replicass" !in it })
    }

    @Test
    fun mapsIntOrStringQuantitiesAndNullsAreNoAdvice() {
        val secret = json(
            """
            {"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","annotations":{"x":"⟪masked:${"0".repeat(32)}:0⟫"}},
            "data":{"anything":"⟪masked:${"0".repeat(32)}:1⟫","more":"eA=="},"type":"Opaque","immutable":null}
            """.trimIndent(),
        )
        assertEquals(emptyList(), assertNotNull(core.read(OpenApiFixtures.SECRET, secret)).hints.map { it.path.text })
    }

    @Test
    fun aCustomResourceKeepsItsFreeFormFieldsAndChecksTheRest() {
        val gadget = json(
            """
            {"apiVersion":"${OpenApiFixtures.GADGET_GROUP}/v1","kind":"P02FieldsGadget","metadata":{"name":"g"},
            "spec":{"size":3,"port":"http","config":{"anything":{"goes":[1,"two"]}},"labels":{"a":"b"},
            "parts":[{"name":"wheel","weight":1.5}],"colour":"red","mode":7}}
            """.trimIndent(),
        )
        val reading = assertNotNull(gadgets.read(OpenApiFixtures.GADGET, gadget))
        assertEquals(listOf("spec.colour"), reading.paths(SchemaHint.Kind.UNKNOWN_FIELD))
        assertEquals(listOf("spec.mode"), reading.paths(SchemaHint.Kind.TYPE_MISMATCH))
        assertEquals(listOf("name"), reading.listKeys[path("spec.parts")])
    }

    @Test
    fun adviceIsBoundedAndSaysSo() {
        val many = json("""{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db"},${(1..80).joinToString(",") { "\"x$it\":1" }}}""")
        val reading = assertNotNull(core.read(OpenApiFixtures.SECRET, many, maxHints = 10))
        assertEquals(10, reading.hints.size)
        assertTrue(reading.truncated)
    }

    @Test
    fun aKindTheDocumentDoesNotDescribeHasNoReading() {
        assertNull(apps.read(OpenApiFixtures.POD, json("""{"kind":"Pod"}""")))
    }
}
