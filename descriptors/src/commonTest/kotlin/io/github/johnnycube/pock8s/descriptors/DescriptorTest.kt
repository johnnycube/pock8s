package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

internal val kustomization = json(
    """
    {
      "apiVersion": "kustomize.toolkit.fluxcd.io/v1",
      "kind": "Kustomization",
      "metadata": {"name": "apps", "namespace": "flux-system", "uid": "uid-apps", "annotations": {"example.com/owner": "platform"}},
      "spec": {"sourceRef": {"kind": "GitRepository", "name": "fleet"}, "suspend": false, "interval": "10m"},
      "status": {
        "lastAppliedRevision": "main@sha1:abc",
        "conditions": [
          {"type": "Reconciling", "status": "False"},
          {"type": "Ready", "status": "True", "reason": "ReconciliationSucceeded"}
        ],
        "inventory": {"entries": [{"id": "shop_api_apps_Deployment", "v": "v1"}, {"id": "shop_api__Service", "v": "v1"}]}
      }
    }
    """.trimIndent(),
)

class JsonPathTest {
    private fun text(path: String) = JsonPath.parse(path).firstText(kustomization)

    @Test
    fun readsChildFields() {
        assertEquals("apps", text(".metadata.name"))
        assertEquals("apps", text("metadata.name"))
        assertEquals("apps", text("{.metadata.name}"))
        assertEquals("apps", text("$.metadata.name"))
        assertEquals("false", text(".spec.suspend"))
        assertNull(text(".spec.missing.deeper"))
    }

    @Test
    fun readsIndexesAndWildcards() {
        assertEquals("Reconciling", text(".status.conditions[0].type"))
        assertEquals("Ready", text(".status.conditions[-1].type"))
        assertNull(text(".status.conditions[9].type"))
        val ids = JsonPath.parse(".status.inventory.entries[*].id").evaluate(kustomization)
        assertEquals(listOf("shop_api_apps_Deployment", "shop_api__Service"), ids.map { (it as JsonPrimitive).content })
    }

    @Test
    fun filtersLikeKubectl() {
        assertEquals("True", text(""".status.conditions[?(@.type=="Ready")].status"""))
        assertEquals("True", text(""".status.conditions[?(@.type=='Ready')].status"""))
        assertEquals("Reconciling", text(""".status.conditions[?(@.type!="Ready")].type"""))
        assertEquals("ReconciliationSucceeded", text(".status.conditions[?(@.reason)].reason"))
        assertNull(text(""".status.conditions[?(@.type=="Stalled")].status"""))
    }

    @Test
    fun readsKeysWithDotsAndSlashes() {
        assertEquals("platform", text(".metadata.annotations['example.com/owner']"))
        assertEquals("platform", text(""".metadata.annotations["example.com/owner"]"""))
        assertEquals("platform", text(""".metadata.annotations.example\.com/owner"""))
    }

    @Test
    fun nonPrimitivesAreNotText() {
        assertNull(text(".spec.sourceRef"))
        assertTrue(JsonPath.parse(".spec.sourceRef").first(kustomization) is JsonObject)
    }

    @Test
    fun rejectsWhatItDoesNotSupport() {
        assertFailsWith<JsonPathException> { JsonPath.parse("") }
        assertFailsWith<JsonPathException> { JsonPath.parse("..name") }
        assertFailsWith<JsonPathException> { JsonPath.parse(".a[") }
        assertFailsWith<JsonPathException> { JsonPath.parse(".a[1:2]") }
        assertFailsWith<JsonPathException> { JsonPath.parse(".a[?(x==1)]") }
    }
}

internal val descriptorJson = json(
    """
    {
      "apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1",
      "kind": "ResourceDescriptor",
      "metadata": {"name": "flux-kustomization"},
      "spec": {
        "match": {"group": "kustomize.toolkit.fluxcd.io", "kind": "Kustomization"},
        "aliases": ["ks"],
        "drill": {"inventory": ".status.inventory.entries"},
        "columns": [
          {"name": "Ready", "path": ".status.conditions[?(@.type==\"Ready\")].status", "as": "status"},
          {"name": "Revision", "path": ".status.lastAppliedRevision"},
          {"name": "Suspended", "path": ".spec.suspend", "as": "flag"}
        ],
        "health": {
          "healthy": {"path": ".status.conditions[?(@.type==\"Ready\")].status", "equals": "True"},
          "failed": {"anyOf": [
            {"path": ".status.conditions[?(@.type==\"Stalled\")].status", "equals": "True"},
            {"path": ".status.conditions[?(@.type==\"Ready\")].status", "equals": "False"}
          ]},
          "paused": {"path": ".spec.suspend", "equals": true}
        },
        "relations": [
          {"name": "Source", "ref": ".spec.sourceRef", "kinds": [{"group": "source.toolkit.fluxcd.io", "kind": "GitRepository"}]},
          {"name": "Inventory", "fluxInventory": ".status.inventory.entries", "kinds": [{"group": "apps", "kind": "Deployment"}]}
        ],
        "actions": [
          {
            "id": "reconcile",
            "label": "Reconcile",
            "call": {"verb": "patch", "type": "merge"},
            "body": {"metadata": {"annotations": {"reconcile.fluxcd.io/requestedAt": "{{ now }}"}}}
          },
          {
            "id": "suspend",
            "label": "Suspend",
            "when": {"path": ".spec.suspend", "notEquals": true},
            "call": {"verb": "patch", "type": "merge"},
            "body": {"spec": {"suspend": true}}
          },
          {
            "id": "resume",
            "label": "Resume",
            "when": {"path": ".spec.suspend", "equals": true},
            "call": {"verb": "patch", "type": "merge"},
            "body": {"spec": {"suspend": false}}
          }
        ]
      }
    }
    """.trimIndent(),
)

class DescriptorParserTest {
    private val descriptor = DescriptorParser.parse(descriptorJson, DescriptorOrigin.BUILT_IN)

    @Test
    fun readsTheWholeDescriptor() {
        assertEquals("flux-kustomization", descriptor.name)
        assertEquals(GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization"), descriptor.match)
        assertEquals(listOf("ks"), descriptor.aliases)
        assertEquals(DescriptorDrill.Inventory(JsonPath.parse(".status.inventory.entries")), descriptor.drill)
        assertEquals(DrillTarget.ManagedObjects, descriptor.drill?.target)
        assertEquals(listOf(ColumnFormat.STATUS, ColumnFormat.TEXT, ColumnFormat.FLAG), descriptor.columns.map { it.format })
        assertEquals(listOf("Source", "Inventory"), descriptor.relations.map { it.name })
        assertEquals(listOf("reconcile", "suspend", "resume"), descriptor.actions.map { it.id })
    }

    @Test
    fun healthRulesAreOrderedByAttentionNotByFileOrder() {
        assertEquals(
            listOf(HealthState.SUSPENDED, HealthState.FAILED, HealthState.HEALTHY),
            descriptor.health.map { it.state },
        )
    }

    private fun broken(edit: (MutableMap<String, JsonElement>) -> Unit): JsonObject {
        val spec = (descriptorJson.getValue("spec") as JsonObject).toMutableMap()
        edit(spec)
        return JsonObject(descriptorJson + ("spec" to JsonObject(spec)))
    }

    private fun failure(json: JsonObject): String =
        assertFailsWith<DescriptorException> { DescriptorParser.parse(json, DescriptorOrigin.BUILT_IN) }.message!!

    @Test
    fun reportsProblemsWithTheFieldTheyConcern() {
        val wrongVersion = JsonObject(descriptorJson + ("apiVersion" to JsonPrimitive("v1")))
        assertTrue(failure(wrongVersion).contains("apiVersion"))

        val badPath = broken { it["columns"] = Json.parseToJsonElement("""[{"name":"X","path":".a[1:2]"}]""") }
        assertTrue(failure(badPath).contains("spec.columns[0].path"))

        val badState = broken { it["health"] = Json.parseToJsonElement("""{"great":{"path":".a","equals":"b"}}""") }
        assertTrue(failure(badState).contains("spec.health.great"))

        val patchWithoutType = broken {
            it["actions"] = Json.parseToJsonElement("""[{"id":"a","label":"A","call":{"verb":"patch"},"body":{}}]""")
        }
        assertTrue(failure(patchWithoutType).contains("call.type"))

        val scripted = broken {
            it["actions"] = Json.parseToJsonElement("""[{"id":"a","label":"A","call":{"verb":"exec"},"body":{}}]""")
        }
        assertTrue(failure(scripted).contains("call.verb"))

        val duplicateIds = broken {
            it["actions"] = Json.parseToJsonElement(
                """[{"id":"a","label":"A","call":{"verb":"delete"}},{"id":"a","label":"B","call":{"verb":"delete"}}]""",
            )
        }
        val duplicate = assertFailsWith<DescriptorException> { DescriptorParser.parse(duplicateIds, DescriptorOrigin.BUILT_IN) }
        assertEquals("spec.actions[1].id" to Code.DUPLICATE, duplicate.field to duplicate.why.code)
    }
}

class DescriptorEngineTest {
    private val descriptor = DescriptorParser.parse(descriptorJson, DescriptorOrigin.BUILT_IN)

    private fun with(suspend: Boolean? = null, ready: String? = null): ObjectDocument {
        var text = kustomization.toString()
        if (suspend != null) text = text.replace("\"suspend\":false", "\"suspend\":$suspend")
        if (ready != null) text = text.replace("\"type\":\"Ready\",\"status\":\"True\"", "\"type\":\"Ready\",\"status\":\"$ready\"")
        return ObjectDocument(json(text))
    }

    private val object0 = ObjectDocument(kustomization)

    private fun plan(id: String, obj: ObjectDocument = object0, now: String = "2026-12-04T20:00:00Z"): PlannedCall =
        assertIs<PlanResult.Planned>(DescriptorEngine.plan(descriptor, descriptor.actions.first { it.id == id }, obj, now)).call

    @Test
    fun rendersCells() {
        assertEquals(listOf("True", "main@sha1:abc", "false"), DescriptorEngine.cells(descriptor, object0))
        assertEquals(listOf("", "", ""), DescriptorEngine.cells(descriptor, ObjectDocument(json("{}"))))
    }

    @Test
    fun evaluatesHealthWithSuspendedFirst() {
        assertEquals(HealthState.HEALTHY, DescriptorEngine.health(descriptor, object0))
        assertEquals(HealthState.FAILED, DescriptorEngine.health(descriptor, with(ready = "False")))
        assertEquals(HealthState.SUSPENDED, DescriptorEngine.health(descriptor, with(suspend = true, ready = "False")))
        // No rule matches: the generic tier decides.
        assertNull(DescriptorEngine.health(descriptor, with(ready = "Unknown")))
    }

    @Test
    fun offersOnlyActionsThatMakeSense() {
        assertEquals(listOf("reconcile", "suspend"), DescriptorEngine.availableActions(descriptor, object0).map { it.id })
        assertEquals(listOf("reconcile", "resume"), DescriptorEngine.availableActions(descriptor, with(suspend = true)).map { it.id })
        // A missing field counts as not suspended.
        val empty = ObjectDocument(json("{}"))
        assertEquals(listOf("reconcile", "suspend"), DescriptorEngine.availableActions(descriptor, empty).map { it.id })
    }

    @Test
    fun plansTheExactCall() {
        val call = plan("reconcile")
        assertEquals(ApiCallSpec.Verb.PATCH, call.verb)
        assertEquals(PatchType.MERGE, call.patchType)
        assertEquals(GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization"), call.target)
        assertEquals("flux-system", call.namespace)
        assertEquals("apps", call.name)
        assertEquals(
            """{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"2026-12-04T20:00:00Z"},"uid":"uid-apps"}}""",
            call.body,
        )
        assertEquals("""{"spec":{"suspend":true},"metadata":{"uid":"uid-apps"}}""", plan("suspend").body)
    }

    @Test
    fun theGuardRequestIsTheRenderedCall() {
        val request = plan("suspend").request
        assertEquals(ActionVerb.PATCH, request.verb)
        assertEquals(GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization"), request.target)
        assertEquals("flux-system", request.namespace)
        assertEquals(listOf("apps"), request.names)
        assertEquals("""{"spec":{"suspend":true},"metadata":{"uid":"uid-apps"}}""", request.body)
        // A patch of a custom kind is wide until someone reviewed what it does (security review M4).
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request, production = false))
    }
}
