package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.core.Sha256Fingerprint
import io.github.johnnycube.kubekmp.core.TableColumn
import io.github.johnnycube.kubekmp.core.TableRow
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.port.SecureRandomBytes
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Objects and tables as an API server sends them, built by hand so each test states the fields it relies on. */
internal object KubeFixtures {
    private val VERBS = setOf("get", "list", "watch", "create", "update", "patch", "delete")

    val PODS = ResourceType(
        GroupVersionKind(GroupKind("", "Pod"), "v1"),
        "pods",
        namespaced = true,
        verbs = VERBS,
        subresources = setOf("log", "status"),
    )
    val SECRETS = ResourceType(GroupVersionKind(GroupKind("", "Secret"), "v1"), "secrets", namespaced = true, verbs = VERBS)
    val DEPLOYMENTS = ResourceType(
        GroupVersionKind(GroupKind("apps", "Deployment"), "v1"),
        "deployments",
        namespaced = true,
        verbs = VERBS,
        subresources = setOf("scale", "status"),
    )
    val CATALOG = KindCatalog(listOf(PODS, SECRETS, DEPLOYMENTS))

    val POD_COLUMNS = listOf(
        TableColumn("Name", "string", "name"),
        TableColumn("Ready", "string"),
        TableColumn("Status", "string"),
        TableColumn("Restarts", "integer"),
        TableColumn("Age", "string"),
    )

    fun pod(
        name: String,
        namespace: String = "team-a",
        phase: String = "Running",
        ready: Boolean = true,
        restarts: Int = 0,
        labels: Map<String, String> = mapOf("app" to "web"),
        owner: String? = "web-7d9f",
        uid: String = "uid-$name",
        resourceVersion: String = "1",
    ): KubeObject = KubeObject(
        buildJsonObject {
            put("apiVersion", "v1")
            put("kind", "Pod")
            putJsonObject("metadata") {
                put("name", name)
                put("namespace", namespace)
                put("uid", uid)
                put("resourceVersion", resourceVersion)
                put("creationTimestamp", "2026-12-01T08:00:00Z")
                putJsonObject("labels") { labels.forEach { (key, value) -> put(key, value) } }
                if (owner != null) {
                    putJsonArray("ownerReferences") {
                        add(
                            buildJsonObject {
                                put("apiVersion", "apps/v1")
                                put("kind", "ReplicaSet")
                                put("name", owner)
                                put("uid", "uid-$owner")
                                put("controller", true)
                            },
                        )
                    }
                }
                putJsonArray("managedFields") { add(buildJsonObject { put("manager", "kubectl") }) }
            }
            putJsonObject("spec") { putJsonArray("containers") { add(buildJsonObject { put("name", "app") }) } }
            putJsonObject("status") {
                put("phase", phase)
                putJsonArray("conditions") {
                    add(
                        buildJsonObject {
                            put("type", "Ready")
                            put("status", if (ready) "True" else "False")
                        },
                    )
                }
                putJsonArray("containerStatuses") {
                    add(
                        buildJsonObject {
                            put("name", "app")
                            put("ready", ready)
                            put("restartCount", restarts)
                            putJsonObject("state") { putJsonObject("running") { put("startedAt", "2026-12-01T08:00:05Z") } }
                        },
                    )
                }
            }
        },
    )

    fun podRow(pod: KubeObject): TableRow {
        val restarts = pod.raw["status"].let { it as JsonObject }["containerStatuses"].let { it as JsonArray }
            .sumOf { ((it as JsonObject)["restartCount"] as JsonPrimitive).content.toInt() }
        val phase = ((pod.raw["status"] as JsonObject)["phase"] as JsonPrimitive).content
        return TableRow(
            cells = listOf<JsonElement>(
                JsonPrimitive(pod.name),
                JsonPrimitive("1/1"),
                JsonPrimitive(phase),
                JsonPrimitive(restarts),
                JsonPrimitive("4d"),
            ),
            obj = pod,
        )
    }

    fun secret(name: String, namespace: String = "team-a", value: String = "c3VwZXJzZWNyZXQ="): KubeObject = KubeObject(
        buildJsonObject {
            put("apiVersion", "v1")
            put("kind", "Secret")
            putJsonObject("metadata") {
                put("name", name)
                put("namespace", namespace)
                put("uid", "uid-$name")
                put("resourceVersion", "7")
                putJsonObject("annotations") {
                    put("kubectl.kubernetes.io/last-applied-configuration", """{"data":{"password":"$value"}}""")
                    put("team", "payments")
                }
                putJsonArray("managedFields") { add(buildJsonObject { put("manager", "kubectl") }) }
            }
            put("type", "Opaque")
            putJsonObject("data") { put("password", value) }
            putJsonObject("stringData") { put("token", "plain-$value") }
        },
    )

    /**
     * The process's masking for tests: fingerprints under a fixed key, over a hash that is not SHA-256 but tells test
     * values apart, and nonces that differ for every opening.
     */
    fun editMasking(): EditMasking {
        var next = 0
        val random = SecureRandomBytes { count -> ByteArray(count) { (next++).toByte() } }
        return EditMasking(MaskFingerprints(FakeSha256, SecureRandomBytes { count -> ByteArray(count) { 7 } }), random)
    }

    fun apiError(code: Int, reason: String = "Failure", message: String = "denied"): KubeException.Api =
        KubeException.Api(KubeStatus(code = code, status = "Failure", reason = reason, message = message))

    fun unreachable(): KubeException.Transport = KubeException.Transport(TransportFailure.Unreachable)

    /** A fingerprint made of one repeated byte, so tests can tell fingerprints apart at a glance. */
    fun sha(byte: Int): Sha256Fingerprint = Sha256Fingerprint.parse(byte.toString(16).padStart(2, '0').repeat(32))

    fun caChanged(presented: List<Sha256Fingerprint>, pinned: Int = 1): KubeException.Transport =
        KubeException.Transport(TransportFailure.CaChanged(setOf(sha(pinned)), presented))
}
