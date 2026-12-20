package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.data.kube.EditFixtures.Rig
import io.github.johnnycube.pock8s.data.kube.EditFixtures.canonical
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Encode then decode is the identity (M4-1 design 3.5): an object opened and prepared without an edit renders to exactly
 * the bytes the server sent, without `managedFields`, and to the same masked tree. Over the shapes of the demo
 * clusters' objects (`DemoObjects.kt`: pods with status and owners, deployments with one and two containers), objects
 * whose strings a YAML reader could take for something else, and a seeded generator of trees.
 */
class EditRoundTripTest {
    private val configMaps = GroupVersionResource("", "v1", "configmaps")
    private val secrets = GroupVersionResource("", "v1", "secrets")
    private val pods = GroupVersionResource("", "v1", "pods")
    private val deployments = GroupVersionResource("apps", "v1", "deployments")

    private suspend fun assertRoundTrip(rig: Rig, resource: GroupVersionResource, kind: GroupKind, obj: KubeObject) {
        rig.client.put(resource, obj)
        val stored = rig.client.objects(resource).single { it.key == obj.key }
        val base = rig.open(ObjectRef(kind, obj.namespace, obj.name!!))
        val edit = rig.ready(base, base.text)
        assertEquals(canonical(stored), edit.body, base.text)
        assertEquals(base.content, edit.content)
    }

    @Test
    fun theDemoObjectsRoundTrip() = runTest {
        val rig = Rig()
        assertRoundTrip(rig, pods, GroupKind.POD, demoPod("api-7d9f-x2k4", crashing = false))
        assertRoundTrip(rig, pods, GroupKind.POD, demoPod("worker-5c8b-q9z1", crashing = true))
        assertRoundTrip(rig, deployments, GroupKind.DEPLOYMENT, demoDeployment("api", proxy = true))
        assertRoundTrip(rig, deployments, GroupKind.DEPLOYMENT, demoDeployment("web", proxy = false))
        assertRoundTrip(rig, deployments, GroupKind.DEPLOYMENT, EditFixtures.deployment())
        assertRoundTrip(rig, secrets, GroupKind.SECRET, EditFixtures.secret())
        assertRoundTrip(rig, configMaps, GroupKind.CONFIG_MAP, EditFixtures.configMap())
    }

    @Test
    fun stringsAYamlReaderCouldMisreadRoundTrip() = runTest {
        val rig = Rig()
        val tricky = listOf(
            "on", "off", "yes", "no", "y", "N", "true", "False", "null", "~", "", " ", " lead", "trail ", "0777", "0x1F", "0o17",
            "0b101", "1_000", "1e3", "1.20", ".5", "+1", "-0", "2024-01-01", "2024-01-01T10:00:00Z", "12:30:45", "<<", "=", "*", "&a",
            "!tag", "%pct", "@at", "`tick", "#hash", "a #b", "- dash", "-", "? q", ": colon", "key: value", "a:b", "[x]", "{y}", "'single'",
            "\"double\"", "back\\slash", "multi\nline", "trailing\n", "trailing\n\n", "\nleading", "tab\there", "cr\rlf", "bell\u0007",
            "bidi‮exe.txt", "zero​width", "bom\uFEFF", "nbsp ", "emoji 🚀", "ü ß é", "⟪masked not a token", "⟪⟫",
            "x".repeat(300), "very long line ".repeat(40),
        )
        val data = buildJsonObject { tricky.forEachIndexed { index, value -> put("k$index", value) } }
        val keys = buildJsonObject { tricky.forEachIndexed { index, value -> put("$value#$index", "v") } }
        assertRoundTrip(rig, configMaps, GroupKind.CONFIG_MAP, configMap("strings", data))
        assertRoundTrip(rig, configMaps, GroupKind.CONFIG_MAP, configMap("keys", keys))
        // In a Secret every one of them is a masked value and comes back from the cluster.
        assertRoundTrip(rig, secrets, GroupKind.SECRET, secret("tricky", data))
    }

    @Test
    @OptIn(ExperimentalSerializationApi::class)
    fun numbersNullsAndEmptyContainersRoundTrip() = runTest {
        val rig = Rig()
        val values = buildJsonObject {
            put("zero", JsonUnquotedLiteral("0"))
            put("negative", JsonUnquotedLiteral("-17"))
            put("max", JsonUnquotedLiteral("9223372036854775807"))
            put("min", JsonUnquotedLiteral("-9223372036854775808"))
            put("huge", JsonUnquotedLiteral("123456789012345678901234567890"))
            put("half", JsonUnquotedLiteral("0.5"))
            put("small", JsonUnquotedLiteral("1e-7"))
            put("large", JsonUnquotedLiteral("1e+21"))
            put("pi", JsonUnquotedLiteral("3.141592653589793"))
            put("t", JsonPrimitive(true))
            put("f", JsonPrimitive(false))
            put("nothing", JsonNull)
            put("emptyObject", JsonObject(emptyMap()))
            put("emptyList", JsonArray(emptyList()))
            put("nested", JsonArray(listOf(JsonArray(listOf(JsonArray(emptyList()), JsonObject(emptyMap()))), JsonNull)))
        }
        assertRoundTrip(rig, configMaps, GroupKind.CONFIG_MAP, withSpec("numbers", values))
    }

    @Test
    fun generatedTreesRoundTrip() = runTest {
        val rig = Rig()
        val random = Random(20261210)
        repeat(TREES) { index ->
            val spec = tree(random, depth = 0) as? JsonObject ?: JsonObject(mapOf("value" to tree(random, depth = 3)))
            assertRoundTrip(rig, configMaps, GroupKind.CONFIG_MAP, withSpec("gen-$index", spec))
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun tree(random: Random, depth: Int): JsonElement = when (if (depth >= 5) random.nextInt(4) else random.nextInt(7)) {
        0 -> JsonPrimitive(text(random))
        1 -> JsonUnquotedLiteral(random.nextLong(-1_000_000_000_000, 1_000_000_000_000).toString())
        2 -> if (random.nextBoolean()) JsonPrimitive(random.nextBoolean()) else JsonNull
        3 -> JsonUnquotedLiteral(FLOATS[random.nextInt(FLOATS.size)])
        4, 5 -> JsonObject(List(random.nextInt(5)) { text(random).ifEmpty { "k" } + it to tree(random, depth + 1) }.toMap())
        else -> JsonArray(List(random.nextInt(4)) { tree(random, depth + 1) })
    }

    private fun text(random: Random): String =
        buildString { repeat(random.nextInt(12)) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    private fun withSpec(name: String, spec: JsonElement): KubeObject =
        KubeObject(JsonObject(configMap(name, JsonObject(emptyMap())).raw + ("spec" to spec)))

    private fun configMap(name: String, data: JsonObject): KubeObject = KubeObject(
        buildJsonObject {
            put("apiVersion", "v1")
            put("kind", "ConfigMap")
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

    private fun secret(name: String, data: JsonObject): KubeObject = KubeObject(
        JsonObject(configMap(name, data).raw + ("kind" to JsonPrimitive("Secret")) + ("type" to JsonPrimitive("Opaque"))),
    )

    /** A pod of the demo clusters: labels, an owner, a container with ports and a probe, and its status. */
    private fun demoPod(name: String, crashing: Boolean): KubeObject = EditFixtures.obj(
        """
        {"apiVersion":"v1","kind":"Pod","metadata":{"name":"$name","namespace":"shop","uid":"uid-$name","resourceVersion":"812",
        "creationTimestamp":"2026-12-03T09:58:00Z","labels":{"app":"api","pod-template-hash":"7d9f"},
        "ownerReferences":[{"apiVersion":"apps/v1","kind":"ReplicaSet","name":"api-7d9f","uid":"uid-api-7d9f","controller":true,
        "blockOwnerDeletion":true}]},
        "spec":{"containers":[{"name":"api","image":"registry.example.com/api:1.4.2","ports":[{"containerPort":8080,"protocol":"TCP"}],
        "resources":{"requests":{"cpu":"100m","memory":"128Mi"}},"readinessProbe":{"httpGet":{"path":"/healthz","port":8080},
        "periodSeconds":10}}],"restartPolicy":"Always","terminationGracePeriodSeconds":30,"nodeName":"node-1"},
        "status":{"phase":"Running","conditions":[{"type":"Ready","status":"${!crashing}",
        "lastTransitionTime":"2026-12-03T10:00:00Z"}],"containerStatuses":[{"name":"api","ready":${!crashing},
        "restartCount":${if (crashing) 7 else 0},"image":"registry.example.com/api:1.4.2",
        "state":${if (crashing) WAITING else RUNNING}}],
        "podIP":"10.42.0.17","startTime":"2026-12-03T09:58:00Z"}}
        """.trimIndent(),
    )

    /** A deployment of the demo clusters, with the proxy sidecar of `api`. */
    private fun demoDeployment(app: String, proxy: Boolean): KubeObject = EditFixtures.obj(
        """
        {"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"$app","namespace":"shop","uid":"uid-$app",
        "resourceVersion":"900","generation":3,"labels":{"app":"$app"},
        "annotations":{"deployment.kubernetes.io/revision":"3"}},
        "spec":{"replicas":${if (proxy) 2 else 1},"selector":{"matchLabels":{"app":"$app"}},
        "strategy":{"type":"RollingUpdate","rollingUpdate":{"maxSurge":"25%","maxUnavailable":"25%"}},
        "template":{"metadata":{"labels":{"app":"$app"}},"spec":{"containers":[
        {"name":"$app","image":"registry.example.com/$app:1.4.2","env":[{"name":"MODE","value":"on"},{"name":"PORT","value":"8080"}]}
        ${if (proxy) ",{\"name\":\"proxy\",\"image\":\"registry.example.com/proxy:2.1\",\"args\":[\"--port\",\"0777\"]}" else ""}]}}},
        "status":{"observedGeneration":3,"replicas":${if (proxy) 2 else 1},"readyReplicas":1,
        "conditions":[{"type":"Available","status":"True","reason":"MinimumReplicasAvailable"}]}}
        """.trimIndent(),
    )

    private companion object {
        const val TREES = 300
        const val WAITING = "{\"waiting\":{\"reason\":\"CrashLoopBackOff\",\"message\":\"back-off 5m0s restarting failed container\"}}"
        const val RUNNING = "{\"running\":{\"startedAt\":\"2026-12-03T10:00:00Z\"}}"

        /** Floats as Go's `encoding/json` writes them, which is how an API server sends every number. */
        val FLOATS = listOf("0.1", "2.5", "-3.75", "1e-7", "1.5e-10", "1e+21", "123456.789", "100.25")

        /** Letters, YAML indicators, escapes and characters a viewer must not show raw. */
        const val ALPHABET = "abcXYZ019 -:#&*!|>'\"%@`,[]{}?\\\n\t\u0000‮​é⟪⟫"
    }
}
