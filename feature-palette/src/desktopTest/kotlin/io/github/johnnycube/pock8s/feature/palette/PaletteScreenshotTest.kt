package io.github.johnnycube.pock8s.feature.palette

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterHits
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NameCut
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.SearchScope
import io.github.johnnycube.pock8s.domain.model.SearchStatus
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.palette.PaletteVerb
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteContext
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteSuggestions
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolvePaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.SuggestionRequest
import io.github.johnnycube.pock8s.ui.layout.LocalScreenEdges
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.TextRoom
import io.github.johnnycube.pock8s.ui.testing.standsOnOneLine
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The palette in the matrix, with rows built by the real resolver and the domain's suggestions over the fixture catalog,
 * three clusters and a namespace listing.
 */
class PaletteScreenshotTest {
    private val history = PickerHistory(
        favourites = listOf("deploy kube-system", "po -l app=api"),
        recents = listOf("wd -A", "ns payments", "svc"),
    )
    private val pods = listOf(
        Fixtures.podRow("api-7d9f8-x2k4q", namespace = "payments"),
        Fixtures.podRow("api-7d9f8-9mzt1", namespace = "payments", state = HealthState.FAILED, reason = "CrashLoopBackOff"),
        Fixtures.podRow("api-gateway-6b5d-pq2rs", namespace = "payments", state = HealthState.PROGRESSING, reason = "ContainerCreating"),
    )
    private val lab = Fixtures.cluster(writePolicy = WritePolicy.OPEN, defaultNamespace = "apps")
    private val clusters = listOf(
        lab,
        Fixtures.cluster(id = "prod", name = "prod-eu-1", code = "PRD", environment = Environment.PRODUCTION),
        Fixtures.cluster(id = "stage", name = "staging", code = "STG", environment = Environment.STAGING, writePolicy = WritePolicy.OPEN),
    )
    private val browse = BrowseContext(lab, NamespaceScope.Named("shop"), GroupKind.DEPLOYMENT)

    /** The listing as `ObserveNamespaces` gives it: `shop` is current, `kube-system` and `payments` were used lately. */
    private fun namespaces(source: NamespaceSource, names: List<String>, failure: KubeFailure? = null) = NamespaceChoices(
        names = names,
        source = source,
        current = NamespaceScope.Named("shop"),
        previous = NamespaceScope.Named("payments"),
        favourites = emptyList(),
        recents = listOf("kube-system", "payments"),
        manualEntry = source != NamespaceSource.LISTED,
        failure = failure,
    )

    private val listed = namespaces(
        NamespaceSource.LISTED,
        listOf("apps", "cert-manager", "default", "flux-system", "kube-node-lease", "kube-public", "kube-system", "payments", "shop"),
    )

    /** What `ObserveNamespaces` falls back to: the kubeconfig namespace, the current, previous and recent ones. */
    private val remembered = listOf("apps", "shop", "payments", "kube-system")

    private fun state(
        line: String,
        catalog: KindCatalog = Fixtures.catalog,
        objects: List<ResourceRow> = emptyList(),
        namespaces: NamespaceChoices? = null,
        notice: PaletteNotice? = null,
        role: AccessRole? = null,
        selection: ObjectRef? = null,
        scope: SearchScope = SearchScope.CLUSTER,
        hits: List<ClusterHits> = emptyList(),
        clusters: List<ClusterConfig> = this.clusters,
        history: PickerHistory = this.history,
        browse: BrowseContext = this.browse,
    ): PaletteState {
        // What `CheckPaletteVerb` and `ObserveKinds` make of the role's rules review in the namespace in view.
        val denied = if (role != null && selection != null && line == "logs") {
            (role.rules.check(ActionPermissions.LOGS, "shop") as? AccessAnswer.Denied)
                // The permission cache fills in whom it was denied to; with that the row offers Copy check.
                ?.let { mapOf(PaletteVerb.LOGS to it.missing.copy(subject = role.subject)) }
        } else {
            null
        }
        val restricted = PaletteRows.Restricted(
            role?.let { acting ->
                catalog.preferred
                    .filter { acting.rules.check(AccessQuery("list", it.group, it.plural), "shop") is AccessAnswer.Denied }
                    .map { it.groupKind }
                    .toSet()
            }.orEmpty(),
            browse.namespace,
        )
        val context = PaletteContext(browse, catalog, clusters, selection = selection, denied = denied.orEmpty())
        val suggestions = PaletteSuggestions.of(SuggestionRequest(line, line.length, context), namespaces)
        val command = suggestions.topHit ?: line
        val resolution = ResolvePaletteCommand(TestWriteAuthority(sha256 = FakeSha256).guard)(command, context)
        return PaletteState(
            input = line,
            caret = line.length,
            rows = PaletteRows.build(line, command, resolution, suggestions, catalog, clusters, history, objects, restricted, scope, hits),
            kindsKnown = true,
            accept = suggestions.accept,
            ghost = suggestions.ghost,
            notice = notice,
            scope = scope,
        )
    }

    private fun palette(name: String, state: PaletteState) =
        ScreenshotMatrix.capture("palette-$name") { PaletteScreen(state, onIntent = {}) }

    @Test fun `empty with pins and recents`() = palette("empty", state(""))

    @Test fun `kinds completing a word`() = palette("kinds", state("de"))

    @Test fun `a resolved line`() = palette("resolved", state("deploy kube-system /api"))

    /** A selector of several requirements and a text filter go with the kind. */
    @Test fun `a line with a label selector`() = palette("selector", state("po shop -l env in (prod, staging),tier=web /api"))

    /** A selector the server would refuse: the reason in place of what the line would do, nothing runs. */
    @Test fun `a refused label selector`() = palette("selector-refused", state("po -l env in (prod, staging"))

    @Test fun `ambiguous kind`() = palette(
        "ambiguous",
        state("wd", KindCatalog(Fixtures.catalog.types + Fixtures.widgets.copy(gvk = Fixtures.gvk("other.io", "v1", "Widget")))),
    )

    @Test fun `write verb not available`() = palette("not-available", state("restart"))

    private val demo = Fixtures.cluster(
        id = ClusterId.DEMO.value,
        name = "demo",
        code = "DEMO",
        environment = Environment.PRODUCTION,
        writePolicy = WritePolicy.WRITE_WINDOW,
        defaultNamespace = "shop",
    )

    @Test fun `apply on the demo cluster`() =
        palette("not-in-demo", state("apply", clusters = clusters + demo, browse = browse.copy(cluster = demo)))

    /** The demo cluster among the others says so in a word, in the cluster rows and in the rows of a search. */
    @Test fun `the demo cluster among the clusters`() = palette("contexts-demo", state("po @", clusters = clusters + demo))

    @Test
    fun `the demo cluster among the clusters in large text`() =
        ScreenshotMatrix.captureLargeFont("palette-contexts-demo", height = 1300) {
            PaletteScreen(state("po @", clusters = clusters + demo), onIntent = {})
        }

    @Test
    fun `the demo cluster is said in words`() {
        val hits = listOf(ClusterHits(demo.id, SearchStatus.DONE, emptyList()))
        val states = listOf(
            state("po @", clusters = clusters + demo),
            state("api", scope = SearchScope.ALL_CLUSTERS, hits = hits, clusters = clusters + demo),
        )
        val variant = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)
        for (state in states) {
            ScreenshotMatrix.render(variant, content = { PaletteScreen(state, onIntent = {}) }) {
                onNodeWithText("Demo", useUnmergedTree = true).assertExists()
            }
        }
        val row = state("apply", clusters = listOf(demo), browse = browse.copy(cluster = demo))
        ScreenshotMatrix.render(variant, content = { PaletteScreen(row, onIntent = {}) }) {
            onNodeWithText("The demo cluster does not apply manifests.", substring = true, useUnmergedTree = true).assertExists()
        }
    }

    @Test fun `object search`() = palette("objects", state("api", objects = pods))

    /** Objects without health show the kind's icon, not the glyph of Unknown. */
    @Test fun `object search in a kind without health`() =
        palette("objects-no-health", state("api", objects = pods.map { it.copy(health = HealthVerdict.None) }))

    /**
     * All clusters, a result row per cluster: found, cut at a page, sign in (a tap, never by itself), not reachable, no
     * permission, and one still searching with what its live lists already hold.
     */
    @Test fun `search across clusters with a row per cluster`() {
        val north = Fixtures.cluster(id = "north", name = "north-berlin", code = "NOR", environment = Environment.PRODUCTION)
        val dev = Fixtures.cluster(id = "dev", name = "dev-sandbox", code = "DEV", environment = Environment.DEVELOPMENT)
        val all = clusters + listOf(north, dev)
        val (prod, stage) = clusters[1] to clusters[2]
        fun ref(kind: GroupKind, namespace: String?, name: String) = ObjectRef(kind, namespace, name)
        val hits = listOf(
            ClusterHits(
                lab.id,
                SearchStatus.DONE,
                listOf(ref(GroupKind.DEPLOYMENT, "payments", "api"), ref(GroupKind.SERVICE, "payments", "api-gateway")),
            ),
            ClusterHits(prod.id, SearchStatus.SIGN_IN, failure = KubeFailure.LoginRequired(IdentityId("ops"))),
            ClusterHits(
                stage.id,
                SearchStatus.CUT,
                listOf(ref(GroupKind.POD, "payments", "api-7d9f8-x2k4q")),
                cut = listOf(NameCut(GroupKind.POD, 200, 1450)),
            ),
            ClusterHits(north.id, SearchStatus.UNREACHABLE, failure = KubeFailure.Timeout),
            ClusterHits(dev.id, SearchStatus.SEARCHING, listOf(ref(GroupKind.CONFIG_MAP, "apps", "api-config"))),
        )
        palette("search-all-clusters", state("api", scope = SearchScope.ALL_CLUSTERS, hits = hits, clusters = all))
    }

    @Test fun `search across clusters where one may list nothing`() {
        val prod = clusters[1]
        val hits = listOf(
            ClusterHits(lab.id, SearchStatus.PARTIAL, emptyList()),
            ClusterHits(prod.id, SearchStatus.FORBIDDEN),
            ClusterHits(clusters[2].id, SearchStatus.WAITING),
        )
        palette("search-forbidden", state("nothing-like-this", scope = SearchScope.ALL_CLUSTERS, hits = hits))
    }

    @Test fun `namespaces matching the word with the best match as top hit and ghost`() =
        palette("namespaces", state("deploy kub", namespaces = listed))

    @Test fun `clusters for a context with their environment`() = palette("contexts", state("po kube-system @"))

    @Test fun `the parts that may follow a complete namespace`() = palette("next", state("deploy kube-system "))

    @Test fun `namespaces not listable fall back to remembered ones and say so`() = palette(
        "namespaces-forbidden",
        state(
            "deploy ",
            namespaces = namespaces(
                NamespaceSource.FALLBACK,
                remembered,
                KubeFailure.Forbidden(AccessQuery("list", "", "namespaces"), null),
            ),
            notice = PaletteNotice.FORBIDDEN,
        ),
    )

    /** The palette finds the kinds each of the three roles may not list and labels them restricted. */
    @Test fun `kinds of the three roles with the restricted ones labelled`() = AccessRoles.all.forEach { role ->
        palette("kinds-${roleName(role)}", state("s", role = role))
    }

    @Test fun `a restricted kind still resolves and says what to expect`() =
        palette("restricted-kind", state("secrets", role = AccessRoles.namespaceViewer))

    /** `logs` for the three roles on a pod; the narrow role lacks `get pods/log` and is told ahead of time. */
    @Test fun `logs of the three roles with the denied one named`() = AccessRoles.all.forEach { role ->
        palette("logs-${roleName(role)}", state("logs", role = role, selection = ObjectRef(GroupKind.POD, "shop", "api-7d9f8-x2k4q")))
    }

    @Test fun `access opens My Access`() = palette("access", state("access"))

    private fun roleName(role: AccessRole) = when (role) {
        AccessRoles.clusterAdmin -> "cluster-admin"
        AccessRoles.namespaceViewer -> "namespace-viewer"
        else -> "narrow-role"
    }

    @Test fun `namespaces still loading offer remembered ones and a quiet notice`() = palette(
        "namespaces-loading",
        state("deploy ", namespaces = namespaces(NamespaceSource.FALLBACK, remembered), notice = PaletteNotice.LOADING),
    )

    private val longLines = PickerHistory(
        favourites = listOf("deploy shop -l app.kubernetes.io/part-of=checkout /api"),
        recents = listOf("deploy shop kubernetes web", "ns payments-processing-production-eu-central-1"),
    )

    /** On a phone held sideways the keyboard leaves room for the input and what is suggested first. */
    private fun sideways(state: PaletteState): @Composable () -> Unit = {
        CompositionLocalProvider(LocalScreenEdges provides EDGES) {
            PaletteScreen(state, onIntent = {}, keyboard = WindowInsets(bottom = KEYBOARD.dp))
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().height(KEYBOARD.dp).background(Color.Gray))
        }
    }

    @Test
    fun `a phone held sideways with the keyboard open`() =
        ScreenshotMatrix.captureWindow("palette-resolved", "sideways-keyboard", 915, 412, content = sideways(state("deploy")))

    @Test
    fun `held sideways the input and the first suggestion are seen above the keyboard`() {
        for (fontScale in listOf(1f, 1.3f)) {
            ScreenshotMatrix.renderWindow(915, 412, fontScale = fontScale, content = sideways(state("deploy"))) {
                val first = state("deploy").rows.first()
                val row = onNodeWithTag(PaletteTags.row(first)).getUnclippedBoundsInRoot()
                val input = onNodeWithTag(PaletteTags.INPUT).getUnclippedBoundsInRoot()
                val list = onNodeWithTag(PaletteTags.LIST).getUnclippedBoundsInRoot()
                assertTrue(list.top >= 24.dp, "under the status bar at $fontScale: ${list.top}")
                assertTrue(row.top >= list.top, "the first suggestion is cut at $fontScale: ${row.top} above ${list.top}")
                assertTrue(row.bottom <= list.bottom, "the first suggestion is cut at $fontScale: ${row.bottom} below ${list.bottom}")
                assertTrue(list.bottom <= input.top, "the list is under the input at $fontScale: ${list.bottom} below ${input.top}")
                assertTrue(input.bottom <= (412 - KEYBOARD).dp, "under the keyboard at $fontScale: ${input.bottom}")
                assertTrue(input.left >= 44.dp, "under the camera")
                onNodeWithTag(PaletteTags.token("-A")).assertExists()
            }
        }
    }

    /** At twice the font a line and a name wrap instead of losing their middle, and a cluster's code stays one word. */
    @Test
    fun `pinned and recent lines in large text`() = ScreenshotMatrix.captureLargeFont("palette-empty", height = 1500) {
        PaletteScreen(state("", history = longLines), onIntent = {})
    }

    /** Beside its buttons a line had nine characters, and a word such as kubernetes broke. */
    @Test
    fun `a pinned or recent line has the width of its row in large text`() {
        val state = state("", history = longLines)
        ScreenshotMatrix.renderWindow(320, 1500, fontScale = 2f, content = { PaletteScreen(state, onIntent = {}) }) {
            val lines = state.rows.filter { it is PaletteRow.Pin || it is PaletteRow.Recent }
            assertTrue(lines.size >= 3, "${lines.size}")
            lines.forEach { row ->
                val whole = onNodeWithTag(PaletteTags.row(row)).getUnclippedBoundsInRoot()
                val insert = onNodeWithTag(PaletteTags.insert(row)).getUnclippedBoundsInRoot()
                assertTrue(insert.bottom >= whole.bottom - 7.dp, "the buttons of ${PaletteTags.row(row)} stand beside its line")
            }
        }
    }

    @Test
    fun `clusters in large text`() = ScreenshotMatrix.captureLargeFont("palette-contexts", height = 1100) {
        PaletteScreen(state("po @"), onIntent = {})
    }

    @Test
    fun `kinds in large text`() = ScreenshotMatrix.captureLargeFont("palette-kinds-namespace-viewer", height = 1500) {
        PaletteScreen(state("s", role = AccessRoles.namespaceViewer), onIntent = {})
    }

    /** Names as long as the built-in kinds have them, for an account that may list none of them. */
    private val webhooks = state(
        "webhook",
        catalog = KindCatalog(
            Fixtures.catalog.types + listOf("MutatingWebhookConfiguration", "ValidatingWebhookConfiguration").map { kind ->
                Fixtures.widgets.copy(
                    gvk = Fixtures.gvk("admissionregistration.k8s.io", "v1", kind),
                    plural = "${kind.lowercase()}s",
                    namespaced = false,
                    singular = kind.lowercase(),
                    shortNames = emptyList(),
                )
            },
        ),
        role = AccessRoles.namespaceViewer,
    )

    @Test
    fun `restricted kinds with long names`() {
        palette("kinds-long-names", webhooks)
        ScreenshotMatrix.captureWindow("palette-kinds-long-names", "narrow", 320, 640) { PaletteScreen(webhooks, onIntent = {}) }
        ScreenshotMatrix.captureLargeFont("palette-kinds-long-names", height = 1100) { PaletteScreen(webhooks, onIntent = {}) }
    }

    /** Regression: beside a long name the word had one letter on each line, and its row pushed the others out of view. */
    @Test
    fun `restricted stands on one line beside or under a long name`() {
        val kinds = webhooks.rows.filterIsInstance<PaletteRow.Kind>()
        assertEquals(2, kinds.count { it.restricted }, "$kinds")
        for (width in listOf(320, 360, 400)) {
            for (scale in listOf(1f, 1.29f, 2f)) {
                ScreenshotMatrix.renderWindow(width, 1500, fontScale = scale, content = { PaletteScreen(webhooks, onIntent = {}) }) {
                    val words = onAllNodes(hasText("restricted"), useUnmergedTree = true).fetchSemanticsNodes()
                    assertEquals(kinds.size, words.size)
                    words.forEach { assertTrue(it.standsOnOneLine(), "restricted at $width dp and $scale") }
                    // The name, the word and the group, each on a line of its own at most.
                    if (scale < 1.3f) {
                        kinds.forEach { kind ->
                            val row = onNodeWithTag(PaletteTags.row(kind)).getUnclippedBoundsInRoot()
                            val height = row.bottom - row.top
                            assertTrue(height <= 84.dp, "${kind.plural} is $height high at $width dp and $scale")
                        }
                    }
                }
            }
        }
    }

    /** Regression: beside "This cluster" the other chip had no width left, so it was not seen and its row was 400 dp high. */
    @Test
    fun `both chips of the search scope are in view and whole in large text`() {
        for (height in listOf(640, 1100)) {
            for (scale in listOf(2f, 1.3f, 1f)) {
                val at = "320 x $height dp at $scale"
                val intents = mutableListOf<PaletteIntent>()
                ScreenshotMatrix.renderWindow(320, height, fontScale = scale, content = {
                    PaletteScreen(webhooks, onIntent = intents::add)
                }) {
                    val list = onNodeWithTag(PaletteTags.LIST).getUnclippedBoundsInRoot()
                    val chips = listOf(SearchScope.CLUSTER to "This cluster", SearchScope.ALL_CLUSTERS to "All clusters")
                    for ((scope, label) in chips) {
                        val bounds = onNodeWithTag(PaletteTags.scope(scope)).getUnclippedBoundsInRoot()
                        assertTrue(bounds.right - bounds.left >= 48.dp, "$label has no width, $at: $bounds")
                        assertTrue(bounds.left >= 0.dp && bounds.right <= 320.dp, "$label is cut at the side, $at: $bounds")
                        assertTrue(bounds.top >= list.top && bounds.bottom <= list.bottom, "$label is out of view, $at: $bounds")
                    }
                    for ((scope, label) in chips) {
                        val text = onNode(hasText(label), useUnmergedTree = true).fetchSemanticsNode()
                        assertTrue(text.standsOnOneLine(), "$label is broken, $at")
                        onNodeWithTag(PaletteTags.scope(scope)).assertIsDisplayed().performClick()
                        assertEquals<PaletteIntent?>(PaletteIntent.SetScope(scope), intents.lastOrNull(), at)
                    }
                }
            }
        }
    }

    private val everyEnvironment = clusters + Fixtures.cluster(
        id = "dev",
        name = "dev-sandbox",
        code = "DEV",
        environment = Environment.DEVELOPMENT,
    )
    private val waiting = state(
        "api",
        scope = SearchScope.ALL_CLUSTERS,
        hits = everyEnvironment.map { ClusterHits(it.id, SearchStatus.WAITING) },
        clusters = everyEnvironment,
    )

    /** Both rows a cluster has: the one that switches to it and the one of a search in all clusters. */
    @Test
    fun `a cluster's rows write its environment once and whole in large text`() {
        val words = mapOf("prod-eu-1" to "Production", "staging" to "Staging", "homelab" to "Lab", "dev-sandbox" to "Development")
        for (state in listOf(state("po @", clusters = everyEnvironment), waiting)) {
            for (scale in listOf(1f, 2f)) {
                ScreenshotMatrix.renderWindow(320, 1500, fontScale = scale, content = { PaletteScreen(state, onIntent = {}) }) {
                    for ((cluster, word) in words) {
                        val row = onNode(hasText(cluster) and hasText(word)).fetchSemanticsNode().config
                        val heard = row[SemanticsProperties.Text].map { it.text } +
                            row.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                        assertEquals(1, heard.count { it == word }, "$heard")
                        onAllNodes(hasText(word), useUnmergedTree = true).fetchSemanticsNodes()
                            .forEach { assertTrue(it.standsOnOneLine(), "$word at $scale") }
                    }
                }
            }
        }
    }

    @Test
    fun `no line, name or code is cut in large text`() {
        val room = TextRoom(2f) { Pock8sTheme.type.mono }
        val largeText = { state: PaletteState, check: DesktopComposeUiTest.() -> Unit ->
            ScreenshotMatrix.renderWindow(320, 1500, fontScale = 2f, content = { PaletteScreen(state, onIntent = {}) }, block = check)
        }
        largeText(state("", history = longLines)) { (longLines.favourites + longLines.recents).forEach { room.assertWhole(this, it) } }
        largeText(state("po @")) {
            listOf("prod-eu-1", "staging", "homelab").forEach { room.assertWhole(this, it) }
            listOf("PRD", "STG").forEach { code ->
                val node = onAllNodes(hasText(code), useUnmergedTree = true).onFirst().fetchSemanticsNode()
                assertTrue(node.standsOnOneLine(), code)
            }
        }
    }

    private companion object {
        const val KEYBOARD = 236
        val EDGES = WindowInsets(left = 44.dp, top = 24.dp, right = 0.dp, bottom = 20.dp)
    }
}
