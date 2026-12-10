package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.assertIs

/** Objects as an API server sends them for the edit tests, with their `managedFields`, and a rig around the port. */
internal object EditFixtures {
    private val VERBS = setOf("get", "list", "watch", "create", "update", "patch", "delete")

    val CONFIG_MAPS = ResourceType(GroupVersionKind(GroupKind.CONFIG_MAP, "v1"), "configmaps", namespaced = true, verbs = VERBS)
    val EVENTS = ResourceType(
        GroupVersionKind(GroupKind("events.k8s.io", "Event"), "v1"),
        "events",
        namespaced = true,
        verbs = setOf("get", "list", "watch", "create", "delete"),
    )
    val CATALOG = KindCatalog(KubeFixtures.CATALOG.types + CONFIG_MAPS + EVENTS)

    val SECRETS_RESOURCE = GroupVersionResource("", "v1", "secrets")
    val CONFIG_MAPS_RESOURCE = GroupVersionResource("", "v1", "configmaps")
    val DEPLOYMENTS_RESOURCE = GroupVersionResource("apps", "v1", "deployments")

    val SECRET_REF = ObjectRef(GroupKind.SECRET, "team-a", "db")
    val CONFIG_MAP_REF = ObjectRef(GroupKind.CONFIG_MAP, "team-a", "settings")
    val DEPLOYMENT_REF = ObjectRef(GroupKind.DEPLOYMENT, "team-a", "web")

    /** The values no domain object or text may hold: the base64 of the Secret's values, their plain text, the copy. */
    const val PASSWORD = "c3VwZXJzZWNyZXQ="
    const val PASSWORD_PLAIN = "supersecret"
    const val USER = "YWRtaW4="
    const val APPLIED_MARK = "applied-copy-of-the-password"
    const val APPLIED_KEY = "kubectl.kubernetes.io/last-applied-configuration"

    fun obj(json: String): KubeObject = KubeObject(Json.parseToJsonElement(json).jsonObject)

    fun secret(resourceVersion: String = "41", password: String = PASSWORD, uid: String = "uid-db"): KubeObject = obj(
        """
        {"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a","uid":"$uid",
        "resourceVersion":"$resourceVersion","creationTimestamp":"2026-12-01T08:00:00Z",
        "labels":{"team":"payments"},
        "annotations":{"kubectl.kubernetes.io/last-applied-configuration":"{\"data\":{\"password\":\"$APPLIED_MARK\"}}\n","owner":"ops"},
        "managedFields":[{"manager":"kubectl-client-side-apply","operation":"Update","apiVersion":"v1",
        "time":"2026-12-01T08:00:00Z","fieldsType":"FieldsV1","fieldsV1":{"f:data":{".":{},"f:password":{},"f:user":{}},
        "f:metadata":{"f:annotations":{".":{},"f:kubectl.kubernetes.io/last-applied-configuration":{},"f:owner":{}},
        "f:labels":{".":{},"f:team":{}}},"f:type":{}}}]},
        "data":{"password":"$password","user":"$USER"},"type":"Opaque"}
        """.trimIndent(),
    )

    fun configMap(resourceVersion: String = "7", lastApplied: Boolean = true): KubeObject = obj(
        """
        {"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"team-a","uid":"uid-settings",
        "resourceVersion":"$resourceVersion",
        ${if (lastApplied) "\"annotations\":{\"$APPLIED_KEY\":\"{\\\"data\\\":{\\\"mode\\\":\\\"on\\\"}}\\n\"}," else ""}
        "managedFields":[{"manager":"kubectl","operation":"Update","apiVersion":"v1","time":"2026-12-02T09:00:00Z",
        "fieldsType":"FieldsV1","fieldsV1":{"f:data":{".":{},"f:mode":{},"f:umask":{}}}}]},
        "data":{"mode":"on","umask":"0777","ratio":"1e3","empty":""}}
        """.trimIndent(),
    )

    fun deployment(resourceVersion: String = "300"): KubeObject = obj(
        """
        {"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"team-a","uid":"uid-web",
        "resourceVersion":"$resourceVersion","generation":4,
        "managedFields":[
        {"manager":"kubectl-client-side-apply","operation":"Update","apiVersion":"apps/v1","time":"2026-12-01T08:00:00Z",
        "fieldsType":"FieldsV1","fieldsV1":{"f:spec":{"f:replicas":{},"f:template":{"f:spec":{"f:containers":{
        "k:{\"name\":\"web\"}":{".":{},"f:image":{},"f:name":{},"f:ports":{".":{},
        "k:{\"containerPort\":80,\"protocol\":\"TCP\"}":{".":{},"f:containerPort":{},"f:protocol":{}}}},
        "k:{\"name\":\"proxy\"}":{".":{},"f:image":{},"f:name":{}}}}}}}},
        {"manager":"kube-controller-manager","operation":"Update","apiVersion":"apps/v1","time":"2026-12-03T10:00:00Z",
        "fieldsType":"FieldsV1","fieldsV1":{"f:status":{"f:replicas":{}}},"subresource":"status"}]},
        "spec":{"replicas":2,"selector":{"matchLabels":{"app":"web"}},"template":{"metadata":{"labels":{"app":"web"}},
        "spec":{"containers":[{"name":"web","image":"registry.example.com/web:1.4.2",
        "ports":[{"containerPort":80,"protocol":"TCP"}],"resources":{"limits":{"cpu":"500m","memory":"256Mi"}}},
        {"name":"proxy","image":"registry.example.com/proxy:2.1"}]}}},
        "status":{"replicas":2,"readyReplicas":2}}
        """.trimIndent(),
    )

    /** [obj] without `managedFields`, as compact JSON: what an unedited text must render to. */
    fun canonical(obj: KubeObject): String {
        val metadata = obj.raw.getValue("metadata").jsonObject
        return JsonObject(obj.raw + ("metadata" to JsonObject(metadata - "managedFields"))).toString()
    }

    class Rig(val schema: SchemaReader = SchemaReader.None) {
        val client = FakeKubeClient()
        val masking = KubeFixtures.editMasking()
        val port = KubeEditPort(
            ClientHolder { client },
            FakeDiscoveryPort(DiscoveryState.Ready(CATALOG)),
            schema,
            masking,
            AuthContext.None,
            EmptyCoroutineContext,
        )

        /** The domain's factory as a test has it: the port makes bases and edits only with it. */
        val factory = TestWriteAuthority().edits

        suspend fun openOutcome(ref: ObjectRef): Outcome<EditBase> = port.open(ref, factory)

        suspend fun open(ref: ObjectRef): EditBase = assertIs<Outcome.Success<EditBase>>(openOutcome(ref)).value

        suspend fun prepare(base: EditBase, text: String): EditPreparation = port.prepare(base, text, factory)

        /** The rendered edit, body and all: the domain's [EditPreparation.Ready] keeps its body to the domain. */
        suspend fun ready(base: EditBase, text: String): Rendered.Body = assertIs<Rendered.Body>(port.rendered(base, text), text)

        suspend fun invalid(base: EditBase, text: String): EditPreparation.Invalid =
            assertIs<EditPreparation.Invalid>(prepare(base, text))
    }

    /** [text] with the one line that holds [marker] replaced by [line]. */
    fun replaceLine(text: String, marker: String, line: String): String {
        val lines = text.lines()
        val at = lines.indexOfFirst { marker in it }
        require(at >= 0) { "no line with $marker" }
        return lines.toMutableList().also { it[at] = line }.joinToString("\n")
    }

    fun lineOf(text: String, marker: String): String = text.lines().first { marker in it }

    fun removeLine(text: String, marker: String): String = text.lines().filterNot { marker in it }.joinToString("\n")
}
