package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A descriptor for `example.com/Widget` with the given spec fields, as JSON text. */
private fun widget(spec: String, match: String = """{"group": "example.com", "kind": "Widget"}""", name: String = "widget") = """
    {
      "apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1",
      "kind": "ResourceDescriptor",
      "metadata": {"name": "$name"},
      "spec": {"match": $match${if (spec.isBlank()) "" else ", $spec"}}
    }
""".trimIndent()

private fun actions(vararg actions: String) = """"actions": [${actions.joinToString()}]"""

private fun load(text: String, origin: DescriptorOrigin = DescriptorOrigin.BUILT_IN) = DescriptorLoader.load(text, origin)

private fun loaded(text: String, origin: DescriptorOrigin = DescriptorOrigin.BUILT_IN) =
    assertIs<DescriptorLoadResult.Loaded>(load(text, origin)).descriptor

private fun problem(text: String, origin: DescriptorOrigin = DescriptorOrigin.BUILT_IN) =
    assertIs<DescriptorLoadResult.Failed>(load(text, origin)).problem

private val widgetObject = ObjectDocument(
    json(
        """
        {"apiVersion": "example.com/v1", "kind": "Widget",
         "metadata": {"name": "w1", "namespace": "shop", "uid": "uid-w1", "finalizers": ["example.com/cleanup"],
                      "ownerReferences": [{"kind": "Thing", "name": "t", "controller": true}]},
         "spec": {"replicas": 2}}
        """.trimIndent(),
    ),
)

private fun planned(descriptor: ResourceDescriptor, id: String = descriptor.actions.first().id, obj: ObjectDocument = widgetObject) =
    assertIs<PlanResult.Planned>(DescriptorEngine.plan(descriptor, descriptor.actions.first { it.id == id }, obj, NOW)).call

private const val NOW = "2026-12-05T10:00:00Z"

private fun tier(call: PlannedCall, production: Boolean = false) = RiskClassifier.classify(call.request, production)

class ImportedDescriptorsTest {
    private val patch = """{"id": "touch", "label": "Touch", "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"x": 1}}}"""

    @Test
    fun importedDescriptorsKeepTheirActionsInertAndViewOnly() {
        val imported = loaded(widget(actions(patch)), DescriptorOrigin.USER)
        assertTrue(imported.actions.isEmpty(), "nothing an imported descriptor declares can run")
        assertEquals(listOf(InertAction("touch", "PATCH merge: {\"spec\":{\"x\":1}}")), imported.inertActions)
        assertTrue(DescriptorEngine.availableActions(imported, widgetObject).isEmpty())
        assertEquals(1, loaded(widget(actions(patch))).actions.size)
        assertTrue(loaded(widget(actions(patch))).inertActions.isEmpty())
    }

    @Test
    fun anImportedActionIsCheckedByTheSameRulesAsABuiltInOne() {
        val scripted = """{"id": "x", "label": "X", "call": {"verb": "exec"}}"""
        assertEquals("spec.actions[0].call.verb", problem(widget(actions(scripted)), DescriptorOrigin.USER).field)
        val secret = """{"id": "x", "label": "X", "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"t": "{{ secret }}"}}}"""
        assertEquals("spec.actions[0].body.spec.t", problem(widget(actions(secret)), DescriptorOrigin.USER).field)
    }

    @Test
    fun descriptorsForCoreSecretsAreRefused() {
        val spellings = listOf("", "core", "Core", " CORE ").flatMap { group -> listOf("Secret", "secret", "SECRET").map { group to it } }
        for ((group, kind) in spellings) {
            val match = """{"group": "$group", "kind": "$kind"}"""
            // A padded group is no DNS name and refused as such (A1 review, M2); every other spelling as a Secret.
            val expected = if (group.isBlank() ||
                group.trim() == group
            ) {
                "spec.match" to Code.SECRET_MATCH
            } else {
                "spec.match.group" to Code.NOT_GROUP
            }
            for (origin in DescriptorOrigin.entries) {
                val refused = problem(widget("", match), origin)
                assertEquals(expected, refused.field to refused.code, match)
            }
        }
        // A Secret target is refused the same way, for every spelling of the core group.
        for (group in listOf("", "core", "Core")) {
            val target = """"target": {"group": "$group", "version": "v1", "kind": "Secret"}"""
            val create = actions("""{"id": "c", "label": "C", "call": {"verb": "create"}, $target, "body": {}}""")
            assertEquals("spec.actions[0].target", problem(widget(create)).field, group)
        }
        // Another group's Secret kind is not a core Secret.
        loaded(widget("", """{"group": "example.com", "kind": "Secret"}"""))
    }

    @Test
    fun onSecretsPathsSeeMetadataOnly() {
        val secret = ObjectDocument(
            json(
                """
                {"apiVersion": "v1", "kind": "Secret", "type": "Opaque",
                 "metadata": {"name": "db", "annotations": {"team": "a",
                   "kubectl.kubernetes.io/last-applied-configuration": "{\"data\":{\"password\":\"aHVudGVyMg==\"}}"}},
                 "data": {"password": "aHVudGVyMg=="}, "stringData": {"token": "hunter2"}}
                """.trimIndent(),
            ),
        )
        val text = secret.tree.toString()
        assertTrue("aHVudGVyMg" !in text && "hunter2" !in text, text)
        assertNull(JsonPath.parse(".data.password").firstText(secret.tree))
        assertEquals("a", JsonPath.parse(".metadata.annotations.team").firstText(secret.tree))
        assertEquals("db", secret.name)
    }
}

class TemplateRulesTest {
    private fun patchAction(body: String, type: String = "merge") =
        widget(actions("""{"id": "a", "label": "A", "call": {"verb": "patch", "type": "$type"}, "body": $body}"""))

    @Test
    fun onlyTheFixedVariablesExist() {
        loaded(patchAction("""{"metadata": {"annotations": {"at": "{{ now }}", "who": "{{name}}/{{ namespace }}"}}}"""))
        val unknown = problem(patchAction("""{"spec": {"token": "{{ secret.data.token }}"}}"""))
        assertEquals(Code.UNKNOWN_VARIABLE, unknown.code, unknown.toString())
        assertTrue("secret.data.token" in unknown.args[0], unknown.toString())
        assertEquals("spec.actions[0].body.spec.token", unknown.field)
        assertEquals("spec.actions[0].body.spec.x", problem(patchAction("""{"spec": {"x": "{{ now"}}""")).field)
        assertEquals("spec.actions[0].body.spec.x", problem(patchAction("""{"spec": {"x": "{{ {{ now }} }}"}}""")).field)
    }

    @Test
    fun aDescriptorWithAKeyPlaceholderIsRejected() {
        val keyed = problem(patchAction("""{"metadata": {"annotations": {"{{ name }}": "x"}}}"""))
        assertEquals(Code.PLACEHOLDER_NOT_ALLOWED, keyed.code, keyed.toString())
    }

    @Test
    fun jsonPatchLocationsAreLiteral() {
        val op = problem(patchAction("""[{"op": "{{ name }}", "path": "/spec/x", "value": 1}]""", "json"))
        assertEquals("spec.actions[0].body[0].op", op.field)
        val path = problem(patchAction("""[{"op": "add", "path": "/metadata/annotations/{{ name }}", "value": "x"}]""", "json"))
        assertEquals("spec.actions[0].body[0].path", path.field)
        assertEquals("spec.actions[0].body[0].path", problem(patchAction("""[{"op": "add", "path": "/a/~2", "value": 1}]""", "json")).field)
        assertEquals("spec.actions[0].body[0].op", problem(patchAction("""[{"op": "move", "path": "/a", "value": 1}]""", "json")).field)
        val from = problem(patchAction("""[{"op": "add", "path": "/a", "from": "/b", "value": 1}]""", "json"))
        assertEquals("spec.actions[0].body[0].from", from.field)
        loaded(patchAction("""[{"op": "add", "path": "/metadata/annotations/a.io~1at", "value": "{{ now }}"}]""", "json"))
    }

    @Test
    fun jsonPointersEscapeAndDecode() {
        assertEquals("a~0b~1c", JsonPointer.escape("a~b/c"))
        assertEquals(listOf("metadata", "annotations", "a/b"), JsonPointer.decode("/metadata/annotations/a~1b"))
        assertEquals(listOf("a~1"), JsonPointer.decode("/a~01"))
        assertNull(JsonPointer.decode("metadata"))
        assertNull(JsonPointer.decode("/a~"))
    }
}

class CallRulesTest {
    private fun action(json: String) = widget(actions(json))

    @Test
    fun subresourcesAreAllowListed() {
        fun on(subresource: String) =
            action("""{"id": "s", "label": "S", "call": {"verb": "patch", "type": "merge", "subresource": "$subresource"}, "body": {}}""")
        loaded(on("scale"))
        loaded(on("status"))
        for (bad in listOf("exec", "eviction", "proxy", "binding", "../secrets")) {
            val text = on(bad)
            assertEquals("spec.actions[0].call.subresource", problem(text).field, bad)
        }
    }

    @Test
    fun aCreateMustMatchItsExplicitTarget() {
        val target = """"target": {"group": "example.com", "version": "v1", "kind": "Backup"}"""
        val body = """
            {"apiVersion": "example.com/v1", "kind": "Backup", "metadata": {"name": "{{ name }}-now", "namespace": "{{ namespace }}"}}
        """
        fun create(target: String, body: String) = action("""{"id": "b", "label": "B", "call": {"verb": "create"}$target, "body": $body}""")
        loaded(create(", $target", body))
        assertEquals("spec.actions[0].target", problem(create("", body)).field)
        val wrongKind = body.replace("\"Backup\"", "\"ClusterRoleBinding\"")
        assertEquals("spec.actions[0].body.kind", problem(create(", $target", wrongKind)).field)
        val wrongGroup = body.replace("example.com/v1", "rbac.authorization.k8s.io/v1")
        assertEquals("spec.actions[0].body.apiVersion", problem(create(", $target", wrongGroup)).field)
        val secretTarget = """"target": {"group": "", "version": "v1", "kind": "Secret"}"""
        assertEquals("spec.actions[0].target", problem(create(", $secretTarget", "{}")).field)
    }

    @Test
    fun aPatchOrDeleteTargetsTheMatchedKind() {
        val other = """"target": {"group": "apps", "version": "v1", "kind": "Deployment"}"""
        assertEquals("spec.actions[0].target", problem(action("""{"id": "d", "label": "D", "call": {"verb": "delete"}, $other}""")).field)
        assertEquals("spec.actions[0].body", problem(action("""{"id": "d", "label": "D", "call": {"verb": "delete"}, "body": {}}""")).field)
    }

    @Test
    fun aCreatedObjectStaysInTheNamespace() {
        val target = """"target": {"group": "example.com", "version": "v1", "kind": "Backup"}"""
        val body = """{"apiVersion": "example.com/v1", "kind": "Backup", "metadata": {"name": "b", "namespace": "kube-system"}}"""
        val descriptor = loaded(action("""{"id": "b", "label": "B", "call": {"verb": "create"}, $target, "body": $body}"""))
        assertIs<PlanResult.Refused>(DescriptorEngine.plan(descriptor, descriptor.actions.single(), widgetObject, "now"))
    }
}

class ActionClassificationTest {
    private fun descriptor(vararg actions: String) = loaded(widget(actions(*actions)))

    @Test
    fun theTierComesFromTheCallNotFromTheLabel() {
        // Labelled harmless, but it deletes the object: a descriptor's delete carries no facts the domain read, so wide.
        val d = descriptor("""{"id": "refresh", "label": "Refresh", "call": {"verb": "delete"}}""")
        val call = planned(d)
        assertEquals(ActionVerb.DELETE, call.request.verb)
        assertEquals(null, call.request.change)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(call))
    }

    @Test
    fun touchingFinalizersOrOwnersIsWide() {
        val d = descriptor(
            """{"id": "m1", "label": "Sync", "call": {"verb": "patch", "type": "merge"}, "body": {"metadata": {"finalizers": null}}}""",
            """{"id": "m2", "label": "Sync", "call": {"verb": "patch", "type": "merge"}, "body": {"metadata": {"ownerReferences": []}}}""",
            """{"id": "s1", "label": "Sync", "call": {"verb": "patch", "type": "strategic"},
                "body": {"metadata": {"${'$'}deleteFromPrimitiveList/finalizers": ["x"]}}}""",
            """{"id": "s2", "label": "Sync", "call": {"verb": "patch", "type": "strategic"},
                "body": {"spec": {"${'$'}patch": "replace"}}}""",
            """{"id": "j1", "label": "Sync", "call": {"verb": "patch", "type": "json"},
                "body": [{"op": "remove", "path": "/metadata/labels"}]}""",
            """{"id": "j2", "label": "Sync", "call": {"verb": "patch", "type": "json"},
                "body": [{"op": "replace", "path": "/metadata/annotations/a", "value": "b"}]}""",
            """{"id": "j3", "label": "Sync", "call": {"verb": "patch", "type": "json"},
                "body": [{"op": "add", "path": "/metadata/finalizers/-", "value": "x"}]}""",
            """{"id": "j4", "label": "Sync", "call": {"verb": "patch", "type": "json"},
                "body": [{"op": "add", "path": "/metadata", "value": {}}]}""",
        )
        for (action in d.actions) assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(planned(d, action.id)), action.id)
    }

    @Test
    fun harmlessPatchesAddNoFloorButACustomKindIsWide() {
        val d = descriptor(
            """{"id": "a", "label": "A", "call": {"verb": "patch", "type": "merge"},
                "body": {"metadata": {"annotations": {"at": "{{ now }}"}}}}""",
            """{"id": "b", "label": "B", "call": {"verb": "patch", "type": "json"},
                "body": [{"op": "add", "path": "/metadata/annotations/at", "value": "{{ now }}"},
                         {"op": "replace", "path": "/spec/suspend", "value": true}]}""",
        )
        for (action in d.actions) {
            // The content adds nothing; the kind decides: a patch of a custom kind is wide (security review M4).
            assertEquals(RiskTier.T0_READ, planned(d, action.id).request.minimumTier, action.id)
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(planned(d, action.id)), action.id)
        }
    }

    @Test
    fun scaleToZeroOnProductionAndStatusWrites() {
        val d = descriptor(
            """{"id": "zero", "label": "Pause", "call": {"verb": "patch", "type": "merge", "subresource": "scale"},
                "body": {"spec": {"replicas": 0}}}""",
            """{"id": "status", "label": "Fix", "call": {"verb": "patch", "type": "merge", "subresource": "status"},
                "body": {"status": {"x": 1}}}""",
        )
        val zero = planned(d, "zero")
        assertEquals(ActionVerb.SCALE, zero.request.verb)
        assertEquals(0, zero.request.replicas)
        // A descriptor's scale is never below T2 (M4-2 review M5); to zero on production it asks for the name.
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(zero))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(zero, production = true))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(planned(d, "status")), "a status patch of a custom kind")
    }

    @Test
    fun aDeclaredRiskRaisesButNeverLowers() {
        val d = descriptor(
            """{"id": "up", "label": "Up", "risk": "T3", "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"x": 1}}}""",
            """{"id": "down", "label": "Down", "risk": "T1", "call": {"verb": "delete"}}""",
        )
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(planned(d, "up")))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(planned(d, "down")))
        val tooLow = widget(actions("""{"id": "x", "label": "X", "risk": "T0", "call": {"verb": "delete"}}"""))
        assertEquals("spec.actions[0].risk", problem(tooLow).field)
    }

    /** A1 review, L1: a declared T1 never stands in for the floor the call itself has. */
    @Test
    fun aDeclaredLowRiskKeepsTheFloorOfTheCall() {
        val d = descriptor(
            """{"id": "zero", "label": "Pause", "risk": "T1", "call": {"verb": "patch", "type": "merge", "subresource": "scale"},
                "body": {"spec": {"replicas": 0}}}""",
        )
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, planned(d, "zero").request.minimumTier)
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(planned(d, "zero")))
        // A core kind, so the classifier adds no width of its own: only the floor makes the finalizer patch wide.
        val core = loaded(
            widget(
                actions(
                    """{"id": "unblock", "label": "Unblock", "risk": "T1", "call": {"verb": "patch", "type": "merge"},
                        "body": {"metadata": {"finalizers": null}}}""",
                ),
                match = """{"group": "", "kind": "ConfigMap"}""",
            ),
        )
        val configMap =
            ObjectDocument(
                json("""{"apiVersion": "v1", "kind": "ConfigMap", "metadata": {"name": "c", "namespace": "shop", "uid": "uid-c"}}"""),
            )
        val unblock = planned(core, "unblock", configMap)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, unblock.request.minimumTier)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(unblock))
    }

    /** A1 review, M3: a descriptor written for some versions plans nothing on an object of another. */
    @Test
    fun anObjectOfAnotherVersionIsRefused() {
        val d = loaded(
            widget(
                actions("""{"id": "a", "label": "A", "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"x": 1}}}"""),
                match = """{"group": "example.com", "kind": "Widget", "versions": ["v1beta2"]}""",
            ),
        )
        assertEquals(PlanResult.Refused(PlanRefusal.OTHER_VERSION), DescriptorEngine.plan(d, d.actions.single(), widgetObject, NOW))
        val current =
            ObjectDocument(
                json(
                    """{"apiVersion": "example.com/v1beta2", "kind": "Widget", "metadata": {"name": "w", "namespace": "shop", "uid": "uid-w"}}""",
                ),
            )
        assertIs<PlanResult.Planned>(DescriptorEngine.plan(d, d.actions.single(), current, NOW))
    }

    @Test
    fun aDescriptorOnlyActsOnItsOwnKind() {
        val d = descriptor("""{"id": "a", "label": "A", "call": {"verb": "delete"}}""")
        val pod = ObjectDocument(json("""{"apiVersion": "v1", "kind": "Pod", "metadata": {"name": "p", "namespace": "shop"}}"""))
        // The refusal names no kind from the cluster: a code, worded by the screen (A1 review, L5).
        assertEquals(PlanResult.Refused(PlanRefusal.OTHER_KIND), DescriptorEngine.plan(d, d.actions.single(), pod, "now"))
    }
}

/** A1 review, M2: a group or kind is checked before it reaches a problem, the catalog or a request. */
class GroupAndKindRulesTest {
    private val hostile = "a".repeat(5_000) + "\u202E"

    private fun target(group: String, kind: String) = widget(
        actions(
            """{"id": "b", "label": "B", "call": {"verb": "create"}, "target": {"group": "$group", "version": "v1", "kind": "$kind"},
                "body": {"apiVersion": "$group/v1", "kind": "$kind", "metadata": {"name": "b"}}}""",
        ),
    )

    private fun owned(group: String, kind: String) = widget(""""drill": {"ownedBy": {"group": "$group", "kind": "$kind"}}""")

    private fun match(group: String, kind: String) = widget("", match = """{"group": "$group", "kind": "$kind"}""")

    private val places: List<Pair<String, (String, String) -> String>> = listOf(
        "spec.match" to ::match,
        "spec.actions[0].target" to ::target,
        "spec.drill.ownedBy" to ::owned,
    )

    @Test
    fun aGroupMustBeADnsName() {
        for ((place, descriptor) in places) {
            for (group in listOf(hostile, "example.com\u202E", "exa mple.com", "-example.com", "example..com/x", "\u212Aube.io")) {
                val failed = assertIs<DescriptorLoadResult.Failed>(load(descriptor(group, "Widget"), DescriptorOrigin.USER), place)
                assertEquals("$place.group" to Code.NOT_GROUP, failed.problem.field to failed.problem.code, "$place ${Texts.quote(group)}")
                assertEquals(emptyList(), failed.problem.args)
                assertEquals(null, failed.match, place)
                assertTrue("\u202E" !in failed.toString() && "a".repeat(41) !in failed.toString(), place)
            }
            assertEquals(Code.REQUIRED_GROUP, problem(descriptor("", "Widget").replace("\"group\": \"\", ", "")).code, place)
        }
        loaded(match("Example.COM", "Widget"))
        assertEquals(GroupKind("", "ConfigMap"), loaded(match("core", "ConfigMap")).match)
        loaded(target("example.com", "Backup"))
        assertEquals(DrillTarget.OwnedJobs, loaded(owned("batch", "Job")).drill?.target)
    }

    @Test
    fun aKindMustBeAShortVisibleName() {
        val bad = listOf(
            hostile to Code.NAME_HIDDEN_CHARACTERS,
            "Wid\u202Eget" to Code.NAME_HIDDEN_CHARACTERS,
            "W".repeat(64) to Code.NAME_TOO_LONG,
            "Wid get" to Code.NOT_KIND,
            "1Widget" to Code.NOT_KIND,
            "Widget.v1" to Code.NOT_KIND,
            "" to Code.NAME_EMPTY,
        )
        for ((place, descriptor) in places) {
            for ((kind, code) in bad) {
                val failed = assertIs<DescriptorLoadResult.Failed>(load(descriptor("example.com", kind), DescriptorOrigin.USER), place)
                assertEquals("$place.kind" to code, failed.problem.field to failed.problem.code, "$place ${Texts.quote(kind)}")
                assertTrue("\u202E" !in failed.toString() && "a".repeat(41) !in failed.toString(), place)
            }
        }
        loaded(match("example.com", "W".repeat(63)))
    }

    /** A1 review, L4: a list wraps other objects, a Secret among them, so no descriptor describes one. */
    @Test
    fun listKindsAreRefused() {
        for ((place, descriptor) in places) {
            for ((group, kind) in listOf("" to "List", "" to "SecretList", "example.com" to "WidgetList")) {
                val failed = assertIs<DescriptorLoadResult.Failed>(load(descriptor(group, kind)), "$place $kind")
                assertEquals("$place.kind" to Code.LIST_KIND, failed.problem.field to failed.problem.code, "$place $kind")
            }
        }
    }
}

class ApprovalFingerprintTest {
    private val action = """{"id": "a", "label": "A", "call": {"verb": "patch", "type": "merge"},
        "body": {"spec": {"b": 2, "a": "{{ now }}"}}}"""

    private fun canonical(text: String): String {
        val d = loaded(text)
        return ActionFingerprint.canonical(d, d.actions.single())
    }

    @Test
    fun theCanonicalFormIsStableAndSorted() {
        assertEquals(
            """{"body":{"spec":{"a":"{{ now }}","b":2}},"call":{"subresource":null,"type":"MERGE","verb":"PATCH"},""" +
                """"match":{"group":"example.com","kind":"Widget"},"target":null}""",
            canonical(widget(actions(action))),
        )
        val reordered = """{"label": "A", "body": {"spec": {"a": "{{ now }}", "b": 2}},
            "call": {"type": "merge", "verb": "patch"}, "id": "a"}"""
        assertEquals(canonical(widget(actions(action))), canonical(widget(actions(reordered))))
    }

    @Test
    fun approvalFollowsTheContentNotTheName() {
        val renamed = action.replace("\"id\": \"a\", \"label\": \"A\"", "\"id\": \"other\", \"label\": \"Other\"")
        assertEquals(canonical(widget(actions(action))), canonical(widget(actions(renamed))))
        assertNotEquals(canonical(widget(actions(action))), canonical(widget(actions(action.replace("\"b\": 2", "\"b\": 3")))))
        assertNotEquals(canonical(widget(actions(action))), canonical(widget(actions(action.replace("merge", "strategic")))))
        assertNotEquals(
            canonical(widget(actions(action))),
            canonical(widget(actions(action), match = """{"group": "example.com", "kind": "Gadget"}""")),
        )
    }

    @Test
    fun theHashGoesThroughThePort() {
        val d = loaded(widget(actions(action)))
        val seen = mutableListOf<String>()
        val sha = Sha256 { input ->
            seen += input.decodeToString()
            byteArrayOf(0x0f, 0xa0.toByte())
        }
        assertEquals("0fa0", ActionFingerprint.sha256(d, d.actions.single(), sha))
        assertEquals(listOf(ActionFingerprint.canonical(d, d.actions.single())), seen)
    }
}

class DescriptorCatalogTest {
    @Test
    fun userDescriptorsWinAndOverridesAreFlagged() {
        val builtIn = loaded(widget(""""aliases": ["wd"]"""))
        val user = loaded(widget(""""aliases": ["w"]""", name = "my-widget"), DescriptorOrigin.USER)
        val gadget = loaded(widget("", match = """{"group": "example.com", "kind": "Gadget"}""", name = "gadget"))
        val catalog = DescriptorCatalog(listOf(builtIn, gadget), listOf(user))
        val entry = catalog.forKind(GroupKind("example.com", "Widget"))!!
        assertEquals(user, entry.descriptor)
        assertTrue(entry.overridesBuiltIn)
        assertEquals(builtIn, entry.overrides)
        assertEquals(false, catalog.forKind(GroupKind("example.com", "Gadget"))!!.overridesBuiltIn)
    }

    @Test
    fun aSecondDescriptorForTheSameKindIsAConflict() {
        val first = loaded(widget("", name = "a"), DescriptorOrigin.USER)
        val second = loaded(widget("", name = "b"), DescriptorOrigin.USER)
        val catalog = DescriptorCatalog(emptyList(), listOf(first, second))
        assertEquals(first, catalog.forKind(GroupKind("example.com", "Widget"))!!.descriptor)
        assertEquals(listOf(second), catalog.conflicts)
    }
}

class DescriptorLoaderTest {
    @Test
    fun syntaxErrorsCarryTheLine() {
        val text = "{\n  \"apiVersion\": \"x\",\n  \"kind\" \"y\"\n}"
        val failure = problem(text)
        assertEquals(3, failure.line, failure.toString())
    }

    @Test
    fun deepNestingIsRefusedWithItsLineBeforeParsing() {
        val deep = "{\n\"a\":\n" + "[".repeat(10_000) + "]".repeat(10_000) + "\n}"
        val failure = problem(deep)
        assertEquals(3, failure.line)
        assertEquals(Code.TOO_DEEP, failure.code)
        // A tree handed over directly is checked without recursion as well.
        val nested = (1..20).fold("1") { inner, _ -> "[$inner]" }
        val deepTree = json(widget(""""columns": $nested"""))
        val tree = assertFailsWith<DescriptorException> { DescriptorParser.parse(deepTree, DescriptorOrigin.BUILT_IN) }
        assertEquals(Code.TOO_DEEP, tree.why.code)
    }

    @Test
    fun sizeAndCountsAreCapped() {
        val huge = widget(""""aliases": ["a"], "x": "${"y".repeat(DescriptorLimits.MAX_BYTES)}"""")
        assertEquals(Code.TEXT_TOO_LARGE, problem(huge).code)
        val aliases = (1..DescriptorLimits.MAX_ALIASES + 1).joinToString { "\"a$it\"" }
        assertEquals("spec.aliases", problem(widget(""""aliases": [$aliases]""")).field)
        val condition = """{"path": ".a", "equals": "b"}"""
        val many = (1..DescriptorLimits.MAX_CONDITIONS + 1).joinToString { condition }
        assertEquals(Code.TOO_MANY_CONDITIONS, problem(widget(""""health": {"failed": {"anyOf": [$many]}}""")).code)
    }

    @Test
    fun anythingThrownDuringLoadFallsBackToTheGenericView() {
        assertIs<DescriptorLoadResult.Failed>(load("[1, 2]"))
        assertIs<DescriptorLoadResult.Failed>(load(""))
        assertIs<DescriptorLoadResult.Failed>(load("\u0000"))
        val error = DescriptorLoader.load("{}", DescriptorOrigin.BUILT_IN) { _, _ -> throw Error("boom") }
        assertIs<DescriptorLoadResult.Failed>(error)
    }

    @Test
    fun cancellationIsNeverSwallowed() {
        assertFailsWith<CancellationException> {
            DescriptorLoader.load("{}", DescriptorOrigin.BUILT_IN) { _, _ -> throw CancellationException("cancelled") }
        }
    }

    @Test
    fun drillTargetsCarryParameters() {
        assertEquals(DescriptorDrill.Fixed(DrillTarget.PodsBySelector), loaded(widget(""""drill": "pods"""")).drill)
        assertEquals(
            DescriptorDrill.PodsByLabel(JsonPath.parse(".spec.selector.matchLabels")),
            loaded(widget(""""drill": {"podsByLabel": ".spec.selector.matchLabels"}""")).drill,
        )
        val ownedJobs = loaded(widget(""""drill": {"ownedBy": {"group": "batch", "kind": "Job"}}""")).drill
        assertEquals(DrillTarget.OwnedJobs, ownedJobs?.target)
        assertEquals("spec.drill", problem(widget(""""drill": {"inventory": ".a", "ownedBy": {}}""")).field)
    }
}
