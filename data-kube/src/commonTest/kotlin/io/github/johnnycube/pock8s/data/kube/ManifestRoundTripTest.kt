package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.Rig
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A manifest renders to the body kubectl sends for it (M4-8 design 4.2): the document as written, in its order, compact
 * JSON, with the namespace put in where it names none. Over fixed manifests, the demo objects without the server's
 * fields, and strings a YAML reader could take for something else.
 */
class ManifestRoundTripTest {
    @Test
    fun fixedManifestsRenderToTheBodiesKubectlSends() = runTest {
        val rig = Rig()
        val cases = listOf(
            """
            apiVersion: apps/v1
            kind: Deployment
            metadata:
              name: web
              labels:
                app: web
            spec:
              replicas: 2
              selector:
                matchLabels:
                  app: web
              template:
                metadata:
                  labels:
                    app: web
                spec:
                  containers:
                  - name: web
                    image: registry.example.com/web:1.4.2
                    ports:
                    - containerPort: 80
                    resources:
                      limits: {cpu: 500m, memory: 256Mi}
                    env:
                    - name: MODE
                      value: "on"
                    - name: RATIO
                      value: "1e3"
            """ to
                """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"team-a","labels":{"app":"web"}},""" +
                """"spec":{"replicas":2,"selector":{"matchLabels":{"app":"web"}},"template":{"metadata":{"labels":{"app":"web"}},""" +
                """"spec":{"containers":[{"name":"web","image":"registry.example.com/web:1.4.2","ports":[{"containerPort":80}],""" +
                """"resources":{"limits":{"cpu":"500m","memory":"256Mi"}},"env":[{"name":"MODE","value":"on"},{"name":"RATIO","value":"1e3"}]}]}}}}""",
            """
            apiVersion: v1
            kind: Service
            metadata:
              name: web
              namespace: shop
            spec:
              type: ClusterIP
              ports:
              - port: 443
                targetPort: 8443
                protocol: TCP
              selector:
                app: web
            """ to
                """{"apiVersion":"v1","kind":"Service","metadata":{"name":"web","namespace":"shop"},"spec":{"type":"ClusterIP",""" +
                """"ports":[{"port":443,"targetPort":8443,"protocol":"TCP"}],"selector":{"app":"web"}}}""",
            """
            {"apiVersion": "v1", "kind": "ConfigMap", "metadata": {"name": "json"}, "data": {"a": "1", "b": "true"}}
            """ to
                """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"json","namespace":"team-a"},"data":{"a":"1","b":"true"}}""",
            """
            apiVersion: v1
            kind: Namespace
            metadata:
              name: shop
              labels:
                pod-security.kubernetes.io/enforce: restricted
            """ to
                """{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"shop","labels":{"pod-security.kubernetes.io/enforce":"restricted"}}}""",
        )
        for ((manifest, body) in cases) {
            val text = manifest.trimIndent() + "\n"
            assertEquals(body, rig.ready(text).body, text)
        }
    }

    /** The demo objects, as `kubectl get -o yaml` prints them without the server's fields, render to their own JSON. */
    @Test
    fun theDemoObjectsWithoutTheServersFieldsRoundTrip() = runTest {
        val rig = Rig()
        for (obj in listOf(EditFixtures.deployment(), EditFixtures.configMap(lastApplied = false))) {
            val manifest = withoutServerFields(obj)
            val text = KubeYaml.encode(manifest)
            assertEquals(manifest.toString(), rig.ready(text).body, text)
        }
    }

    @Test
    fun stringsAYamlReaderCouldMisreadRoundTrip() = runTest {
        val tricky = listOf(
            "on", "off", "yes", "no", "y", "N", "true", "False", "null", "~", "", " ", " lead", "trail ", "0777", "0x1F", "0o17",
            "0b101", "1_000", "1e3", "1.20", ".5", "+1", "-0", "2024-01-01", "2024-01-01T10:00:00Z", "12:30:45", "<<", "=", "*", "&a",
            "!tag", "%pct", "@at", "`tick", "#hash", "a #b", "- dash", "-", "? q", ": colon", "key: value", "a:b", "[x]", "{y}", "'single'",
            "\"double\"", "back\\slash", "multi\nline", "trailing\n", "trailing\n\n", "\nleading", "tab\there", "bidi\u202Eexe.txt",
            "zero\u200Bwidth", "nbsp\u00A0", "emoji 🚀", "ü ß é", "x".repeat(300),
        )
        val data = buildJsonObject {
            tricky.forEachIndexed { index, value -> put("k$index", value) }
        }
        val manifest = buildJsonObject {
            put("apiVersion", "v1")
            put("kind", "ConfigMap")
            put(
                "metadata",
                buildJsonObject {
                    put("name", "tricky")
                    put("namespace", "team-a")
                },
            )
            put("data", data)
        }
        val text = KubeYaml.encode(manifest)
        assertEquals(manifest.toString(), Rig().ready(text).body, text)
    }

    private fun withoutServerFields(obj: KubeObject): JsonObject {
        val metadata = obj.raw.getValue("metadata").jsonObject
        val kept = JsonObject(metadata.filterKeys { it !in ManifestChecks.SERVER_METADATA })
        return JsonObject(obj.raw.filterKeys { it != "status" }.mapValues { (key, value) -> if (key == "metadata") kept else value })
    }
}
