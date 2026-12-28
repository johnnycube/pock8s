package io.github.johnnycube.pock8s.feature.clusters

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListIntent
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The list of clusters and the demo cluster in it. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClusterListViewModelTest {
    private val harness = ClustersHarness(root = Route.Clusters)

    @Test
    fun `the demo is added and opened on the tap and never before it`() = runTest(UnconfinedTestDispatcher()) {
        val viewModel = harness.list(backgroundScope)
        backgroundScope.launch { viewModel.state.collect {} }
        assertTrue(viewModel.state.value.loaded && viewModel.state.value.clusters.isEmpty())
        assertTrue(harness.clusters.clusters.value.isEmpty())

        harness.beforeSave = { error("disk full") }
        viewModel.onIntent(ClusterListIntent.TryDemo)
        assertTrue(viewModel.state.value.demoFailed)

        harness.beforeSave = {}
        viewModel.onIntent(ClusterListIntent.TryDemo)
        assertFalse(viewModel.state.value.demoFailed)
        assertEquals(listOf("DEMO" to true), viewModel.state.value.clusters.map { it.code to it.demo })
        assertEquals(ClusterId.DEMO, harness.navigation.selection.value.active)
    }

    @Test
    fun `only the demo has its mark`() = runTest(UnconfinedTestDispatcher()) {
        harness.seed(ClustersHarness.DEMO)
        harness.seed(Fixtures.cluster(id = "c1", name = "demo 2", code = "DEM", endpoint = ClustersHarness.DEMO.endpoint))
        harness.seed(Fixtures.cluster())
        val viewModel = harness.list(backgroundScope)
        backgroundScope.launch { viewModel.state.collect {} }
        assertEquals(setOf("DEMO"), viewModel.state.value.clusters.filter { it.demo }.map { it.code }.toSet())
    }
}
