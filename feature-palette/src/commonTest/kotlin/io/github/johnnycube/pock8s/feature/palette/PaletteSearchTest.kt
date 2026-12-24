package io.github.johnnycube.pock8s.feature.palette

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SearchScope
import io.github.johnnycube.pock8s.domain.model.SearchStatus
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Backlog M7-2 in the palette: the scope switch, a result row per cluster, and no question asked of the user. */
@OptIn(ExperimentalCoroutinesApi::class)
class PaletteSearchTest {
    private class Run(val harness: PaletteHarness, val viewModel: PaletteViewModel, val effects: MutableList<PaletteEffect>) {
        fun rows() = viewModel.state.value.rows
        fun results() = rows().filterIsInstance<PaletteRow.ClusterResult>()
        fun hits() = rows().filterIsInstance<PaletteRow.Object>().filter { it.cluster != null }
    }

    private val north = Fixtures.cluster(
        id = "north",
        name = "north-1",
        code = "NOR",
        endpoint = PaletteHarness.pinned("https://north.example.com:6443"),
    )

    private fun searchTest(savedState: SavedStateHandle = SavedStateHandle(), block: suspend TestScope.(Run) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val harness = PaletteHarness()
            harness.repository.save(north)
            harness.sessions.session(harness.lab.id).names.objects += ObjectRef(GroupKind.POD, "default", "api-lab")
            harness.sessions.session(harness.prod.id).names.objects += ObjectRef(GroupKind.DEPLOYMENT, "prod-apps", "api")
            harness.sessions.session(north.id).names.objects += ObjectRef(GroupKind.SERVICE, "north", "api-gateway")
            val viewModel = harness.viewModel(backgroundScope, savedState)
            val effects = mutableListOf<PaletteEffect>()
            backgroundScope.launch { viewModel.state.collect {} }
            backgroundScope.launch { viewModel.effects.collect { effects += it } }
            block(Run(harness, viewModel, effects))
        }

    private fun TestScope.search(run: Run, text: String, scope: SearchScope = SearchScope.ALL_CLUSTERS) {
        run.viewModel.onIntent(PaletteIntent.SetScope(scope))
        run.viewModel.onIntent(PaletteIntent.Type(text))
        settle()
    }

    private fun TestScope.settle() {
        advanceTimeBy(PaletteViewModel.ACROSS_SETTLE_MILLIS + 1)
        runCurrent()
    }

    @Test
    fun `a search line shows the scope switch on this cluster by default`() = searchTest { run ->
        run.viewModel.onIntent(PaletteIntent.Type("api"))

        assertEquals(PaletteRow.Scope(SearchScope.CLUSTER), run.rows().filterIsInstance<PaletteRow.Scope>().single())
        assertTrue(run.results().isEmpty(), "this cluster searches the list in view, as before")
        assertTrue(run.harness.sessions.glanced.isEmpty(), "and asks no other cluster")
    }

    @Test
    fun `all clusters finds an object across three clusters with a row per cluster`() = searchTest { run ->
        search(run, "api")

        assertEquals(listOf("lab", "north", "prod"), run.results().map { it.cluster.id.value }, "the live cluster, then by name")
        assertEquals(List(3) { SearchStatus.DONE }, run.results().map { it.status })
        assertEquals(listOf("api-lab", "api-gateway", "api"), run.hits().map { it.ref.name })
        assertEquals(SearchScope.ALL_CLUSTERS, run.viewModel.state.value.scope)
    }

    @Test
    fun `a tap on another cluster's hit lets the shell open it there`() = searchTest { run ->
        search(run, "api")
        val hit = run.hits().single { it.ref.name == "api" }

        run.viewModel.onIntent(PaletteIntent.Run(hit))
        runCurrent()

        assertEquals(
            listOf(PaletteEffect.OpenObject(run.harness.prod.id, ObjectRef(GroupKind.DEPLOYMENT, "prod-apps", "api")), PaletteEffect.Close),
            run.effects,
        )
        assertEquals("", run.viewModel.state.value.input)
    }

    @Test
    fun `a cluster that needs a login shows sign in and only a tap opens the login`() = searchTest { run ->
        run.harness.sessions.failures[run.harness.prod.id] = KubeFailure.LoginRequired(IdentityId("ops"))
        val before = run.harness.navigator.stack.value

        search(run, "api")
        val prod = run.results().single { it.cluster.id == run.harness.prod.id }

        assertEquals(SearchStatus.SIGN_IN, prod.status)
        assertEquals(before, run.harness.navigator.stack.value, "the search opened no screen")
        assertTrue(run.effects.isEmpty())
        assertTrue(run.harness.prod.id !in run.harness.sessions.opened, "its session was not opened, no credential was used")

        run.viewModel.onIntent(PaletteIntent.Run(prod))
        runCurrent()
        assertEquals(Route.ClusterLogin(run.harness.prod.id), run.harness.navigator.stack.value.top)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)
    }

    /** Owner decision, 22 December 2026: a CA is pinned only on the trust screen, which a tap on the row opens. */
    @Test
    fun `a cluster never pinned is not trusted yet and only a tap opens its server trust`() = searchTest { run ->
        val unpinned = Fixtures.endpoint("https://fresh.example.com:6443")
        val fresh = Fixtures.cluster(id = "fresh", name = "fresh", code = "FRS", endpoint = unpinned)
        run.harness.repository.save(fresh)
        val before = run.harness.navigator.stack.value

        search(run, "api")
        val row = run.results().single { it.cluster.id == fresh.id }

        assertEquals(SearchStatus.NOT_TRUSTED_YET, row.status)
        assertEquals(before, run.harness.navigator.stack.value, "the search opened no screen")
        assertTrue(fresh.id !in run.harness.sessions.glanced, "the cluster was not contacted")

        run.viewModel.onIntent(PaletteIntent.Run(row))
        runCurrent()
        assertEquals(Route.ServerTrust(fresh.id), run.harness.navigator.stack.value.top)
    }

    @Test
    fun `a dead and a forbidden cluster say so beside the one that answers`() = searchTest { run ->
        run.harness.sessions.session(run.harness.prod.id).summary.silent = true
        run.harness.sessions.session(north.id).names.decide = { _, _ -> false }

        search(run, "api")
        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(
            listOf(SearchStatus.DONE, SearchStatus.FORBIDDEN, SearchStatus.UNREACHABLE),
            run.results().map { it.status },
        )
    }

    @Test
    fun `a new keystroke matches again without a request`() = searchTest { run ->
        search(run, "api")
        val port = run.harness.sessions.session(run.harness.lab.id).names
        val asked = port.requests.size

        run.viewModel.onIntent(PaletteIntent.Type("api-"))
        run.viewModel.onIntent(PaletteIntent.Type("api-l"))
        settle()

        assertEquals(asked, port.requests.size)
        assertEquals(listOf("api-lab"), run.hits().map { it.ref.name })
    }

    @Test
    fun `a line shorter than three characters searches the list in view and shows no switch`() = searchTest { run ->
        search(run, "ap")

        assertTrue(run.rows().none { it is PaletteRow.Scope })
        assertTrue(run.results().isEmpty())
        assertTrue(run.harness.sessions.glanced.isEmpty(), "no cluster is asked for two letters")
    }

    /** Typing flips a line out of a search and back: neither a brief flip nor one within the keep time reads again. */
    @Test
    fun `a line that leaves the search and comes back reads nothing again`() = searchTest { run ->
        search(run, "api")
        val glanced = run.harness.sessions.glanced.toList()

        run.viewModel.onIntent(PaletteIntent.Type("ap"))
        advanceTimeBy(PaletteViewModel.ACROSS_SETTLE_MILLIS / 2)
        run.viewModel.onIntent(PaletteIntent.Type("api"))
        settle()
        assertEquals(glanced, run.harness.sessions.glanced, "a brief flip keeps the search running")

        run.viewModel.onIntent(PaletteIntent.Type("ap"))
        settle()
        assertTrue(run.results().isEmpty())
        run.viewModel.onIntent(PaletteIntent.Type("api"))
        settle()
        assertEquals(glanced, run.harness.sessions.glanced, "the names read a moment ago are used again")
        assertEquals(List(3) { SearchStatus.DONE }, run.results().map { it.status })
    }

    /** One hit so far may be the first of several: Enter opens it only once every cluster has answered. */
    @Test
    fun `enter opens a single hit only when every cluster has answered`() = searchTest { run ->
        run.harness.sessions.session(north.id).summary.silent = true
        search(run, "api-lab")
        assertEquals(listOf("api-lab"), run.hits().map { it.ref.name })

        run.viewModel.onIntent(PaletteIntent.Run(run.rows().first()))
        runCurrent()
        assertTrue(run.effects.isEmpty(), "north and prod have not answered yet")

        advanceTimeBy(10.seconds)
        runCurrent()
        run.viewModel.onIntent(PaletteIntent.Run(run.rows().first()))
        runCurrent()
        assertEquals(PaletteEffect.OpenObject(run.harness.lab.id, ObjectRef(GroupKind.POD, "default", "api-lab")), run.effects.first())
    }

    @Test
    fun `leaving all clusters cancels the clusters still waiting`() = searchTest { run ->
        run.harness.sessions.session(north.id).summary.silent = true
        search(run, "api")
        assertEquals(listOf(SearchStatus.DONE, SearchStatus.SEARCHING, SearchStatus.WAITING), run.results().map { it.status })

        run.viewModel.onIntent(PaletteIntent.SetScope(SearchScope.CLUSTER))
        settle()
        advanceTimeBy(10.seconds)
        runCurrent()

        assertEquals(listOf(run.harness.lab.id, north.id), run.harness.sessions.glanced, "prod was never asked")
        assertTrue(run.results().isEmpty())
    }

    @Test
    fun `the scope survives a new view model on the same saved state`() {
        val saved = SavedStateHandle()
        searchTest(saved) { run -> run.viewModel.onIntent(PaletteIntent.SetScope(SearchScope.ALL_CLUSTERS)) }
        searchTest(saved) { run -> assertEquals(SearchScope.ALL_CLUSTERS, run.viewModel.state.value.scope) }
    }

    @Test
    fun `the scope row toggles on Enter`() = searchTest { run ->
        run.viewModel.onIntent(PaletteIntent.Type("api"))
        val scope = run.rows().filterIsInstance<PaletteRow.Scope>().single()

        run.viewModel.onIntent(PaletteIntent.Run(scope))
        runCurrent()

        assertEquals(SearchScope.ALL_CLUSTERS, run.viewModel.state.value.scope)
    }
}
