package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.EditFixtures.CONFIG_MAPS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRETS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.CATALOG
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.CONFIG_MAP
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.RefreshingDiscovery
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.Rig
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.SECRET_VALUE
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.WIDGETS
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val WIDGETS_CRD = "apiVersion: apiextensions.k8s.io/v1\nkind: CustomResourceDefinition\nmetadata:\n" +
    "  name: widgets.example.com\nspec:\n  group: example.com\n  names: {kind: Widget, plural: widgets}\n  versions:\n  - name: v1\n"
private const val WIDGET = "apiVersion: example.com/v1\nkind: Widget\nmetadata:\n  name: w\n"

class ManifestPortTest {
    private val settings = ObjectRef(GroupKind.CONFIG_MAP, "team-a", "settings")

    private fun live(resourceVersion: String = "7", namespace: String = "team-a"): KubeObject = EditFixtures.obj(
        """
        {"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"$namespace","uid":"uid-settings",
        "resourceVersion":"$resourceVersion","managedFields":[{"manager":"kubectl","operation":"Update","apiVersion":"v1",
        "time":"2026-12-02T09:00:00Z","fieldsType":"FieldsV1","fieldsV1":{"f:data":{".":{},"f:mode":{}}}}]},
        "data":{"mode":"slow"}}
        """.trimIndent(),
    )

    // Documents

    @Test
    fun aTextIsSplitIntoItsObjectsWithTheirLinesAndEmptyDocumentsAreDropped() = runTest {
        val text = """
            # the settings
            ---
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
            data:
              mode: fast

            # trailing comment
            ---
            ---
            # only a comment
            ---
            {"apiVersion": "apps/v1", "kind": "Deployment", "metadata": {"name": "web"}, "spec": {"replicas": 2}}
            ...
        """.trimIndent() + "\n"
        val reading = Rig().read(text)
        assertEquals(emptyList(), reading.problems)
        assertEquals(listOf(3..8, 15..15), reading.documents.map { it.lines })
        assertEquals(listOf(0, 1), reading.documents.map { it.index })
        assertEquals(listOf(settings, ObjectRef(GroupKind.DEPLOYMENT, "team-a", "web")), reading.documents.map { it.target })
        assertEquals(listOf("v1", "apps/v1"), reading.documents.map { it.apiVersion })
        assertTrue(reading.documents.all { it.ready && it.namespaceFromDefault && it.text == text && it.defaultNamespace == "team-a" })
    }

    @Test
    fun aV1ListIsOpenedIntoItsItemsEachWithItsLines() = runTest {
        val text = """
            apiVersion: v1
            kind: List
            items:
            - apiVersion: v1
              kind: ConfigMap
              metadata:
                name: one
            - apiVersion: v1
              kind: List
              items: []
            - apiVersion: v1
              kind: PodList
              items: []
            ---
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: two
        """.trimIndent() + "\n"
        val documents = Rig().read(text).documents
        assertEquals(listOf(4..7, 8..10, 11..13, 15..18), documents.map { it.lines })
        assertEquals(
            listOf(
                emptyList(),
                listOf(Kind.IDENTITY_MISSING, Kind.NESTED_LIST),
                listOf(Kind.IDENTITY_MISSING, Kind.LIST_KIND),
                emptyList(),
            ),
            documents.map { d -> d.problems.map { it.kind } },
        )
        assertEquals(ManifestProblem(Kind.NESTED_LIST, 9, 9, "kind"), documents[1].problems.single { it.kind == Kind.NESTED_LIST })
        val list = Rig().read("apiVersion: v1\nkind: PodList\nitems: []\n").documents.single()
        assertEquals(listOf(Kind.IDENTITY_MISSING, Kind.LIST_KIND), list.problems.map { it.kind })
    }

    @Test
    fun theSameObjectTwiceIsRefusedAtTheSecondNamingTheFirst() = runTest {
        val explicit = CONFIG_MAP.replace("  name: settings\n", "  name: settings\n  namespace: team-a\n")
        val documents = Rig().read("$CONFIG_MAP---\n${CONFIG_MAP.replace("settings", "other")}---\n$explicit").documents
        assertEquals(
            listOf(emptyList(), emptyList(), listOf(ManifestProblem(Kind.DUPLICATE_OBJECT, 15, 1, document = 0))),
            documents.map {
                it.problems
            },
        )
        // In another namespace it is another object.
        assertTrue(Rig().read("$CONFIG_MAP---\n${explicit.replace("team-a", "shop")}").documents.all { it.ready })
    }

    @Test
    fun aDocumentThatIsNoObjectOrNamesNoneIsRefusedAtItsPlace() = runTest {
        val rig = Rig()
        assertEquals(listOf(ManifestProblem(Kind.NOT_AN_OBJECT, 1, 1)), rig.document("- a\n- b\n").problems)
        assertEquals(listOf(ManifestProblem(Kind.NOT_AN_OBJECT, 1, 1)), rig.document("just text\n").problems)
        assertEquals(
            listOf(ManifestProblem(Kind.IDENTITY_MISSING, 1, 1, "apiVersion")),
            rig.document(CONFIG_MAP.replace("apiVersion: v1\n", "")).problems,
        )
        assertEquals(
            listOf(ManifestProblem(Kind.IDENTITY_MISSING, 4, 9, "metadata.name")),
            rig.document(CONFIG_MAP.replace("name: settings", "name: 42")).problems,
        )
        assertEquals(
            listOf(ManifestProblem(Kind.IDENTITY_MISSING, 4, 9, "metadata.name")),
            rig.document(CONFIG_MAP.replace("name: settings", "name: \" settings\"")).problems,
        )
        assertEquals(
            listOf(ManifestProblem(Kind.IDENTITY_MISSING, 4, 9, "metadata.name")),
            rig.document(CONFIG_MAP.replace("name: settings", "name: \"\"")).problems,
        )
        val generated = rig.document(CONFIG_MAP.replace("name: settings", "generateName: settings-"))
        assertEquals(listOf(ManifestProblem(Kind.GENERATE_NAME, 4, 17, "metadata.generateName")), generated.problems)
        assertNull(generated.target)
        assertFalse(generated.ready)
    }

    // The kind

    @Test
    fun theKindMustBeServedAtTheManifestsOwnVersionAndListPatch() = runTest {
        val rig = Rig()
        assertEquals(
            listOf(ManifestProblem(Kind.UNKNOWN_KIND, 2, 7, "kind")),
            rig.document(CONFIG_MAP.replace("kind: ConfigMap", "kind: Widget")).problems,
        )
        // Discovery serves `apps/v1`, not `Apps/v1` or `apps/v2`, and `v1` is not `core/v1`.
        for (apiVersion in listOf("Apps/v1", "apps/v2")) {
            val text = "apiVersion: \"$apiVersion\"\nkind: Deployment\nmetadata:\n  name: web\n"
            assertEquals(listOf(Kind.UNKNOWN_KIND), rig.document(text).problems.map { it.kind }, apiVersion)
        }
        assertEquals(
            listOf(Kind.UNKNOWN_KIND),
            rig.document(CONFIG_MAP.replace("apiVersion: v1", "apiVersion: core/v1")).problems.map {
                it.kind
            },
        )
        // Space around it is no version at all: the server would not read it as one.
        assertEquals(
            listOf(ManifestProblem(Kind.IDENTITY_MISSING, 1, 13, "apiVersion")),
            rig.document("apiVersion: \" apps/v1\"\nkind: Deployment\nmetadata:\n  name: web\n").problems,
        )
        val review = "apiVersion: authentication.k8s.io/v1\nkind: TokenReview\nmetadata:\n  name: r\n"
        assertEquals(listOf(ManifestProblem(Kind.NOT_APPLICABLE, 2, 7, "kind")), rig.document(review).problems)
        // A version discovery serves but does not prefer is applied at that version.
        val v1 = rig.document("apiVersion: autoscaling/v1\nkind: HorizontalPodAutoscaler\nmetadata:\n  name: web\n")
        assertTrue(v1.ready)
        assertEquals("autoscaling/v1", v1.apiVersion)
    }

    @Test
    fun anUnknownKindThatACrdOfTheTextDefinesPointsAtItAndIsServedOnceItIsApplied() = runTest {
        val crd = """
            apiVersion: apiextensions.k8s.io/v1
            kind: CustomResourceDefinition
            metadata:
              name: widgets.example.com
            spec:
              group: example.com
              names: {kind: Widget, plural: widgets}
              scope: Namespaced
              versions:
              - name: v1
                served: true
                storage: true
        """.trimIndent() + "\n"
        val widget = "apiVersion: example.com/v1\nkind: Widget\nmetadata:\n  name: w\n"
        val text = "$widget---\n$crd"
        // Not applied yet: still unknown after the one refresh, and the problem names the CRD.
        val before = Rig(RefreshingDiscovery(CATALOG))
        assertEquals(listOf(ManifestProblem(Kind.UNKNOWN_KIND, 2, 7, "kind", document = 1)), before.document(text).problems)
        assertEquals(1, before.discovery.refreshes)
        // Applied: the refresh serves it.
        val after = Rig(RefreshingDiscovery(CATALOG, KindCatalog(CATALOG.types + WIDGETS)))
        val reading = after.read(text)
        assertTrue(reading.documents.all { it.ready }, "${reading.documents.map { it.problems }}")
        assertEquals(1, after.discovery.refreshes)
        // No CRD in the text: no refresh.
        val plain = Rig()
        plain.read(widget)
        assertEquals(0, plain.discovery.refreshes)
    }

    /**
     * Discovery is no read for every keystroke (review M2): a text whose CRD is not applied yet refreshes it once per CRD
     * name in the session, preparing never does, and a new name waits until a few seconds passed since the last refresh.
     */
    @Test
    fun aCrdNotAppliedYetRefreshesDiscoveryOncePerName() = runTest {
        val rig = Rig(RefreshingDiscovery(CATALOG))
        val text = "$WIDGETS_CRD---\n$WIDGET---\n$CONFIG_MAP"
        repeat(7) { rig.read(text) }
        rig.prepare(rig.document(text, 2))
        rig.prepare(rig.document(text, 1))
        assertEquals(1, rig.discovery.refreshes, "seven reads and two prepares")
        // Another CRD name is another refresh, once, but not within a few seconds of the last; a CRD of a kind no cluster
        // serves costs the same and no more.
        val fake = "apiVersion: apiextensions.k8s.io/v1\nkind: CustomResourceDefinition\nmetadata:\n  name: x\nspec:\n  group: v1\n" +
            "  names: {kind: Pod2}\n  versions: [{name: v1}]\n---\napiVersion: v1/v1\nkind: Pod2\nmetadata: {name: p}\n"
        assertEquals(listOf(Kind.UNKNOWN_KIND), rig.read(fake).documents[1].problems.map { it.kind })
        assertEquals(1, rig.discovery.refreshes, "too soon after the last")
        rig.time += KubeManifestPort.MIN_REFRESH_INTERVAL
        repeat(3) { assertEquals(listOf(Kind.UNKNOWN_KIND), rig.read(fake).documents[1].problems.map { it.kind }) }
        assertEquals(2, rig.discovery.refreshes)
        rig.time += KubeManifestPort.APPLIED_WINDOW * 2
        rig.read(text)
        rig.read(fake)
        assertEquals(2, rig.discovery.refreshes, "once per name, however long the session")
    }

    /** Typing a CRD's name letter by letter is a new name at every letter (review M2 follow-up): it refreshes now and then. */
    @Test
    fun typingACrdsNameRefreshesDiscoveryAtMostEveryFewSeconds() = runTest {
        val rig = Rig(RefreshingDiscovery(CATALOG))
        val name = "widgets.example.com"
        val letter = 200.milliseconds
        for (end in 1..name.length) {
            rig.read(WIDGETS_CRD.replace("name: widgets.example.com", "name: ${name.take(end)}") + "---\n" + WIDGET)
            rig.time += letter
        }
        val typed = letter * name.length
        assertTrue(typed > KubeManifestPort.MIN_REFRESH_INTERVAL && typed < KubeManifestPort.MIN_REFRESH_INTERVAL * 2, "$typed")
        assertEquals(2, rig.discovery.refreshes, "${name.length} names in $typed")
    }

    /**
     * The server serves a CRD's kind only once it established the CRD, which can take a moment after the apply (A2
     * re-review): after `ApplyManifest` noted the CRD, reading its text refreshes discovery again, at most every few
     * seconds, until the kind is served or about a minute passed. Another CRD's note does not do it for this one.
     */
    @Test
    fun anAppliedCrdIsRefreshedForUntilItsKindIsServed() = runTest {
        val rig = Rig(RefreshingDiscovery(CATALOG))
        val text = "$WIDGETS_CRD---\n$WIDGET"
        rig.read(text)
        assertEquals(1, rig.discovery.refreshes)
        rig.time += KubeManifestPort.MIN_REFRESH_INTERVAL
        rig.port.definitionApplied("other.example.com")
        rig.read(text)
        assertEquals(1, rig.discovery.refreshes, "another CRD was applied")

        // Applied, not established yet: the next read refreshes at once, and then every few seconds.
        rig.port.definitionApplied("widgets.example.com")
        assertFalse(rig.read(text).documents[1].ready)
        assertEquals(2, rig.discovery.refreshes)
        repeat(5) { rig.read(text) }
        assertEquals(2, rig.discovery.refreshes, "not within a few seconds")
        rig.time += KubeManifestPort.MIN_REFRESH_INTERVAL
        assertFalse(rig.read(text).documents[1].ready)
        assertEquals(3, rig.discovery.refreshes)
        // Established now: the next refresh serves the kind, and nothing is refreshed for it after.
        rig.discovery.afterRefresh = KindCatalog(CATALOG.types + WIDGETS)
        rig.time += KubeManifestPort.MIN_REFRESH_INTERVAL
        assertTrue(rig.read(text).documents.all { it.ready })
        assertEquals(4, rig.discovery.refreshes)
        rig.time += KubeManifestPort.MIN_REFRESH_INTERVAL
        rig.read(text)
        assertEquals(4, rig.discovery.refreshes, "served now: nothing to refresh for")
    }

    /** A CRD that the server never establishes is refreshed for about a minute after its apply, then no more. */
    @Test
    fun anAppliedCrdIsRefreshedForAboutAMinuteAtMost() = runTest {
        val rig = Rig(RefreshingDiscovery(CATALOG))
        val text = "$WIDGETS_CRD---\n$WIDGET"
        rig.port.definitionApplied("widgets.example.com")
        var elapsed = Duration.ZERO
        while (elapsed < KubeManifestPort.APPLIED_WINDOW * 2) {
            rig.read(text)
            rig.time += 1.seconds
            elapsed += 1.seconds
        }
        val most = (KubeManifestPort.APPLIED_WINDOW / KubeManifestPort.MIN_REFRESH_INTERVAL).toInt() + 1
        assertTrue(rig.discovery.refreshes in 2..most, "${rig.discovery.refreshes}")
        val after = rig.discovery.refreshes
        repeat(10) {
            rig.time += KubeManifestPort.MIN_REFRESH_INTERVAL
            rig.read(text)
        }
        assertEquals(after, rig.discovery.refreshes, "the window closed")
    }

    /** A dry run that answers "namespace not found" can name the document of the text that makes it. */
    @Test
    fun aDocumentPointsAtTheNamespaceOfTheSameTextItStandsIn() = runTest {
        val namespace = "apiVersion: v1\nkind: Namespace\nmetadata:\n  name: shop\n"
        val inShop = CONFIG_MAP.replace("  name: settings\n", "  name: settings\n  namespace: shop\n")
        val documents = Rig().read("$inShop---\n$namespace---\n$CONFIG_MAP").documents
        assertEquals(listOf(1, null, null), documents.map { it.namespaceDocument })
    }

    @Test
    fun aDiscoveryThatFailedFailsTheReading() = runTest {
        val rig = Rig()
        rig.discovery.state.value = DiscoveryState.Failed(KubeFailure.Unreachable())
        assertEquals(KubeFailure.Unreachable(), rig.port.read(CONFIG_MAP, "team-a", null, rig.factory).failureOrNull())
    }

    // Namespaces

    @Test
    fun theManifestsNamespaceWinsTheDefaultFillsAndAClusterScopedKindTakesNone() = runTest {
        val rig = Rig()
        val own = rig.document(CONFIG_MAP.replace("  name: settings\n", "  name: settings\n  namespace: shop\n"))
        assertEquals(ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings"), own.target)
        assertFalse(own.namespaceFromDefault)
        val filled = rig.document(CONFIG_MAP)
        assertEquals(settings, filled.target)
        assertTrue(filled.namespaceFromDefault)
        assertEquals(
            listOf(ManifestProblem(Kind.NAMESPACE_MISSING, 4, 3, "metadata")),
            rig.document(CONFIG_MAP, defaultNamespace = null).problems,
        )
        val namespace = "apiVersion: v1\nkind: Namespace\nmetadata:\n  name: shop\n"
        val cluster = rig.document(namespace)
        assertEquals(ObjectRef(GroupKind.NAMESPACE, null, "shop"), cluster.target)
        assertFalse(cluster.namespaceFromDefault)
        assertTrue(cluster.ready)
        assertEquals(
            listOf(ManifestProblem(Kind.NAMESPACE_NOT_ALLOWED, 5, 14, "metadata.namespace")),
            rig.document(namespace + "  namespace: team-a\n").problems,
        )
        val blank = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\n  namespace: \"\"\n"
        assertEquals(listOf(ManifestProblem(Kind.IDENTITY_MISSING, 5, 14, "metadata.namespace")), rig.document(blank).problems)
    }

    // What an apply may not carry

    @Test
    fun theServersFieldsAreRefusedEachAtItsLine() = runTest {
        val text = """
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
              uid: 6a1f
              resourceVersion: "41"
              generation: 3
              creationTimestamp: "2026-12-01T08:00:00Z"
              deletionTimestamp: null
              deletionGracePeriodSeconds: 30
              selfLink: /api/v1/x
              annotations:
                kubectl.kubernetes.io/last-applied-configuration: '{}'
              managedFields:
              - manager: kubectl
            data:
              mode: fast
            status: {}
        """.trimIndent() + "\n"
        val problems = Rig().document(text).problems
        assertEquals(
            listOf(
                ManifestProblem(Kind.SERVER_FIELD, 18, 9, "status"),
                ManifestProblem(Kind.SERVER_FIELD, 15, 3, "metadata.managedFields"),
                ManifestProblem(Kind.SERVER_FIELD, 5, 8, "metadata.uid"),
                ManifestProblem(Kind.SERVER_FIELD, 6, 20, "metadata.resourceVersion"),
                ManifestProblem(Kind.SERVER_FIELD, 7, 15, "metadata.generation"),
                ManifestProblem(Kind.SERVER_FIELD, 8, 22, "metadata.creationTimestamp"),
                ManifestProblem(Kind.SERVER_FIELD, 9, 22, "metadata.deletionTimestamp"),
                ManifestProblem(Kind.SERVER_FIELD, 10, 31, "metadata.deletionGracePeriodSeconds"),
                ManifestProblem(Kind.SERVER_FIELD, 11, 13, "metadata.selfLink"),
                ManifestProblem(Kind.SERVER_FIELD, 13, 55, "metadata.annotations.kubectl.kubernetes.io/last-applied-configuration"),
            ),
            problems,
        )
    }

    @Test
    fun theServersFieldsGoInOneActionWithAnExactText() = runTest {
        val text = """
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
              namespace: team-a
              uid: 6a1f # copied
              resourceVersion: "41"
              annotations:
                kubectl.kubernetes.io/last-applied-configuration: |
                  {"data":{"mode":"fast"}}
              managedFields:
              - manager: kubectl
                operation: Update
                fieldsV1:
                  f:data: {}
              labels:
                app: web
            data:
              mode: fast
            ---
            apiVersion: v1
            kind: Namespace
            metadata:
              creationTimestamp: null
              name: team-a
            spec:
              finalizers:
              - kubernetes
            status:
              phase: Active
        """.trimIndent() + "\n"
        val rig = Rig()
        val removed = rig.withoutServerFields(text)
        val expected = """
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
              namespace: team-a
              labels:
                app: web
            data:
              mode: fast
            ---
            apiVersion: v1
            kind: Namespace
            metadata:
              name: team-a
            spec:
              finalizers:
              - kubernetes
        """.trimIndent() + "\n"
        assertEquals(expected, removed.text)
        assertEquals(listOf(6..15, 24..24, 29..30), removed.removed)
        assertEquals(emptyList(), removed.unplaced)
        assertTrue(rig.read(removed.text).documents.all { it.ready })
        // Nothing to remove: the same text.
        assertEquals(expected, rig.withoutServerFields(expected).text)
        assertEquals(emptyList(), rig.withoutServerFields(expected).removed)
    }

    @Test
    fun aServersFieldTheLinesCannotHoldIsListedAndTheTextKeepsIt() = runTest {
        val text = "apiVersion: v1\nkind: ConfigMap\nmetadata: {name: settings, uid: x}\ndata:\n  mode: fast\nstatus: {}\n"
        val removed = Rig().withoutServerFields(text)
        assertEquals("apiVersion: v1\nkind: ConfigMap\nmetadata: {name: settings, uid: x}\ndata:\n  mode: fast\n", removed.text)
        assertEquals(listOf(6..6), removed.removed)
        assertEquals(listOf(ManifestProblem(Kind.SERVER_FIELD, 3, 33, "metadata.uid")), removed.unplaced)
        // Not a manifest at all: nothing to remove, the problems are the reading's.
        assertEquals("a: [\n", Rig().withoutServerFields("a: [\n").text)
    }

    @Test
    fun aMaskedValuesMarkerIsRefusedWhereverItStands() = runTest {
        val rig = Rig()
        val value = rig.document(CONFIG_MAP.replace("mode: fast", "mode: \"⟪masked:0123456789abcdef0123456789abcdef:0⟫\""))
        assertEquals(listOf(ManifestProblem(Kind.MASKED_TOKEN, 6, 9, "data.mode")), value.problems)
        val key = rig.document(CONFIG_MAP.replace("mode: fast", "⟪masked:x: fast"))
        assertEquals(listOf(Kind.MASKED_TOKEN), key.problems.map { it.kind })
    }

    /**
     * A Secret's values written in the text, not sealed at entry (A6): refused, its keys shown, nothing of a value
     * kept. `SecretSealingTest` has the sealed ones.
     */
    @Test
    fun aSecretsTypedValuesAreRefused() = runTest {
        val rig = Rig()
        val text = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\ndata:\n  password: $SECRET_VALUE\nstringData:\n  token: plain\n" +
            "type: Opaque\n"
        val document = rig.document(text)
        assertEquals(
            listOf(
                ManifestProblem(Kind.SECRET_VALUES, 6, 13, "data.password"),
                ManifestProblem(Kind.SECRET_VALUES, 8, 10, "stringData.token"),
            ),
            document.problems,
        )
        assertIs<ManifestPreparation.Invalid>(rig.prepare(document))
        assertTrue(rig.client.calls.isEmpty(), "nothing is read for it")
        assertEquals(listOf(Kind.SECRET_VALUES), rig.document("apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\ndata: x\n").kinds())
        // A Secret without values (labels, type) is applied like any other object.
        val empty = rig.ready(
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\n  labels:\n    team: payments\ndata: {}\ntype: Opaque\n",
        )
        assertFalse(SECRET_VALUE in empty.body)
        assertTrue(rig.ready("apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\nstringData: null\n").manifest.isNew)
    }

    private fun ManifestDocument.kinds() = problems.map { it.kind }

    // The existence read and the body

    @Test
    fun aNewObjectsBodyCarriesTheDefaultNamespaceAndNoVersion() = runTest {
        val rig = Rig()
        val read = rig.client.calls.size
        val document = rig.document(CONFIG_MAP)
        assertEquals(read, rig.client.calls.size, "reading the text reads no object")
        val rendered = assertIs<RenderedManifest.Body>(rig.port.rendered(document, rig.factory))
        assertEquals(
            """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"team-a"},"data":{"mode":"fast"}}""",
            rendered.body,
        )
        val manifest = rendered.manifest
        assertTrue(manifest.isNew)
        assertNull(manifest.live)
        assertSame(document, manifest.document)
        assertEquals(settings, manifest.ref)
        assertEquals("v1", manifest.apiVersion)
        assertEquals(Objects.fields(Json.parseToJsonElement(rendered.body).jsonObject), manifest.content)
        val get = rig.client.calls.single()
        assertEquals(Verb.GET, get.verb)
        assertEquals("/api/v1/namespaces/team-a/configmaps/settings", get.path)
    }

    @Test
    fun anExistingObjectsBodyCarriesTheVersionOfTheOneReadTheDiffShows() = runTest {
        val rig = Rig()
        rig.client.put(CONFIG_MAPS_RESOURCE, live("7"))
        val document = rig.document(CONFIG_MAP)
        val first = assertIs<RenderedManifest.Body>(rig.port.rendered(document, rig.factory))
        assertEquals(
            """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"team-a","resourceVersion":"7"},"data":{"mode":"fast"}}""",
            first.body,
        )
        val base = checkNotNull(first.manifest.live)
        assertEquals("7", base.resourceVersion)
        assertEquals("uid-settings", base.uid)
        assertEquals(FieldNode.Text("slow"), base.content.at("data", "mode"))
        assertEquals(FieldNode.Text("7"), first.manifest.content.at("metadata", "resourceVersion"))
        assertEquals("kubectl", base.ownership.ownersOf(ObjectPath.of("data", "mode")).single().manager)
        assertEquals(1, rig.client.calls.count { it.verb == Verb.GET }, "one read, for the base and the version alike")

        // Changed since: the next prepare reads again and carries the new version with the new base, never a mix.
        rig.client.put(CONFIG_MAPS_RESOURCE, EditFixtures.obj(live("8").raw.toString().replace("slow", "medium")))
        val second = assertIs<RenderedManifest.Body>(rig.port.rendered(document, rig.factory))
        assertTrue("\"resourceVersion\":\"${second.manifest.live?.resourceVersion}\"" in second.body)
        assertEquals(FieldNode.Text("medium"), second.manifest.live?.content?.at("data", "mode"))
        assertEquals(2, rig.client.calls.count { it.verb == Verb.GET })
    }

    @Test
    fun theVersionGoesAfterTheNamespaceTheManifestNames() = runTest {
        val rig = Rig()
        rig.client.put(CONFIG_MAPS_RESOURCE, live("9", namespace = "shop"))
        val text = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  labels: {a: b}\n  namespace: shop\n  name: settings\ndata:\n" +
            "  mode: fast\n"
        assertEquals(
            """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"labels":{"a":"b"},"namespace":"shop","name":"settings","resourceVersion":"9"},"data":{"mode":"fast"}}""",
            rig.ready(text).body,
        )
    }

    @Test
    fun aClusterScopedObjectIsReadWithoutANamespaceAndItsBodyCarriesNone() = runTest {
        val rig = Rig()
        val body = rig.ready("apiVersion: v1\nkind: Namespace\nmetadata:\n  name: shop\n").body
        assertEquals("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"shop"}}""", body)
        assertEquals("/api/v1/namespaces/shop", rig.client.calls.single().path)
    }

    @Test
    fun aForbiddenReadOffersNoApplyAndOtherFailuresAreHandedOn() = runTest {
        val rig = Rig()
        val document = rig.document(CONFIG_MAP)
        rig.client.failNext(Verb.GET, KubeFixtures.apiError(403, "Forbidden"))
        val forbidden = assertIs<KubeFailure.Forbidden>(assertIs<ManifestPreparation.Failed>(rig.prepare(document)).failure)
        assertEquals("team-a", forbidden.namespace)
        rig.client.failNext(Verb.GET, KubeFixtures.apiError(500, "InternalError"))
        assertIs<KubeFailure.Server>(assertIs<ManifestPreparation.Failed>(rig.prepare(document)).failure)
        rig.client.failNext(Verb.GET, KubeFixtures.unreachable())
        assertIs<KubeFailure.Unreachable>(assertIs<ManifestPreparation.Failed>(rig.prepare(document)).failure)
    }

    @Test
    fun aLiveObjectCutWhenReadCannotBeDiffed() = runTest {
        val rig = Rig()
        rig.client.put(CONFIG_MAPS_RESOURCE, live())
        rig.client.failNext(Verb.GET, KubeException.Decode("too many values", overLimit = true))
        assertEquals(listOf(ManifestProblem(Kind.LIVE_OBJECT_CUT)), rig.invalid(rig.document(CONFIG_MAP)))
    }

    /** The base of an existing Secret is the edit port's: masked, with the fingerprints the write channel's answer gets. */
    @Test
    fun theLiveBaseIsMaskedWithTheEditPortsFingerprints() = runTest {
        val rig = Rig()
        rig.client.put(SECRETS_RESOURCE, EditFixtures.secret())
        val manifest = rig.ready(
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\n  labels:\n    team: billing\ntype: Opaque\n",
        ).manifest
        val base = checkNotNull(manifest.live)
        val password = assertIs<FieldNode.Masked>(base.content.at("data", "password"))
        assertEquals(rig.masking.fingerprints.of(EditFixtures.PASSWORD), password.fingerprint)
        assertFalse(EditFixtures.PASSWORD in base.text || EditFixtures.PASSWORD in base.content.toString())
        assertEquals("41", base.resourceVersion)
    }

    @Test
    fun aDocumentIsCheckedAgainOnDiscoveryAsItIsNow() = runTest {
        val rig = Rig()
        val document = rig.document(CONFIG_MAP)
        rig.discovery.state.value = DiscoveryState.Ready(KindCatalog(CATALOG.types.filter { it.gvk.kind != "ConfigMap" }))
        assertEquals(listOf(Kind.UNKNOWN_KIND), rig.invalid(document).map { it.kind })
        assertTrue(rig.client.calls.isEmpty())
    }

    /** A document is data the screen holds: one that no longer matches its own text is refused before any read. */
    @Test
    fun aDocumentThatDoesNotMatchItsTextIsRefusedAsChanged() = runTest {
        val rig = Rig()
        val read = rig.document(CONFIG_MAP)
        fun of(
            namespace: String = "team-a",
            index: Int = 0,
            lines: IntRange = read.lines,
            apiVersion: String = "v1",
            target: ObjectRef? = read.target,
            fromDefault: Boolean = true,
        ) =
            rig.factory.manifestDocument(CONFIG_MAP, namespace, index, lines, apiVersion, target, fromDefault)
        val changed = listOf(
            of(target = ObjectRef(GroupKind.CONFIG_MAP, "team-a", "other")),
            of(target = ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")),
            of(apiVersion = "v2"),
            of(lines = 1..3),
            of(fromDefault = false),
            of(index = 1),
            // The namespace the read put in is not the one it is prepared with.
            of(namespace = "shop"),
        )
        for (document in changed) {
            assertEquals(listOf(ManifestProblem(Kind.IDENTITY_CHANGED)), rig.invalid(document), "$document")
        }
        assertTrue(rig.client.calls.isEmpty())
        // The same fields as the read made: prepared.
        assertIs<RenderedManifest.Body>(rig.port.rendered(of(), rig.factory))
    }

    @Test
    fun aDocumentWithAProblemIsNotPreparedAndNothingIsRead() = runTest {
        val rig = Rig()
        val document = rig.document(CONFIG_MAP + "status: {}\n")
        assertEquals(listOf(ManifestProblem(Kind.SERVER_FIELD, 7, 9, "status")), rig.invalid(document))
        assertTrue(rig.client.calls.isEmpty())
    }

    @Test
    fun theSchemasAdviceIsAHintAtItsLineOfThePreferredVersionOnly() = runTest {
        val schema = SchemaReader { _, _ ->
            SchemaReading(
                listOf(SchemaHint(ObjectPath.of("data", "mode"), SchemaHint.Kind.TYPE_MISMATCH)),
                mapOf(FieldPath(listOf(FieldStep.Key("spec"), FieldStep.Key("ports"))) to listOf("port")),
                truncated = false,
            )
        }
        val rig = Rig(schema = schema)
        val manifest = rig.ready(CONFIG_MAP).manifest
        assertEquals(listOf(ManifestProblem(Kind.TYPE_MISMATCH, 6, 9, "data.mode")), manifest.hints)
        assertEquals(listOf("port"), manifest.listKeys.at(FieldPath(listOf(FieldStep.Key("spec"), FieldStep.Key("ports")))))
        val v1 = rig.ready("apiVersion: autoscaling/v1\nkind: HorizontalPodAutoscaler\nmetadata:\n  name: web\n").manifest
        assertEquals(emptyList(), v1.hints)
        assertTrue(v1.statusSubresource)
    }

    @Test
    fun theBodyIsCanonicalAndReadsBackToItself() = runTest {
        val rig = Rig()
        val text = """
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
            data:
              octal: "0777"
              multi: |
                line one
                line two
              quoted: "tab\there"
              emoji: 🚀
              empty: ""
            binaryData: {}
        """.trimIndent() + "\n"
        val body = rig.ready(text).body
        assertEquals(body, KubeObject.parse(body).raw.toString())
        val data = (Json.parseToJsonElement(body) as JsonObject).getValue("data").jsonObject
        assertEquals("line one\nline two\n", (data.getValue("multi") as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("0777", (data.getValue("octal") as kotlinx.serialization.json.JsonPrimitive).content)
    }
}
