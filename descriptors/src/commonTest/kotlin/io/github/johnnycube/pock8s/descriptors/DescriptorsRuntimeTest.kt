package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.descriptor.ComfortAction
import io.github.johnnycube.pock8s.domain.descriptor.ComfortColumn
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DeclaredCall
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.InertActionView
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

private fun widgetDescriptor(name: String = "widget", extra: String = "") = """
    {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
     "metadata": {"name": "$name"},
     "spec": {
       "match": {"group": "example.com", "kind": "Widget"},
       "columns": [{"name": "Phase", "path": ".status.phase", "as": "status", "primary": true},
                   {"name": "Size", "path": ".spec.size", "as": "number", "replaces": "Age"}],
       "health": {"failed": {"path": ".status.phase", "equals": "Failed"}, "healthy": {"path": ".status.phase", "equals": "Running"}},
       "sections": [{"name": "Storage", "fields": [{"label": "Class", "path": ".spec.storageClass"}]}],
       "drill": {"podsByLabel": ".spec.selector.matchLabels"},
       "actions": [{"id": "pause", "label": "Pause", "when": {"path": ".spec.paused", "notEquals": true},
                    "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"paused": true}}}]
       $extra}}
""".trimIndent()

private fun content(text: String) = node(Json.parseToJsonElement(text)) as FieldNode.Fields

private val widgetText =
    """{"apiVersion": "example.com/v1", "kind": "Widget", "metadata": {"name": "w1", "namespace": "shop", "uid": "uid-w1"},
        "spec": {"size": 3, "storageClass": "fast", "selector": {"matchLabels": {"app": "w"}}}, "status": {"phase": "Running"}}"""

private val widgetContent = content(widgetText)

class DescriptorsRuntimeTest {
    private val widget = GroupKind("example.com", "Widget")
    private val runtime = DescriptorsRuntime()

    private fun read(source: String, text: String, document: Int = 0) = SourcedTree.Read(source, document, treeOf(text))

    @Test
    fun theCatalogIsDomainData() {
        runtime.load(listOf(read("flux pack", widgetDescriptor())), emptyList())
        val entry = runtime.catalog.value.entries.single()
        assertEquals("widget", entry.name)
        assertEquals("flux pack", entry.source)
        assertEquals(DescriptorOrigin.BUILT_IN, entry.origin)
        assertEquals(
            listOf(ComfortColumn("Phase", CellFormat.STATUS, primary = true), ComfortColumn("Size", CellFormat.NUMBER, replaces = "Age")),
            entry.columns,
        )
        assertEquals(listOf("Storage"), entry.sections)
        assertEquals(
            listOf(ComfortAction("pause", "Pause", DeclaredCall(ActionVerb.PATCH, widget, patchType = PatchType.MERGE))),
            entry.actions,
        )
        assertEquals(KindComfort.Applied(entry), runtime.catalog.value.comfortFor(widget, "v1"))
    }

    /** A reload is seen even when no entry changed (a health rule), so lists drop the readings they hold. */
    @Test
    fun everyLoadIsANewRevision() {
        assertEquals(false, runtime.catalog.value.loaded)
        runtime.load(listOf(read("pack", widgetDescriptor())), emptyList())
        val first = runtime.catalog.value
        runtime.load(listOf(read("pack", widgetDescriptor().replace("\"Running\"", "\"Up\""))), emptyList())
        val second = runtime.catalog.value
        assertEquals(first.entries, second.entries)
        assertEquals(listOf(1, 2), listOf(first.revision, second.revision))
        assertTrue(second.loaded && first != second)
    }

    /** A2 review L6: a failed load keeps what was loaded, counts as a load and says it failed; the next load clears it. */
    @Test
    fun aFailedLoadKeepsTheCatalogAndIsMarked() {
        runtime.load(listOf(read("pack", widgetDescriptor())), emptyList())
        val before = runtime.catalog.value
        runtime.loadFailed()
        val failed = runtime.catalog.value
        assertEquals(before.entries, failed.entries)
        assertEquals(2, failed.revision)
        assertTrue(failed.loadFailed)
        runtime.load(listOf(read("pack", widgetDescriptor())), emptyList())
        assertEquals(false, runtime.catalog.value.loadFailed)
    }

    @Test
    fun aUserDescriptorReplacesTheBuiltInAndItsActionsAreInert() {
        runtime.load(listOf(read("pack", widgetDescriptor())), listOf(read("mine.yaml", widgetDescriptor("my-widget"))))
        val entry = runtime.catalog.value.entries.single()
        assertEquals("my-widget", entry.name)
        assertEquals("widget", entry.replacesBuiltIn)
        assertEquals(emptyList(), entry.actions)
        assertEquals(listOf(InertActionView("pause", """PATCH merge: {"spec":{"paused":true}}""")), entry.inertActions)
        // Nothing of the imported action runs: not offered, never planned.
        assertEquals(emptyList(), runtime.read(widget, "v1", widgetContent).actionIds)
        assertEquals(DescriptorPlan.Refused(PlanRefusal.NO_SUCH_ACTION), runtime.plan(widget, "v1", "pause", widgetContent, NOW))
    }

    @Test
    fun brokenDocumentsAndConflictsAreKeptWithTheirSourceAndKind() {
        val broken = widgetDescriptor("broken").replace("\"as\": \"number\"", "\"as\": \"colour\"")
        runtime.load(
            listOf(read("pack", widgetDescriptor()), read("pack", widgetDescriptor("second"), document = 1)),
            listOf(
                read("mine.yaml", broken),
                SourcedTree.Unreadable("bad.yaml", DescriptorProblem(DescriptorProblem.Code.YAML_SYNTAX, line = 3)),
            ),
        )
        val catalog = runtime.catalog.value
        val brokenOne = catalog.broken.first { it.source == "mine.yaml" }
        assertEquals(widget, brokenOne.kind)
        assertEquals("broken", brokenOne.name)
        assertEquals("spec.columns[1].as", brokenOne.problem.field)
        assertEquals(brokenOne.problem.line, treeOf(broken).lines.getValue("/spec/columns/1/as"))
        val unreadable = catalog.broken.first { it.source == "bad.yaml" }
        assertEquals(null, unreadable.kind)
        assertEquals(DescriptorOrigin.USER, unreadable.origin)
        assertEquals(listOf("second"), catalog.conflicts.map { it.name })
        // The broken user descriptor is what the kind shows: the user meant to replace the pack.
        assertIs<KindComfort.Broken>(catalog.comfortFor(widget, "v1"))
    }

    /** A1 review, M3: the badge says "generic view", so the pack it replaced neither reads, keeps nor plans anything. */
    @Test
    fun aBrokenUserReplacementLeavesTheKindGenericInTheRuntimeToo() {
        val broken = widgetDescriptor("mine").replace("\"as\": \"number\"", "\"as\": \"colour\"")
        runtime.load(listOf(read("pack", widgetDescriptor())), listOf(read("mine.yaml", broken)))
        assertIs<KindComfort.Broken>(runtime.catalog.value.comfortFor(widget, "v1"))
        assertEquals(ComfortReading.Nothing, runtime.read(widget, "v1", widgetContent))
        assertEquals(emptySet(), runtime.keep(widget, "v1"))
        assertEquals(DescriptorPlan.Refused(PlanRefusal.NOT_IN_USE), runtime.plan(widget, "v1", "pause", widgetContent, NOW))
    }

    /** A1 review, M3: a descriptor written for v1beta2 is not evaluated against what a cluster serves as v1. */
    @Test
    fun aDescriptorForOtherVersionsReadsAndPlansNothing() {
        runtime.load(
            listOf(read("pack", widgetDescriptor().replace("\"kind\": \"Widget\"}", "\"kind\": \"Widget\", \"versions\": [\"v1beta2\"]}"))),
            emptyList(),
        )
        assertIs<KindComfort.Mismatch>(runtime.catalog.value.comfortFor(widget, "v1"))
        assertEquals(ComfortReading.Nothing, runtime.read(widget, "v1", widgetContent))
        assertEquals(emptySet(), runtime.keep(widget, "v1"))
        assertEquals(DescriptorPlan.Refused(PlanRefusal.NOT_IN_USE), runtime.plan(widget, "v1", "pause", widgetContent, NOW))
        // Served as v1beta2, an object that still says v1 (a stale row) is refused on its own apiVersion.
        assertEquals(DescriptorPlan.Refused(PlanRefusal.OTHER_VERSION), runtime.plan(widget, "v1beta2", "pause", widgetContent, NOW))
        val current = content(widgetText.replace("example.com/v1", "example.com/v1beta2"))
        assertIs<DescriptorPlan.Planned>(runtime.plan(widget, "v1beta2", "pause", current, NOW))
        assertEquals(
            DescriptorPlan.Refused(PlanRefusal.NO_DESCRIPTOR),
            runtime.plan(GroupKind("example.com", "Gadget"), "v1", "pause", widgetContent, NOW),
        )
    }

    @Test
    fun aRowReadingGivesCellsAndHealthOnly() {
        runtime.load(listOf(read("pack", widgetDescriptor())), emptyList())
        val reading = runtime.read(widget, "v1", widgetContent)
        assertEquals(listOf("Running", "3"), reading.cells)
        assertEquals(HealthState.HEALTHY, reading.health)
        // Actions and sections are a detail's (A2 re-review, H1): a row neither keeps nor reads their paths.
        assertEquals(emptyList(), reading.actionIds)
        assertEquals(emptyList(), reading.sections)
        val whole = DescriptorEngine.read(descriptorOf(widgetDescriptor()), ObjectDocument.parse(widgetText)!!)
        assertEquals(listOf("pause"), whole.actionIds)
        assertEquals("fast", whole.sections.single().entries.single().value)
        assertEquals(emptyList(), runtime.read(GroupKind("example.com", "Gadget"), "v1", widgetContent).cells)
    }

    @Test
    fun aListKeepsOnlyTheSubtreesItsColumnsAndHealthRead() {
        runtime.load(listOf(read("pack", widgetDescriptor())), emptyList())
        // Not the section's storageClass, the drill's selector or the action's paused (A2 re-review, H1).
        assertEquals(
            setOf(
                listOf("status", "phase"),
                listOf("spec", "size"),
            ),
            runtime.keep(widget, "v1").map { path -> path.steps.map { (it as ObjectPath.Step.Key).name } }.toSet(),
        )
        assertEquals(emptySet(), runtime.keep(GroupKind.SECRET, "v1"))
        assertEquals(emptySet(), runtime.keep(GroupKind("example.com", "Gadget"), "v1"))
    }

    @Test
    fun aBuiltInActionIsPlannedOnceWithItsPreview() {
        runtime.load(listOf(read("pack", widgetDescriptor())), emptyList())
        val planned = assertIs<DescriptorPlan.Planned>(runtime.plan(widget, "v1", "pause", widgetContent, NOW))
        assertEquals(ActionVerb.PATCH, planned.request.verb)
        assertEquals("""{"spec":{"paused":true},"metadata":{"uid":"uid-w1"}}""", planned.request.body)
        assertEquals(listOf("w1"), planned.request.names)
        assertEquals(PatchType.MERGE, planned.preview.patchType)
        assertEquals("shop", planned.preview.namespace)
        // A1 review, L6: the preview is made from the request, so the confirmed bytes are the sent bytes.
        assertEquals(planned.request.body, planned.preview.body)
        assertEquals(Json.parseToJsonElement(planned.request.body!!), Json.parseToJsonElement(planned.preview.body!!))
        assertEquals(CallPreview.of(planned.request), planned.preview)
        assertEquals(DescriptorPlan.Refused(PlanRefusal.NO_SUCH_ACTION), runtime.plan(widget, "v1", "nothing", widgetContent, NOW))
    }

    @Test
    fun aSecretIsReadAsItsMetadataOnlyWithoutLastApplied() {
        val secret = content(
            """{"apiVersion": "v1", "kind": "Secret", "metadata": {"name": "db", "annotations": {"team": "a",
                "kubectl.kubernetes.io/last-applied-configuration": "{\"data\":{\"password\":\"aHVudGVyMg==\"}}"}},
                "data": {"password": "aHVudGVyMg=="}, "stringData": {"token": "hunter2"}}""",
        )
        val document = ObjectDocument.of(secret, GroupKind.SECRET)!!
        val text = document.tree.toString()
        assertTrue("aHVudGVyMg" !in text && "hunter2" !in text && "last-applied" !in text, text)
        assertEquals("a", JsonPath.parse(".metadata.annotations.team").firstText(document.tree))
        // Listed as a Secret, the object is one even when its content does not say so (a row without apiVersion).
        val bare = FieldNode.Fields(secret.entries.filter { it.name != "apiVersion" && it.name != "kind" })
        val listed = ObjectDocument.of(bare, GroupKind.SECRET)!!.tree.toString()
        assertTrue("aHVudGVyMg" !in listed && "hunter2" !in listed && "last-applied" !in listed, listed)
        // A Secret's object read as another kind is still a Secret.
        val asWidget = ObjectDocument.of(secret, widget)!!.tree.toString()
        assertTrue("hunter2" !in asWidget && "last-applied" !in asWidget, asWidget)
    }

    /** A1 review, L4: a Secret inside another object (the items of a list) is reduced to its metadata as well. */
    @Test
    fun aSecretNestedInAListIsReadAsItsMetadataOnly() {
        val list = content(
            """{"apiVersion": "v1", "kind": "List", "metadata": {}, "items": [
                 {"apiVersion": "v1", "kind": "ConfigMap", "metadata": {"name": "c"}, "data": {"k": "visible"}},
                 {"apiVersion": "v1", "kind": "Secret", "metadata": {"name": "s", "annotations": {
                    "kubectl.kubernetes.io/last-applied-configuration": "{\"data\":{\"p\":\"aHVudGVyMg==\"}}"}},
                  "data": {"p": "aHVudGVyMg=="}},
                 {"kind": "Wrapper", "apiVersion": "example.com/v1", "spec": {"inner": [{"apiVersion": "v1", "kind": "Secret", "stringData": {"t": "hunter2"}}]}}]}""",
        )
        val document = ObjectDocument.of(list, GroupKind("", "List"))!!
        val text = document.tree.toString()
        assertTrue("aHVudGVyMg" !in text && "hunter2" !in text && "last-applied" !in text, text)
        assertEquals(null, JsonPath.parse(".items[1].data.p").firstText(document.tree))
        assertEquals("s", JsonPath.parse(".items[1].metadata.name").firstText(document.tree))
        assertEquals("visible", JsonPath.parse(".items[0].data.k").firstText(document.tree))
    }

    /** A2 brief, from A1's review: `kind: secret` is a Secret too, compared as the gateway's sealing compares it. */
    @Test
    fun aSecretSpelledInAnyCaseIsReadAsItsMetadataOnly() {
        for (spelling in listOf("secret", "SECRET", " Secret ", "sEcReT")) {
            for (apiVersion in listOf("v1", "core/v1", null)) {
                val version = apiVersion?.let { "\"apiVersion\": \"$it\"," }.orEmpty()
                val top = content("""{$version "kind": "$spelling", "metadata": {"name": "db"}, "data": {"p": "aHVudGVyMg=="}}""")
                val text = ObjectDocument.of(top, widget)!!.tree.toString()
                assertTrue("aHVudGVyMg" !in text, "$spelling $apiVersion: $text")
            }
            val nested = content(
                """{"apiVersion": "example.com/v1", "kind": "Widget", "metadata": {"name": "w"},
                    "spec": {"inner": {"apiVersion": "other.io/v1", "kind": "$spelling", "stringData": {"t": "hunter2"}}}}""",
            )
            val text = ObjectDocument.of(nested, widget)!!.tree.toString()
            assertTrue("hunter2" !in text, "$spelling nested: $text")
        }
        // A custom kind that happens to be called Secret, in its own group, keeps its fields at the top.
        val custom =
            content("""{"apiVersion": "vault.example.com/v1", "kind": "Secret", "metadata": {"name": "v"}, "spec": {"path": "kv/a"}}""")
        assertEquals(
            "kv/a",
            JsonPath.parse(".spec.path").firstText(ObjectDocument.of(custom, GroupKind("vault.example.com", "Secret"))!!.tree),
        )
    }

    /** A2 brief, from A1's review: a row that still says another version than the descriptor's is not read. */
    @Test
    fun anObjectOfAVersionTheDescriptorWasNotWrittenForIsNotRead() {
        runtime.load(
            listOf(read("pack", widgetDescriptor().replace("\"kind\": \"Widget\"}", "\"kind\": \"Widget\", \"versions\": [\"v1beta2\"]}"))),
            emptyList(),
        )
        assertEquals(ComfortReading.Nothing, runtime.read(widget, "v1beta2", widgetContent))
        val current = content(widgetText.replace("example.com/v1", "example.com/v1beta2"))
        assertEquals(listOf("Running", "3"), runtime.read(widget, "v1beta2", current).cells)
        // A row without its apiVersion is read: the list was asked for the served version.
        val bare = FieldNode.Fields(widgetContent.entries.filter { it.name != "apiVersion" })
        assertEquals(listOf("Running", "3"), runtime.read(widget, "v1beta2", bare).cells)
    }

    /**
     * A2 brief, from A1's review: only the subtrees the paths read are converted. A spec nested deeper than the conversion
     * takes would make the whole object unreadable; outside the kept paths it does not matter.
     */
    @Test
    fun onlyTheKeptSubtreesAreConvertedForAReading() {
        runtime.load(listOf(read("pack", widgetDescriptor())), emptyList())
        var deep: FieldNode = FieldNode.Text("bottom")
        repeat(400) { deep = FieldNode.Fields(listOf(Field("x", deep))) }
        val withJunk = FieldNode.Fields(widgetContent.entries + Field("junk", deep))
        val reading = runtime.read(widget, "v1", withJunk)
        assertEquals(false, reading.overBudget)
        assertEquals(listOf("Running", "3"), reading.cells)
        // The same depth inside a kept subtree is still refused, not followed.
        val keptDeep = FieldNode.Fields(
            widgetContent.entries.map {
                if (it.name ==
                    "status"
                ) {
                    Field("status", FieldNode.Fields(listOf(Field("phase", deep))))
                } else {
                    it
                }
            },
        )
        assertEquals(true, runtime.read(widget, "v1", keptDeep).overBudget)
    }

    @Test
    fun aMaskedValueReadsAsNothing() {
        runtime.load(listOf(read("pack", widgetDescriptor())), emptyList())
        val masked = FieldNode.Fields(
            widgetContent.entries.map {
                if (it.name ==
                    "status"
                ) {
                    Field("status", FieldNode.Fields(listOf(Field("phase", FieldNode.Masked(7)))))
                } else {
                    it
                }
            },
        )
        assertEquals(listOf("", "3"), runtime.read(widget, "v1", masked).cells)
    }

    private fun descriptorOf(text: String): ResourceDescriptor =
        assertIs<DescriptorLoadResult.Loaded>(DescriptorLoader.load(treeOf(text), DescriptorOrigin.BUILT_IN)).descriptor

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-13T10:00:00Z")
    }
}
