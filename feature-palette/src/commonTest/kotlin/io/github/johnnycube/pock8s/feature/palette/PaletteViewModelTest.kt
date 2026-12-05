package io.github.johnnycube.pock8s.feature.palette

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.palette.Destination
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.browse.Unavailable
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** M3-3 acceptance: `po`, `deploy` and a CRD short name resolve, through the palette, on the active cluster. */
@OptIn(ExperimentalCoroutinesApi::class)
class PaletteViewModelTest {
    private class Run(val viewModel: PaletteViewModel, val effects: MutableList<PaletteEffect>)

    private fun paletteTest(harness: PaletteHarness = PaletteHarness(), block: suspend TestScope.(PaletteHarness, Run) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val viewModel = harness.viewModel(backgroundScope)
            val effects = mutableListOf<PaletteEffect>()
            backgroundScope.launch { viewModel.state.collect {} }
            backgroundScope.launch { viewModel.effects.collect { effects += it } }
            block(harness, Run(viewModel, effects))
        }

    private fun Run.type(line: String): PaletteRow.Command? {
        viewModel.onIntent(PaletteIntent.Type(line))
        return viewModel.state.value.rows.firstOrNull() as? PaletteRow.Command
    }

    private fun Run.runTop() = viewModel.onIntent(PaletteIntent.Run(viewModel.state.value.rows.first()))

    private fun PaletteHarness.kind() = navigation.state(lab.id).value.kind

    private fun assertGoesTo(word: String, kind: GroupKind, plural: String) = paletteTest { harness, run ->
        val preview = assertIs<Preview.GoTo>(run.type(word)?.preview)
        assertEquals(kind, preview.kind)
        assertEquals(plural, preview.plural)

        run.runTop()

        assertEquals(kind, harness.kind())
        assertEquals(Route.ResourceList(harness.lab.id, kind, NamespaceScope.Named("default")), harness.navigator.stack.value.top)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)
        assertEquals(listOf(word), harness.navigation.recentList(harness.lab.id, HistoryType.COMMAND).value)
    }

    @Test fun `po goes to pods`() = assertGoesTo("po", GroupKind.POD, "pods")

    @Test fun `deploy goes to deployments`() = assertGoesTo("deploy", GroupKind.DEPLOYMENT, "deployments")

    @Test fun `a CRD short name goes to the CRD`() = assertGoesTo("wd", GroupKind("example.com", "Widget"), "widgets")

    @Test
    fun `a kind with a namespace and a filter sets both and opens the filtered list`() = paletteTest { harness, run ->
        val preview = assertIs<Preview.GoTo>(run.type("deploy kube-system /api")?.preview)
        assertEquals(NamespaceScope.Named("kube-system"), preview.namespace)
        run.runTop()
        assertEquals(NamespaceScope.Named("kube-system"), harness.navigation.state(harness.lab.id).value.namespace)
        val list = assertIs<Route.ResourceList>(harness.navigator.stack.value.top)
        assertEquals(ListFilter.Text("api"), list.filter)
    }

    @Test
    fun `a kind on another cluster switches the cluster first`() = paletteTest { harness, run ->
        val preview = assertIs<Preview.GoTo>(run.type("po @PRD")?.preview)
        assertEquals("PRD", preview.cluster?.code)
        run.runTop()
        assertEquals(harness.prod.id, harness.navigation.selection.value.active)
        assertEquals(GroupKind.POD, harness.navigation.state(harness.prod.id).value.kind)
    }

    @Test
    fun `the first word is completed with kinds and the qualified name included`() = paletteTest { _, run ->
        run.type("dep")
        val kinds = run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Kind>()
        assertEquals("deployments", kinds.first().plural)
        assertEquals("deployments.apps", kinds.first().input)
        run.type("w")
        assertEquals("widgets.example.com", run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Kind>().single().input)
    }

    @Test
    fun `an ambiguous word offers the qualified kinds and never guesses`() {
        val gadgets = Fixtures.widgets.copy(gvk = Fixtures.gvk("other.io", "v1", "Widget"))
        val harness = PaletteHarness(KindCatalog(Fixtures.catalog.types + gadgets))
        paletteTest(harness) { _, run ->
            assertIs<Preview.Choose>(run.type("wd")?.preview)
            val choices = run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Choice>()
            assertEquals(listOf("widgets.example.com", "widgets.other.io"), choices.map { it.qualifiedName })
            assertTrue(run.viewModel.state.value.rows.none { it is PaletteRow.Kind }, "choices are not repeated as completions")

            run.runTop()
            assertTrue(run.effects.isEmpty(), "nothing runs on an ambiguous word")

            run.viewModel.onIntent(PaletteIntent.Run(choices.last()))
            assertEquals(GroupKind("other.io", "Widget"), harness.kind())
        }
    }

    @Test
    fun `import opens the add-cluster flow`() = paletteTest { harness, run ->
        assertEquals(Preview.Open(Destination.ADD_CLUSTER), run.type("import")?.preview)
        run.runTop()
        assertEquals(Route.ImportCluster, harness.navigator.stack.value.top)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), run.effects)
    }

    @Test
    fun `write verbs say they are not available in this release and do nothing`() = paletteTest { harness, run ->
        listOf("delete", "restart", "scale 3").forEach { line ->
            val preview = assertIs<Preview.NotAvailable>(run.type(line)?.preview, line)
            assertEquals(Unavailable.READ_ONLY_RELEASE, preview.reason)
            assertEquals(false, run.type(line)?.runnable)
            run.runTop()
        }
        assertTrue(run.effects.isEmpty())
        assertEquals(Route.Home, harness.navigator.stack.value.top)
    }

    @Test
    fun `plain text finds objects of the list in view and one match opens directly`() = paletteTest { harness, run ->
        assertIs<Preview.Search>(run.type("api-7d9f8")?.preview)
        assertEquals(2, run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Object>().size)

        assertIs<Preview.Search>(run.type("worker")?.preview)
        run.runTop()

        val detail = assertIs<Route.Detail>(harness.navigator.stack.value.top)
        assertEquals(ObjectRef(GroupKind.POD, "default", "worker-55c6-ql8vp"), detail.ref)
        assertEquals(PaletteEffect.Close, run.effects.single())
    }

    @Test
    fun `recent lines come back and can be pinned`() = paletteTest { harness, run ->
        run.type("deploy")
        run.runTop()
        run.type("")
        val recent = run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Recent>().single()
        assertEquals("deploy", recent.input)

        run.viewModel.onIntent(PaletteIntent.Pin("deploy", pinned = true))

        assertEquals(listOf("deploy"), run.viewModel.state.value.rows.filterIsInstance<PaletteRow.Pin>().map { it.input })
        assertTrue(run.viewModel.state.value.rows.none { it is PaletteRow.Recent })
        assertEquals(listOf("deploy"), harness.navigation.favouriteList(harness.lab.id, HistoryType.COMMAND).value)
    }

    @Test
    fun `ns alone asks the shell for the namespace picker`() = paletteTest { _, run ->
        assertEquals(Preview.OpenPicker(ContextSlot.NAMESPACE), run.type("ns")?.preview)
        run.runTop()
        assertEquals(listOf<PaletteEffect>(PaletteEffect.OpenPicker(ContextSlot.NAMESPACE)), run.effects)
    }

    @Test
    fun `a new opening starts from its prefill and a restored one keeps the typed line`() = paletteTest { _, run ->
        run.viewModel.onIntent(PaletteIntent.Open(requestId = 1, prefill = "/"))
        assertEquals("/", run.viewModel.state.value.input)
        run.type("/crash")
        run.viewModel.onIntent(PaletteIntent.Open(requestId = 1, prefill = "/"))
        assertEquals("/crash", run.viewModel.state.value.input)
        run.viewModel.onIntent(PaletteIntent.Open(requestId = 2, prefill = ""))
        assertEquals("", run.viewModel.state.value.input)
    }

    @Test
    fun `the typed line survives process death`() {
        val saved = SavedStateHandle()
        runTest(UnconfinedTestDispatcher()) {
            PaletteHarness().viewModel(backgroundScope, saved).onIntent(PaletteIntent.Type("deploy kube"))
        }
        runTest(UnconfinedTestDispatcher()) {
            val restored = PaletteHarness().viewModel(backgroundScope, SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }))
            backgroundScope.launch { restored.state.collect {} }
            assertEquals("deploy kube", restored.state.value.input)
        }
    }
}
