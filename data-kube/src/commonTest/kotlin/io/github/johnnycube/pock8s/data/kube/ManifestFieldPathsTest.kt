package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.Rig
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldsLeft
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import io.github.johnnycube.pock8s.domain.model.Outcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Leave those fields to their owners" (M4-8 design 5.4, S31): the server's paths of a field-manager conflict mapped to
 * the values of the decoded manifest and only then to lines; whole lines go and the rest of the text stays as written; a
 * path that names no value, or one the lines cannot take out, is listed and the text keeps it.
 */
class ManifestFieldPathsTest {
    private val deployment = """
        apiVersion: apps/v1
        kind: Deployment
        metadata:
          name: web
          labels:
            app.kubernetes.io/name: web
            tier: front
          annotations:
            example.com/owner: ops
        spec:
          replicas: 3 # scaled by hand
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
                  protocol: TCP
                - containerPort: 443
                  protocol: TCP
              - name: proxy
                image: registry.example.com/proxy:2.1
                args:
                - --verbose
                - --port=8080
              finalizers: [a, b]
    """.trimIndent() + "\n"

    private val root = Json.parseToJsonElement(
        """{"metadata":{"labels":{"app.kubernetes.io/name":"web","app":"x"},"name":"web"},"spec":{"containers":[
        {"name":"web","ports":[{"containerPort":80,"protocol":"TCP"},{"containerPort":80,"protocol":"UDP"}]},{"name":"proxy","args":["-v","x"]}]}}""",
    ) as JsonObject

    private fun path(vararg steps: Any): ObjectPath = ObjectPath(steps.map { if (it is Int) Step.Index(it) else Step.Key(it as String) })

    @Test
    fun theServersNotationIsReadAlongTheKeysThatAreThere() {
        val resolve = { field: String -> ManifestFieldPaths.resolve(field, root) }
        assertEquals(path("metadata", "labels", "app.kubernetes.io/name"), resolve(".metadata.labels.app.kubernetes.io/name"))
        assertEquals(path("metadata", "labels", "app"), resolve(".metadata.labels.app"))
        assertEquals(path("spec", "containers", 1, "args"), resolve(""".spec.containers[name="proxy"].args"""))
        assertEquals(
            path("spec", "containers", 0, "ports", 1),
            resolve(""".spec.containers[name="web"].ports[containerPort=80,protocol="UDP"]"""),
        )
        assertEquals(path("spec", "containers", 1, "args", 0), resolve(""".spec.containers[name="proxy"].args[="-v"]"""))
        assertEquals(path("spec", "containers", 1, "args", 1), resolve(""".spec.containers[1].args[1]"""))
        // Names no value, or more than one: none.
        for (field in listOf(
            ".spec.replicas", ".spec.containers[name=\"db\"]", ".spec.containers[name=\"web\"].ports[containerPort=80]",
            ".spec.containers[7]", ".spec.containers[name=web]", "spec.containers", "", ".metadata.labels.app.",
            ".spec.containers[name=\"web\"",
            ".metadata.labels.app" + ".x".repeat(10_000),
        )) {
            assertNull(resolve(field), field)
        }
    }

    @Test
    fun aLeafGoesAsItsLinesAndTheRestOfTheTextStaysAsWritten() = runTest {
        val rig = Rig()
        val document = rig.document(deployment)
        val left = rig.leave(document, ".spec.replicas", ".spec.template.spec.containers[name=\"web\"].image")
        val expected = deployment.lines().filterIndexed { index, _ -> index + 1 !in setOf(11, 22) }.joinToString("\n")
        assertEquals(FieldsLeft(expected, listOf(11..11, 22..22), emptyList()), left)
        assertTrue(rig.read(left.text).documents.single().ready)
    }

    @Test
    fun aKeyWithDotsAndSlashesAndAKeyedItemAndASetItemGo() = runTest {
        val rig = Rig()
        val left = rig.leave(
            rig.document(deployment),
            ".metadata.labels.app.kubernetes.io/name",
            ".spec.template.spec.containers[name=\"web\"].ports[containerPort=443,protocol=\"TCP\"]",
            ".spec.template.spec.containers[name=\"proxy\"].args[=\"--verbose\"]",
        )
        assertEquals(listOf(6..6, 26..27, 31..31), left.removed)
        assertEquals(emptyList(), left.unplaced)
        assertTrue("app.kubernetes.io/name" !in left.text && "443" !in left.text && "--verbose" !in left.text)
        assertTrue("tier: front" in left.text && "--port=8080" in left.text && "containerPort: 80" in left.text)
    }

    /** A mapping or list left empty goes too: `labels:` with nothing under it would apply null. */
    @Test
    fun whatWouldBeLeftEmptyGoesWithIt() = runTest {
        val rig = Rig()
        val left = rig.leave(rig.document(deployment), ".metadata.annotations.example.com/owner", ".spec.template.metadata.labels.app")
        assertEquals(listOf(8..9, 16..18), left.removed)
        assertTrue("annotations" !in left.text)
        val reading = rig.read(left.text).documents.single()
        assertTrue(reading.ready, "${reading.problems}")
    }

    @Test
    fun aFieldTheLinesCannotHoldIsListedAndTheTextKeepsIt() = runTest {
        val rig = Rig()
        val document = rig.document(deployment)
        val conflicts = listOf(
            // In a flow list.
            FieldManagerConflict(".spec.template.spec.finalizers[=\"a\"]", "other", "Apply"),
            // The first field of an item stands on the line of its `-`.
            FieldManagerConflict(
                ".spec.template.spec.containers[name=\"web\"].ports[containerPort=80,protocol=\"TCP\"].containerPort",
                "other",
                "Apply",
            ),
            // Not in the manifest, and no path at all.
            FieldManagerConflict(".spec.paused", "other", "Apply"),
            FieldManagerConflict(null, null),
            // The identity never goes.
            FieldManagerConflict(".metadata.name", "other", "Apply"),
        )
        val left = assertIs<Outcome.Success<FieldsLeft>>(
            rig.port.leave(
                document,
                conflicts + FieldManagerConflict(".spec.replicas", "other", "Apply"),
            ),
        ).value
        assertEquals(conflicts, left.unplaced)
        assertEquals(listOf(11..11), left.removed)
    }

    @Test
    fun severalManagersOfOneFieldAreOneCut() = runTest {
        val rig = Rig()
        val both =
            listOf(FieldManagerConflict(".spec.replicas", "hpa", "Update"), FieldManagerConflict(".spec.replicas", "argocd", "Apply"))
        val left = assertIs<Outcome.Success<FieldsLeft>>(rig.port.leave(rig.document(deployment), both)).value
        assertEquals(listOf(11..11), left.removed)
        assertEquals(emptyList(), left.unplaced)
    }

    @Test
    fun theDocumentOfAListOrOfASecondDocumentIsCutInItsPlaceWithItsLineEnds() = runTest {
        val rig = Rig()
        val text = (
            "apiVersion: v1\nkind: List\nitems:\n- apiVersion: v1\n  kind: ConfigMap\n  metadata:\n    name: a\n  data:\n    x: \"1\"\n" +
                "    y: \"2\"\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: b\ndata:\n  x: \"1\"\n  y: \"2\"\n"
            ).replace("\n", "\r\n")
        val reading = rig.read(text)
        val item = rig.leave(reading.documents[0], ".data.y")
        assertEquals(listOf(10..10), item.removed)
        assertEquals(text.replace("    y: \"2\"\r\n", ""), item.text)
        val second = rig.leave(reading.documents[1], ".data.x")
        assertEquals(listOf(17..17), second.removed)
        assertEquals(text.replace("  x: \"1\"\r\n  y", "  y"), second.text)
    }

    @Test
    fun aDocumentTheTextNoLongerHoldsIsAFailure() = runTest {
        val rig = Rig()
        val document = rig.document(
            "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: b\n",
            index = 1,
        )
        assertEquals(1, document.index)
        val other = rig.factory.manifestDocument(
            "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n",
            "team-a",
            1,
            1..4,
            "v1",
            document.target,
            true,
        )
        assertEquals(KubeManifestPort.NOT_THE_DOCUMENT, (rig.port.leave(other, emptyList()) as Outcome.Failure).failure)
        val broken = rig.factory.manifestDocument("a: [\n", "team-a", 0, 1..1, "v1", document.target, true)
        assertEquals(KubeManifestPort.NOT_A_MANIFEST, (rig.port.leave(broken, emptyList()) as Outcome.Failure).failure)
        assertIs<KubeFailure.Unexpected>(KubeManifestPort.NOT_A_MANIFEST)
    }

    /**
     * Every cut is read back before it is kept (review M3): a merge key that brings a value back is no change the lines
     * show, so the cut that the lines allow is refused and the text stays as it was.
     */
    @Test
    fun aCutTheTextWouldReadOtherwiseIsNotKept() = runTest {
        val rig = Rig()
        val text = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\n  <<: {uid: from-merge}\n  uid: written\ndata:\n" +
            "  mode: fast\n"
        val removed = rig.withoutServerFields(text)
        assertEquals(text, removed.text)
        assertEquals(emptyList(), removed.removed)
        assertEquals(listOf(ManifestProblem(Kind.SERVER_FIELD, 6, 8, "metadata.uid")), removed.unplaced)
        val merged = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\n  <<: {labels: {app: x}}\n  labels:\n    app: web\n"
        val left = rig.leave(rig.document(merged), ".metadata.labels.app")
        assertEquals(merged, left.text)
        assertEquals(emptyList(), left.removed)
        assertEquals(1, left.unplaced.size)
    }

    /**
     * A mapping that carries an anchor or a tag is not cut into (review M3): another place may read the same lines. Told
     * from the text alone, before any read of it.
     */
    @Test
    fun aMappingWithAnAnchorOrATagIsNotCutInto() {
        val uid = ObjectPath.of("metadata", "uid")
        val plain = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\n  uid: x\n"
        assertTrue(ManifestCutter(plain).cuttable(0, uid))
        for (properties in listOf("&m", "!!map", "&m !!map")) {
            val text = plain.replace("metadata:\n", "metadata:\n  $properties\n")
            val cutter = ManifestCutter(text)
            assertFalse(cutter.cuttable(0, uid), properties)
            assertFalse(cutter.cut(listOf(0 to uid)), properties)
            assertEquals(text, cutter.text)
        }
    }

    @Test
    fun theNamespaceIsNeverLeftToItsOwners() = runTest {
        val rig = Rig()
        val text = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\n  namespace: shop\n  labels:\n    app: web\ndata:\n" +
            "  mode: fast\n"
        val document = rig.document(text)
        for (field in listOf(".metadata.namespace", ".metadata.name", ".metadata", ".kind", ".apiVersion")) {
            val left = rig.leave(document, field)
            assertEquals(text, left.text, field)
            assertEquals(1, left.unplaced.size, field)
        }
        // Leaving every other field of the metadata to its owners keeps the name and the namespace.
        val labels = rig.leave(document, ".metadata.labels.app")
        assertEquals(text.replace("  labels:\n    app: web\n", ""), labels.text)
        assertEquals("shop", rig.read(labels.text).documents.single().target?.namespace)
    }

    /** A text that refuses cut after cut is read again a bounded number of times (review M3), then nothing more is cut. */
    @Test
    fun theCutterReadsTheTextAgainAtMostTwentyFourTimes() {
        val text = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\n  <<: {uid: from-merge}\n  uid: written\ndata:\n" +
            "  mode: fast\n"
        val uid = ObjectPath.of("metadata", "uid")
        val mode = ObjectPath.of("data", "mode")
        val cutter = ManifestCutter(text)
        repeat(30) { assertFalse(cutter.cut(listOf(0 to uid))) }
        assertEquals(24, cutter.reads)
        assertFalse(cutter.cut(listOf(0 to mode)), "a cut that would go is not tried")
        assertEquals(text, cutter.text)
        val fresh = ManifestCutter(text)
        assertTrue(fresh.cut(listOf(0 to mode)))
        assertEquals(1, fresh.reads)
    }

    /** kubectl writes a List's `kind` and `metadata` after its items: they are not the last item's lines. */
    @Test
    fun theLastItemOfAListAsKubectlWritesItEndsBeforeTheListsKeys() = runTest {
        val rig = Rig()
        val text = "apiVersion: v1\nitems:\n- apiVersion: v1\n  kind: ConfigMap\n  metadata:\n    name: a\n  data:\n    x: \"1\"\n" +
            "- apiVersion: v1\n  kind: ConfigMap\n  metadata:\n    name: b\n    uid: u\n  data:\n    x: \"1\"\n    y: \"2\"\n" +
            "kind: List\nmetadata:\n  resourceVersion: \"\"\n"
        val documents = rig.read(text).documents
        assertEquals(listOf(3..8, 9..16), documents.map { it.lines })
        val left = rig.leave(documents[1], ".data.y")
        assertEquals(listOf(16..16), left.removed)
        assertEquals(text.replace("    y: \"2\"\n", ""), left.text)
        val removed = rig.withoutServerFields(text)
        assertEquals(text.replace("    uid: u\n", ""), removed.text)
    }
}
