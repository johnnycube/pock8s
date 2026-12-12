package io.github.johnnycube.pock8s.feature.palette

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.palette.Destination
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `apply` in the palette (M4-8 design 2.1): it opens the apply screen on the active cluster with the dock's namespace,
 * above what is shown, and only navigates. Nothing is read from the manifest port and nothing reaches the write port.
 */
class ApplyEntryTest {
    private fun applyTest(namespace: NamespaceScope, expected: String?) = runTest(UnconfinedTestDispatcher()) {
        val harness = PaletteHarness()
        val viewModel = harness.viewModel(backgroundScope)
        val effects = mutableListOf<PaletteEffect>()
        backgroundScope.launch { viewModel.state.collect {} }
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        val list = Route.ResourceList(harness.lab.id, GroupKind.POD, namespace)
        harness.navigator.navigate(list)
        harness.navigation.state(harness.lab.id).value = harness.navigation.state(harness.lab.id).value.copy(namespace = namespace)

        viewModel.onIntent(PaletteIntent.Type("apply"))
        val row = viewModel.state.value.rows.first() as PaletteRow.Command
        assertEquals(Preview.Open(Destination.APPLY), row.preview)
        viewModel.onIntent(PaletteIntent.Run(row))

        assertEquals(listOf(list, Route.Apply(harness.lab.id, expected)), harness.navigator.stack.value.routes)
        assertEquals(listOf<PaletteEffect>(PaletteEffect.Close), effects)
        val session = harness.sessions.session(harness.lab.id)
        assertTrue(session.writes.sent.isEmpty() && session.writes.dryRuns.isEmpty(), "nothing written")
        assertTrue(session.manifests.prepares.isEmpty(), "nothing prepared")
    }

    @Test
    fun applyOpensTheScreenWithTheDocksNamespace() = applyTest(NamespaceScope.Named("default"), "default")

    @Test
    fun applyFromAllNamespacesOpensItWithNoDefault() = applyTest(NamespaceScope.All, null)

    /** An apply screen of another cluster on top: `apply` opens this cluster's; one of this cluster is kept with its text. */
    @Test
    fun applyOnTopOfAnotherClustersApplyOpensThisClusters() = runTest(UnconfinedTestDispatcher()) {
        val harness = PaletteHarness()
        val viewModel = harness.viewModel(backgroundScope)
        backgroundScope.launch { viewModel.state.collect {} }
        backgroundScope.launch { viewModel.effects.collect {} }
        val list = Route.ResourceList(harness.lab.id, GroupKind.POD, NamespaceScope.Named("default"))
        harness.navigator.navigate(list)
        harness.navigation.state(harness.lab.id).value =
            harness.navigation.state(harness.lab.id).value.copy(namespace = NamespaceScope.Named("default"))
        val other = Route.Apply(ClusterId("elsewhere"), null)
        harness.navigator.drill(other)

        fun run() {
            viewModel.onIntent(PaletteIntent.Type("apply"))
            viewModel.onIntent(PaletteIntent.Run(viewModel.state.value.rows.first() as PaletteRow.Command))
        }
        run()
        assertEquals(listOf(list, other, Route.Apply(harness.lab.id, "default")), harness.navigator.stack.value.routes)

        run()
        assertEquals(3, harness.navigator.stack.value.routes.size, "this cluster's screen is kept")
    }
}
