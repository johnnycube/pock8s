package io.github.johnnycube.pock8s.domain.usecase.browse

import app.cash.turbine.test
import app.cash.turbine.ReceiveTurbine
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.palette.GrammarPart
import io.github.johnnycube.pock8s.domain.palette.MatchTier
import io.github.johnnycube.pock8s.domain.palette.PaletteEdit
import io.github.johnnycube.pock8s.domain.palette.PaletteSlot
import io.github.johnnycube.pock8s.domain.palette.TextMatch
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ObservePaletteSuggestionsTest {
    private val lab = Fixtures.cluster(id = "lab", name = "homelab", code = "LAB", defaultNamespace = "apps")
    private val prod = Fixtures.cluster(id = "prod", name = "prod-eu-1", code = "PRD")
    private val sessions = FakeClusterSessions()
    private val navigation = FakeNavigationStateStore()
    private val suggest = ObservePaletteSuggestions(sessions, FakeClusterRepository(listOf(lab, prod)), navigation)
    private val context = PaletteContext(
        browse = BrowseContext(lab, NamespaceScope.Named("shop"), GroupKind.POD),
        catalog = Fixtures.catalog,
        clusters = listOf(lab, prod),
    )

    private fun listing(cluster: ClusterConfig) =
        sessions.session(cluster.id).resources.table(ObserveNamespaces.NAMESPACES.groupKind, NamespaceScope.ClusterWide)

    private fun listed(vararg names: String) {
        listing(lab).value = ListState.Ready(Fixtures.namespaceTable(*names))
    }

    init {
        navigation.state(lab.id).value = navigation.state(lab.id).value.withNamespace(NamespaceScope.Named("shop"))
        navigation.recentList(lab.id, HistoryType.NAMESPACE).value = listOf("payments")
    }

    /** The first suggestions that are not waiting for the namespace list. */
    private suspend fun suggestions(line: String, caret: Int = line.length, context: PaletteContext = this.context): PaletteSuggestions =
        suggest(flowOf(SuggestionRequest(line, caret, context))).first { it.status != SuggestionStatus.LOADING }

    private fun PaletteSuggestions.names(): List<String> = items.filterIsInstance<PaletteSuggestion.Namespace>().map { it.name }

    /** Skips the emissions made while the listing was still on its way. */
    private suspend fun ReceiveTurbine<PaletteSuggestions>.awaitListed(): PaletteSuggestions {
        var item = awaitItem()
        while (item.status == SuggestionStatus.LOADING) item = awaitItem()
        return item
    }

    @Test
    fun anEmptyNamespaceWordOffersTheCurrentAndRecentNamespacesFirst() = runTest {
        listed("default", "kube-public", "kube-system", "payments", "shop")
        val suggestions = suggestions("deploy ")

        assertIs<PaletteSlot.Namespace>(suggestions.slot)
        assertEquals(listOf("shop", "payments", "default", "kube-public", "kube-system"), suggestions.names())
        assertTrue(suggestions.items.filterIsInstance<PaletteSuggestion.Namespace>().single { it.current }.name == "shop")
        assertIs<PaletteSuggestion.AllNamespaces>(suggestions.items[5])
        assertEquals(PaletteSuggestion.NamespacePicker("deploy"), suggestions.items.last())
        // Nothing typed, nothing to accept or to run instead of the line.
        assertNull(suggestions.accept)
        assertNull(suggestions.topHit)
    }

    @Test
    fun aPartialWordMatchesPrefixesThenSubstringsThenFuzzyWithTheMatchedCharacters() = runTest {
        listed("kube-system", "shop-ys", "system-upgrade", "default")
        val suggestions = suggestions("deploy sys")

        val namespaces = suggestions.items.filterIsInstance<PaletteSuggestion.Namespace>()
        assertEquals(listOf("system-upgrade", "kube-system", "shop-ys"), namespaces.map { it.name })
        assertEquals(listOf(MatchTier.PREFIX, MatchTier.SUBSTRING, MatchTier.FUZZY), namespaces.map { it.match.tier })
        assertEquals(listOf(listOf(0..2), listOf(5..7), listOf(0..0, 5..6)), namespaces.map { it.match.ranges })
        // -A is always offered, after the names; the picker last.
        assertEquals(null, assertIs<PaletteSuggestion.AllNamespaces>(suggestions.items[3]).match)
    }

    @Test
    fun theBestListedMatchIsTheGhostTheTabCompletionAndTheTopHit() = runTest {
        listed("default", "kube-public", "kube-system")
        navigation.recentList(lab.id, HistoryType.NAMESPACE).value = listOf("kube-system")
        val suggestions = suggestions("deploy kub")

        assertEquals(listOf("kube-system", "kube-public"), suggestions.names())
        assertEquals("e-system", suggestions.ghost)
        assertEquals(PaletteEdit("deploy kube-system ", 19), suggestions.accept)
        assertEquals("deploy kube-system", suggestions.topHit)
    }

    @Test
    fun theListIsCapped() = runTest {
        listed(*(1..20).map { "team-$it" }.toTypedArray())
        val suggestions = suggestions("po team")

        assertEquals(PaletteSuggestions.MAX_NAMESPACES, suggestions.names().size)
        assertIs<PaletteSuggestion.AllNamespaces>(suggestions.items[PaletteSuggestions.MAX_NAMESPACES])
        assertIs<PaletteSuggestion.NamespacePicker>(suggestions.items.last())
    }

    @Test
    fun aContextInTheLineListsThatClustersNamespaces() = runTest {
        listed("default", "kube-system")
        listing(prod).value = ListState.Ready(Fixtures.namespaceTable("kube-system", "prod-apps"))

        assertEquals(listOf("prod-apps"), suggestions("po @PRD prod").names())
        val before = suggestions("po prod @prod-eu-1", caret = 7)
        assertEquals(listOf("prod-apps"), before.names())
        assertEquals("po prod-apps @prod-eu-1", before.topHit)
        // An unknown context lists nothing, offers -A, and has no picker to open.
        val unknown = suggestions("po @nowhere kub")
        assertEquals(emptyList(), unknown.names())
        assertEquals(1, unknown.items.size)
    }

    @Test
    fun forbiddenListingFallsBackToTheDefaultCurrentAndRecentNamespaces() = runTest {
        listing(lab).value = ListState.Forbidden(KubeFailure.Forbidden(AccessQuery("list", "", "namespaces"), null))
        val suggestions = suggestions("deploy ")

        assertEquals(SuggestionStatus.FORBIDDEN, suggestions.status)
        assertEquals(listOf("shop", "payments", "apps"), suggestions.names())
        // Free text stays what Enter runs; a remembered name is offered, never forced.
        val typed = suggestions("deploy ap")
        assertEquals(listOf("apps"), typed.names())
        assertEquals(PaletteEdit("deploy apps ", 12), typed.accept)
        assertNull(typed.topHit)
    }

    @Test
    fun anUnreachableClusterFallsBackTheSameWay() = runTest {
        sessions.failures[lab.id] = KubeFailure.Unreachable("offline")
        val suggestions = suggestions("deploy ")

        assertEquals(SuggestionStatus.UNAVAILABLE, suggestions.status)
        assertEquals(listOf("shop", "payments", "apps"), suggestions.names())
    }

    @Test
    fun aStaleListWhileUnreachableIsOfferedButNeverRunsInsteadOfTheTypedName() = runTest {
        val since = Instant.parse("2026-12-05T09:00:00Z")
        listing(lab).value = ListState.Unreachable(Fixtures.namespaceTable("kube-system"), since, KubeFailure.Timeout)
        val suggestions = suggestions("deploy kub")

        assertEquals(SuggestionStatus.UNAVAILABLE, suggestions.status)
        assertEquals(listOf("kube-system"), suggestions.names())
        assertNull(suggestions.topHit)
    }

    @Test
    fun whileTheListLoadsRememberedNamesAreOffered() = runTest {
        suggest(flowOf(SuggestionRequest("deploy ", 7, context))).test {
            var loading = awaitItem()
            assertEquals(SuggestionStatus.LOADING, loading.status)
            while (loading.names().isEmpty()) loading = awaitItem()
            assertEquals(SuggestionStatus.LOADING, loading.status)
            assertEquals(listOf("shop", "payments", "apps"), loading.names())

            listed("default", "shop")
            assertEquals(listOf("shop", "default"), awaitListed().names())
        }
    }

    @Test
    fun typingInTheSameSlotDoesNotRestartTheListing() = runTest {
        listed("default", "kube-system")
        val requests = MutableStateFlow(SuggestionRequest("deploy ", 7, context))
        suggest(requests).test {
            assertEquals(listOf("default", "kube-system"), awaitListed().names())
            requests.value = SuggestionRequest("deploy k", 8, context)
            assertEquals(listOf("kube-system"), awaitListed().names())
            requests.value = SuggestionRequest("deploy ku", 9, context)
            assertEquals(listOf("kube-system"), awaitListed().names())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(1, sessions.session(lab.id).resources.watchRequests.size)
    }

    @Test
    fun suggestionsSayWhichLineTheyAreFor() = runTest {
        listed("default")
        val suggestions = suggestions("deploy de", caret = 9)
        assertEquals("deploy de", suggestions.input)
        assertEquals(9, suggestions.caret)
    }

    @Test
    fun allNamespacesCompletesFromADashButALoneDashIsNeverRunAsIt() = runTest {
        listed("default")
        val dash = suggestions("po -")
        assertEquals(listOf(PaletteEdit("po -A ", 6)), dash.items.filterIsInstance<PaletteSuggestion.AllNamespaces>().map { it.edit })
        assertNull(dash.topHit, "`-` alone is not a namespace the line could run")
        // `ns -` is the previous namespace.
        assertNull(suggestions("ns -").topHit)
        listed("kube-system")
        assertEquals("ns kube-system", suggestions("ns kube").topHit)
    }

    @Test
    fun theKindSlotCompletesKindsWithANameThatExtendsTheWord() = runTest {
        val suggestions = suggestions("dep")
        val kind = assertIs<PaletteSuggestion.Kind>(suggestions.items.first())
        assertEquals(GroupKind.DEPLOYMENT, kind.type.groupKind)
        assertEquals("deployments", kind.word)
        assertEquals(TextMatch(MatchTier.PREFIX, listOf(0..2)), kind.match)
        assertEquals(PaletteEdit("deployments ", 12), suggestions.accept)
        assertEquals("loyments", suggestions.ghost)
        assertNull(suggestions.topHit, "plain text in the kind slot stays a search")
    }

    @Test
    fun aCompleteKindIsLeftOutAndTabOnlyAddsTheSpace() = runTest {
        val suggestions = suggestions("deploy")
        assertTrue(suggestions.items.none { (it as PaletteSuggestion.Kind).type.groupKind == GroupKind.DEPLOYMENT })
        assertEquals(PaletteEdit("deploy ", 7), suggestions.accept)
        assertNull(suggestions.ghost)
    }

    @Test
    fun aKindWhoseShortNamesClashIsCompletedWithItsQualifiedName() = runTest {
        val gadgets = Fixtures.widgets.copy(gvk = Fixtures.gvk("other.io", "v1", "Widget"))
        val clash = context.copy(catalog = KindCatalog(Fixtures.catalog.types + gadgets))

        val words = suggestions("wid", context = clash).items.filterIsInstance<PaletteSuggestion.Kind>().map { it.word }
        assertEquals(listOf("widgets.example.com", "widgets.other.io"), words)
        // An ambiguous word is asked about by the resolver; no completions repeat the choices.
        assertEquals(emptyList(), suggestions("wd", context = clash).items)
    }

    @Test
    fun reservedWordsAndSearchTextGetNoKinds() = runTest {
        assertEquals(emptyList(), suggestions("ns").items)
        assertEquals(emptyList(), suggestions("logs").items)
        assertEquals(emptyList(), suggestions("/cr").items)
        assertEquals(emptyList(), suggestions("api-7d9f8 ").items)
    }

    @Test
    fun theContextSlotOffersClustersByNameAndCode() = runTest {
        val all = suggestions("po @")
        assertEquals(listOf("homelab", "prod-eu-1"), all.items.map { (it as PaletteSuggestion.Cluster).cluster.name })
        assertTrue(assertIs<PaletteSuggestion.Cluster>(all.items.first()).active)
        assertNull(all.topHit)

        val byName = suggestions("po @prod")
        val prodRow = assertIs<PaletteSuggestion.Cluster>(byName.items.single())
        assertEquals(listOf(0..3), prodRow.nameMatch?.ranges)
        assertEquals(PaletteEdit("po @prod-eu-1 ", 14), prodRow.edit)
        assertEquals("-eu-1", byName.ghost)
        assertEquals("po @prod-eu-1", byName.topHit)

        val byCode = assertIs<PaletteSuggestion.Cluster>(suggestions("po @LA").items.single())
        assertEquals(lab, byCode.cluster)
        assertEquals(listOf(0..1), byCode.codeMatch?.ranges)

        // `ctx` takes the name without the sigil.
        assertEquals("ctx homelab", suggestions("ctx hom").topHit)
        assertEquals(emptyList(), suggestions("ctx -").items)
    }

    @Test
    fun aClusterNameTheGrammarCannotCarryIsInsertedByItsCode() = runTest {
        val spaced = Fixtures.cluster(id = "spaced", name = "my lab", code = "MYL")
        val withSpaced = context.copy(clusters = listOf(lab, spaced))
        val row = assertIs<PaletteSuggestion.Cluster>(suggestions("po @my", context = withSpaced).items.single())
        assertEquals(PaletteEdit("po @MYL ", 8), row.edit)
    }

    @Test
    fun afterACompleteNamespaceTheRemainingPartsAreOffered() = runTest {
        val suggestions = suggestions("po kube-system ")
        assertEquals(
            listOf(
                PaletteSuggestion.Grammar(GrammarPart.CONTEXT, PaletteEdit("po kube-system @", 16)),
                PaletteSuggestion.Grammar(GrammarPart.FILTER, PaletteEdit("po kube-system /", 16)),
                PaletteSuggestion.Grammar(GrammarPart.SELECTOR, PaletteEdit("po kube-system -l ", 18)),
            ),
            suggestions.items,
        )
        assertEquals(emptyList(), sessions.opened, "no namespace listing outside the namespace slot")
    }

    @Test
    fun verbsNeverSuggestNamespaces() = runTest {
        listOf("logs ", "scale 3", "delete ", "yaml ").forEach { line ->
            assertEquals(emptyList(), suggestions(line).items, line)
        }
        assertEquals(emptyList(), sessions.opened)
    }
}
