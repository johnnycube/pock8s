package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DeclaredCall
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/**
 * The 0.5 design's plants for actions (section 9, A4) on the engine and the parser: hostile descriptors that try a kind
 * outside the descriptor, a kind that grants rights, a status patch below T3, a lowering `risk`, template injection into
 * names, paths and JSON, and a user-sourced action. The domain checks the engine's requests again
 * (`DescriptorActionsTest`); the guard tiers them.
 */
class ActionPlantsTest {
    private fun descriptor(vararg actions: String, match: String = """{"group": "example.com", "kind": "Widget"}""") = """
        {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
         "metadata": {"name": "widget"}, "spec": {"match": $match, "actions": [${actions.joinToString()}]}}
    """.trimIndent()

    private fun load(text: String, origin: DescriptorOrigin = DescriptorOrigin.BUILT_IN) = DescriptorLoader.load(text, origin)

    private fun loaded(text: String) = assertIs<DescriptorLoadResult.Loaded>(load(text)).descriptor

    private fun problem(text: String, origin: DescriptorOrigin = DescriptorOrigin.BUILT_IN) =
        assertIs<DescriptorLoadResult.Failed>(load(text, origin)).problem

    private fun widget(name: String = "w1", namespace: String? = "shop") = ObjectDocument(
        Json.parseToJsonElement(
            """{"apiVersion": "example.com/v1", "kind": "Widget",
                "metadata": {"uid": "uid-$name", "name": ${Json.encodeToString(name)}${namespace?.let {
                ", \"namespace\": \"$it\""
            } ?: ""}}}""",
        ) as JsonObject,
    )

    private fun create(group: String, kind: String, name: String = "{{ name }}-{{ stamp }}") = """
        {"id": "make", "label": "Make", "call": {"verb": "create"}, "target": {"group": "$group", "version": "v1", "kind": "$kind"},
         "body": {"apiVersion": "${if (group.isEmpty()) "" else "$group/"}v1", "kind": "$kind", "metadata": {"name": "$name"}}}
    """.trimIndent()

    private fun plan(text: String, obj: ObjectDocument = widget(), now: String = NOW): PlanResult {
        val d = loaded(text)
        return DescriptorEngine.plan(d, d.actions.single(), obj, now)
    }

    /** `stamp` is `now` as 14 UTC digits, so a create can name its object. */
    @Test
    fun aCreateNamesItsObjectWithTheStamp() {
        val call = assertIs<PlanResult.Planned>(plan(descriptor(create("postgresql.cnpg.io", "Backup")))).call
        assertEquals("w1-20261222093000", call.name)
        assertEquals(listOf("w1-20261222093000"), call.request.names)
        assertEquals(ActionVerb.CREATE, call.request.verb)
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, RiskClassifier.classify(call.request, production = false))
        assertEquals("20261222093000", DescriptorEngine.stampOf(NOW))
        listOf("2026-12-22T09:30:00.5Z", "2026-12-22T09:30:00+01:00", "now", "").forEach {
            assertEquals(null, DescriptorEngine.stampOf(it), it)
        }
        // Without a stamp to fill in, nothing is rendered half.
        assertEquals(
            PlanResult.Refused(PlanRefusal.UNSUPPORTED_CALL),
            plan(descriptor(create("postgresql.cnpg.io", "Backup")), now = "now"),
        )
    }

    /**
     * `resourceVersion` is the version of the object read, so a merge patch that sets it is conditional: the server refuses
     * it (409) once the object changed. An object read without one renders nothing.
     */
    @Test
    fun aPatchCanBeBoundToTheVersionRead() {
        val bound = """
            {"id": "sync", "label": "Sync", "call": {"verb": "patch", "type": "merge"},
             "body": {"operation": {"sync": {}}, "metadata": {"resourceVersion": "{{ resourceVersion }}"}}}
        """.trimIndent()
        fun widgetAt(version: String?) = ObjectDocument(
            Json.parseToJsonElement(
                """{"apiVersion": "example.com/v1", "kind": "Widget", "metadata": {"uid": "uid-w1", "name": "w1", "namespace": "shop"""" +
                    (version?.let { ", \"resourceVersion\": \"$it\"" } ?: "") + "}}",
            ) as JsonObject,
        )
        val call = assertIs<PlanResult.Planned>(plan(descriptor(bound), widgetAt("4711"))).call
        assertEquals("""{"operation":{"sync":{}},"metadata":{"resourceVersion":"4711","uid":"uid-w1"}}""", call.body)
        assertEquals(PlanResult.Refused(PlanRefusal.OBJECT_UNREADABLE), plan(descriptor(bound), widgetAt(null)))
        assertEquals(PlanResult.Refused(PlanRefusal.OBJECT_UNREADABLE), plan(descriptor(bound), widgetAt("")))
    }

    /** The runtime renders `now` and `stamp` from one instant in whole seconds. */
    @Test
    fun theRuntimeFixesNowAndStampInWholeSeconds() {
        val runtime = DescriptorsRuntime()
        val tree = SourcedTree.Read("pack", 0, treeOf(descriptor(create("postgresql.cnpg.io", "Backup"))))
        runtime.load(listOf(tree), emptyList())
        val content =
            content(
                """{"apiVersion": "example.com/v1", "kind": "Widget", "metadata": {"name": "w1", "namespace": "shop", "uid": "uid-w1"}}""",
            )
        val plan = runtime.plan(GroupKind("example.com", "Widget"), "v1", "make", content, Instant.parse("2026-12-22T09:30:00.987Z"))
        assertEquals(listOf("w1-20261222093000"), assertIs<DescriptorPlan.Planned>(plan).request.names)
    }

    /** Plant: a name filled with `now` (colons) or left to `generateName` is refused, not sent. */
    @Test
    fun aCreateWithoutAValidNameIsRefused() {
        assertEquals(
            PlanResult.Refused(PlanRefusal.INVALID_NAME),
            plan(descriptor(create("example.com", "Backup", "{{ name }}-{{ now }}"))),
        )
        assertEquals(PlanResult.Refused(PlanRefusal.INVALID_NAME), plan(descriptor(create("example.com", "Backup", "Upper"))))
        val unnamed = """
            {"id": "make", "label": "Make", "call": {"verb": "create"}, "target": {"group": "example.com", "version": "v1", "kind": "Backup"},
             "body": {"apiVersion": "example.com/v1", "kind": "Backup", "metadata": {"generateName": "b-"}}}
        """.trimIndent()
        assertEquals(PlanResult.Refused(PlanRefusal.NO_NAME), plan(descriptor(unnamed)))
    }

    /** Plants: a RoleBinding create, a ClusterRole create, a ServiceAccount, a match on a binding with a patch. */
    @Test
    fun noActionWritesAKindThatGrantsRights() {
        val rbac = "rbac.authorization.k8s.io"
        for ((group, kind) in listOf(
            rbac to "RoleBinding",
            rbac to "Role",
            rbac to "ClusterRole",
            rbac to "ClusterRoleBinding",
            "" to "ServiceAccount",
        )) {
            for (origin in DescriptorOrigin.entries) {
                val refused = problem(descriptor(create(group, kind)), origin)
                assertEquals(Code.GRANTS_RIGHTS to "spec.actions[0].target", refused.code to refused.field, "$kind $origin")
            }
            val patch = """{"id": "p", "label": "P", "call": {"verb": "patch", "type": "merge"}, "body": {"subjects": []}}"""
            val onBinding = problem(descriptor(patch, match = """{"group": "$group", "kind": "$kind"}"""))
            assertEquals(Code.GRANTS_RIGHTS to "spec.actions[0]", onBinding.code to onBinding.field, kind)
        }
        // A descriptor of a binding without actions only reads it.
        loaded(descriptor(match = """{"group": "$rbac", "kind": "RoleBinding"}"""))
    }

    /**
     * Plants of the A4a review: an admission webhook or policy, an APIService, a CRD, a CSR change how the cluster works
     * for everyone; no action writes one, as a create's target or as the matched kind.
     */
    @Test
    fun noActionWritesAKindThatControlsTheCluster() {
        for ((group, kind) in listOf(
            "admissionregistration.k8s.io" to "MutatingWebhookConfiguration",
            "admissionregistration.k8s.io" to "ValidatingAdmissionPolicyBinding",
            "apiregistration.k8s.io" to "APIService",
            "apiextensions.k8s.io" to "CustomResourceDefinition",
            "certificates.k8s.io" to "CertificateSigningRequest",
        )) {
            for (origin in DescriptorOrigin.entries) {
                val refused = problem(descriptor(create(group, kind)), origin)
                assertEquals(Code.CONTROLS_THE_CLUSTER to "spec.actions[0].target", refused.code to refused.field, "$kind $origin")
            }
            val patch = """{"id": "p", "label": "P", "call": {"verb": "patch", "type": "merge"}, "body": {"metadata": {}}}"""
            val onIt = problem(descriptor(patch, match = """{"group": "$group", "kind": "$kind"}"""))
            assertEquals(Code.CONTROLS_THE_CLUSTER to "spec.actions[0]", onIt.code to onIt.field, kind)
        }
    }

    /**
     * The A4a review: a create is cluster-wide only when its target says `scope: Cluster`; it then goes out without a
     * namespace, and a body that names one is refused by the parser and, should one get through, by the engine.
     */
    @Test
    fun aClusterScopedCreateIsDeclaredAndHasNoNamespace() {
        val ring = """
            {"id": "make", "label": "Make", "call": {"verb": "create"},
             "target": {"group": "example.com", "version": "v1", "kind": "Ring", "scope": "Cluster"},
             "body": {"apiVersion": "example.com/v1", "kind": "Ring", "metadata": {"name": "{{ name }}-ring"}}}
        """.trimIndent()
        val call = assertIs<PlanResult.Planned>(plan(descriptor(ring))).call
        assertEquals(null, call.request.namespace)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(call.request, production = false))
        val namespaced = ring.replace(""""name": "{{ name }}-ring"""", """"name": "{{ name }}-ring", "namespace": "{{ namespace }}"""")
        val refused = problem(descriptor(namespaced))
        assertEquals(Code.NAMESPACE_ON_CLUSTER_KIND to "spec.actions[0].body.metadata.namespace", refused.code to refused.field)
        val badScope = problem(descriptor(ring.replace("\"Cluster\"", "\"Global\"")))
        assertEquals(Code.UNKNOWN_VALUE to "spec.actions[0].target.scope", badScope.code to badScope.field)
        // A namespaced create stays in the object's namespace.
        assertEquals("shop", assertIs<PlanResult.Planned>(plan(descriptor(create("postgresql.cnpg.io", "Backup")))).call.request.namespace)
    }

    /**
     * The A4a re-review: a patch carries the uid of the object it was rendered for, so the API server refuses one
     * recreated under its name (409) and the preview shows it: `metadata.uid` in a merge or strategic patch, a leading
     * `test` in a JSON patch. The tier is the same as without it; an object without a uid gets no patch; a scale goes
     * without (the channel reads the object before it).
     */
    @Test
    fun aPatchCarriesTheUidOfItsObject() {
        val merge = """{"id": "m", "label": "M", "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"suspend": true}}}"""
        val mergeCall = assertIs<PlanResult.Planned>(plan(descriptor(merge))).call
        assertEquals("""{"spec":{"suspend":true},"metadata":{"uid":"uid-w1"}}""", mergeCall.body)
        assertEquals(RiskTier.T0_READ, mergeCall.request.minimumTier, "no floor from the uid")
        val annotated = """{"id": "a", "label": "A", "call": {"verb": "patch", "type": "strategic"},
            "body": {"metadata": {"annotations": {"example.com/at": "{{ now }}"}}}}"""
        assertEquals(
            """{"metadata":{"annotations":{"example.com/at":"$NOW"},"uid":"uid-w1"}}""",
            assertIs<PlanResult.Planned>(plan(descriptor(annotated))).call.body,
        )
        val json = """{"id": "j", "label": "J", "call": {"verb": "patch", "type": "json"},
            "body": [{"op": "replace", "path": "/spec/size", "value": 1}]}"""
        val jsonCall = assertIs<PlanResult.Planned>(plan(descriptor(json))).call
        assertEquals(
            """[{"op":"test","path":"/metadata/uid","value":"uid-w1"},{"op":"replace","path":"/spec/size","value":1}]""",
            jsonCall.body,
        )
        assertEquals(RiskTier.T0_READ, jsonCall.request.minimumTier)
        val scale = """{"id": "s", "label": "S", "call": {"verb": "patch", "type": "merge", "subresource": "scale"},
            "body": {"spec": {"replicas": 0}}}"""
        assertEquals("""{"spec":{"replicas":0}}""", assertIs<PlanResult.Planned>(plan(descriptor(scale))).call.body)
        val noUid =
            ObjectDocument(
                Json.parseToJsonElement("""{"apiVersion": "example.com/v1", "kind": "Widget", "metadata": {"name": "w1"}}""") as JsonObject,
            )
        assertEquals(PlanResult.Refused(PlanRefusal.OBJECT_UNREADABLE), plan(descriptor(merge), obj = noUid))
    }

    /** The runtime lists each action with the call it declares, which the domain holds the rendered call to (A4a review). */
    @Test
    fun theCatalogCarriesEachActionsDeclaredCall() {
        val runtime = DescriptorsRuntime()
        val status = """{"id": "renew", "label": "Renew", "call": {"verb": "patch", "type": "merge", "subresource": "status"},
            "body": {"status": {}}}"""
        val scale = """{"id": "stop", "label": "Stop", "call": {"verb": "patch", "type": "merge", "subresource": "scale"},
            "body": {"spec": {"replicas": 0}}}"""
        runtime.load(
            listOf(SourcedTree.Read("pack", 0, treeOf(descriptor(status, scale, create("postgresql.cnpg.io", "Backup"))))),
            emptyList(),
        )
        val widget = GroupKind("example.com", "Widget")
        assertEquals(
            listOf(
                DeclaredCall(ActionVerb.PATCH, widget, "status", PatchType.MERGE),
                DeclaredCall(ActionVerb.SCALE, widget, "scale", PatchType.MERGE),
                DeclaredCall(ActionVerb.CREATE, GroupKind("postgresql.cnpg.io", "Backup")),
            ),
            runtime.catalog.value.entries.single().actions.map { it.call },
        )
    }

    /** Plants: a status patch tiered T2, `risk: T1` lowering a tier, a label or id changing the tier. */
    @Test
    fun aStatusPatchIsWideWhateverTheDescriptorSays() {
        val renew =
            """{"id": "noop", "label": "Harmless", "risk": "T1", "call": {"verb": "patch", "type": "merge", "subresource": "status"},
                        "body": {"status": {"conditions": [{"type": "Issuing", "status": "True"}]}}}"""
        val call = assertIs<PlanResult.Planned>(
            plan(
                descriptor(renew, match = """{"group": "apps", "kind": "Deployment"}"""),
                obj = ObjectDocument(
                    Json.parseToJsonElement(
                        """{"apiVersion": "apps/v1", "kind": "Deployment", "metadata": {"name": "api", "namespace": "shop", "uid": "uid-api"}}""",
                    ) as JsonObject,
                ),
            ),
        ).call
        assertEquals(ActionVerb.PATCH to "status", call.request.verb to call.request.subresource)
        for (production in listOf(false, true)) {
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(call.request, production))
        }
    }

    /**
     * Plant: template injection. A value from the object fills a string value only, as text: a name holding quotes and
     * braces cannot add a key, close the JSON or name another variable; keys, a JSON patch's `op` and `path` take no
     * placeholder at all.
     */
    @Test
    fun aTemplateFillsTextOnly() {
        val annotate = """{"id": "a", "label": "A", "call": {"verb": "patch", "type": "merge"},
                           "body": {"metadata": {"annotations": {"example.com/by": "{{ name }}"}}}}"""
        val hostile = "w\",\"spec\":{\"replicas\":0},\"x\":\"{{ namespace }}"
        val call = assertIs<PlanResult.Planned>(plan(descriptor(annotate), obj = widget(hostile))).call
        val body = Json.parseToJsonElement(checkNotNull(call.body)).jsonObject
        assertEquals(setOf("metadata"), body.keys)
        assertEquals(hostile, body["metadata"]!!.jsonObject["annotations"]!!.jsonObject["example.com/by"]!!.jsonPrimitive.content)
        val keyed = """{"id": "k", "label": "K", "call": {"verb": "patch", "type": "merge"}, "body": {"{{ name }}": 1}}"""
        assertEquals(Code.PLACEHOLDER_NOT_ALLOWED, problem(descriptor(keyed)).code)
        val pathed =
            """{"id": "j", "label": "J", "call": {"verb": "patch", "type": "json"}, "body": [{"op": "add", "path": "/spec/{{ name }}", "value": 1}]}"""
        assertEquals(
            Code.PLACEHOLDER_NOT_ALLOWED to "spec.actions[0].body[0].path",
            problem(descriptor(pathed)).let {
                it.code to it.field
            },
        )
        val opped =
            """{"id": "j", "label": "J", "call": {"verb": "patch", "type": "json"}, "body": [{"op": "{{ name }}", "path": "/spec", "value": 1}]}"""
        assertEquals(Code.PLACEHOLDER_NOT_ALLOWED, problem(descriptor(opped)).code)
        val reading =
            """{"id": "r", "label": "R", "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"t": "{{ metadata.uid }}"}}}"""
        assertEquals(Code.UNKNOWN_VARIABLE, problem(descriptor(reading)).code)
    }

    /** Plant: a kind outside the descriptor. A patch or a delete writes the matched kind only; a create says its target. */
    @Test
    fun aPatchOrDeleteCannotNameAnotherKind() {
        val other =
            """{"id": "d", "label": "D", "call": {"verb": "patch", "type": "merge"}, "target": {"group": "apps", "version": "v1", "kind": "Deployment"}, "body": {}}"""
        assertEquals(Code.TARGET_NOT_MATCH, problem(descriptor(other)).code)
        val call = assertIs<PlanResult.Planned>(
            plan(descriptor("""{"id": "s", "label": "S", "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {}}}""")),
        ).call
        assertEquals(GroupKind("example.com", "Widget") to listOf("w1"), call.request.target to call.request.names)
    }

    /** Plant: a user-sourced action. It loads as inert data, and the runtime never plans it. */
    @Test
    fun anImportedActionIsNeverPlanned() {
        val runtime = DescriptorsRuntime()
        val patch = """{"id": "p", "label": "P", "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {}}}"""
        val tree = SourcedTree.Read("pack", 0, treeOf(descriptor(patch)))
        runtime.load(emptyList(), listOf(tree))
        val content =
            content(
                """{"apiVersion": "example.com/v1", "kind": "Widget", "metadata": {"name": "w1", "namespace": "shop", "uid": "uid-w1"}}""",
            )
        val plan = runtime.plan(GroupKind("example.com", "Widget"), "v1", "p", content, Instant.parse(NOW))
        assertEquals(DescriptorPlan.Refused(PlanRefusal.NO_SUCH_ACTION), plan)
    }

    private fun content(text: String) = node(Json.parseToJsonElement(text)) as FieldNode.Fields

    private companion object {
        const val NOW = "2026-12-22T09:30:00Z"
    }
}
