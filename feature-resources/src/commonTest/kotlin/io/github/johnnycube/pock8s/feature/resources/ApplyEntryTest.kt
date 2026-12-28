package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The ways into the apply screen from a list: "Apply YAML" among a list's actions on every kind, with the list's
 * namespace or none for all namespaces, and "Apply YAML here" on a Namespace row, with that namespace. Both only open
 * the screen: nothing is read, nothing is sent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ApplyEntryTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = ListHarness()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.list(kind: GroupKind, scope: NamespaceScope, cluster: ClusterId = harness.cluster): ResourceListViewModel {
        val viewModel = harness.viewModel(computation = dispatcher, args = ResourceListArgs(cluster, kind, scope))
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    private fun assertNothingSent() {
        assertTrue(harness.session.writes.sent.isEmpty() && harness.session.writes.dryRuns.isEmpty(), "nothing written")
        assertTrue(harness.session.manifests.prepares.isEmpty(), "nothing prepared")
    }

    @Test
    fun aListOpensTheApplyScreenWithItsNamespace() = runTest(dispatcher) {
        list(GroupKind.DEPLOYMENT, NamespaceScope.Named("shop")).onIntent(ListIntent.ApplyYaml)
        assertEquals(listOf<Route>(Route.Apply(harness.cluster, "shop")), harness.navigator.drilled)
        assertNothingSent()
    }

    @Test
    fun aListOfAllNamespacesOpensItWithNoDefault() = runTest(dispatcher) {
        list(GroupKind.POD, NamespaceScope.All).onIntent(ListIntent.ApplyYaml)
        assertEquals(listOf<Route>(Route.Apply(harness.cluster, null)), harness.navigator.drilled)
    }

    /** The kind of the list does not matter: the manifest says what it creates. A cluster-scoped list has no namespace. */
    @Test
    fun aClusterScopedListOpensItWithNoDefault() = runTest(dispatcher) {
        list(GroupKind.NAMESPACE, NamespaceScope.ClusterWide).onIntent(ListIntent.ApplyYaml)
        assertEquals(listOf<Route>(Route.Apply(harness.cluster, null)), harness.navigator.drilled)
    }

    @Test
    fun aNamespaceRowOpensItInThatNamespace() = runTest(dispatcher) {
        val viewModel = list(GroupKind.NAMESPACE, NamespaceScope.ClusterWide)
        harness.table(GroupKind.NAMESPACE, NamespaceScope.ClusterWide).value = ListState.Ready(Fixtures.namespaceTable("payments"))
        val key = viewModel.state.value.rows.single().key
        viewModel.onIntent(ListIntent.ShowActions(key))
        assertTrue(viewModel.state.value.sheet!!.applyHere, "offered on a Namespace row")

        viewModel.onIntent(ListIntent.ApplyHere(key))

        assertEquals(null, viewModel.state.value.sheet, "the sheet closes")
        assertEquals(listOf<Route>(Route.Apply(harness.cluster, "payments")), harness.navigator.drilled)
        assertNothingSent()
    }

    @Test
    fun anotherKindsRowDoesNotOfferIt() = runTest(dispatcher) {
        val viewModel = list(GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"))
        harness.table(GroupKind.DEPLOYMENT).value = ListState.Ready(ListHarness.deploymentTable(ListHarness.deploymentRow("api")))
        val key = viewModel.state.value.rows.single().key
        viewModel.onIntent(ListIntent.ShowActions(key))
        assertEquals(false, viewModel.state.value.sheet!!.applyHere)

        viewModel.onIntent(ListIntent.ApplyHere(key))

        assertTrue(harness.navigator.drilled.isEmpty())
    }

    /** The demo cluster applies no manifests: the list says so, and the row's action is disabled and opens nothing. */
    @Test
    fun theDemoClusterOffersNeither() = runTest(dispatcher) {
        val session = harness.sessions.session(ClusterId.DEMO)
        session.discovery.ready(Fixtures.catalog)
        val viewModel = list(GroupKind.NAMESPACE, NamespaceScope.ClusterWide, ClusterId.DEMO)
        session.resources.table(GroupKind.NAMESPACE, NamespaceScope.ClusterWide).value = ListState.Ready(Fixtures.namespaceTable("shop"))

        viewModel.onIntent(ListIntent.ApplyYaml)
        assertEquals(ListMessage.NoApplyInDemo, viewModel.state.value.message)

        val key = viewModel.state.value.rows.single().key
        viewModel.onIntent(ListIntent.ShowActions(key))
        val sheet = viewModel.state.value.sheet!!
        assertTrue(sheet.applyHere && !sheet.applyHereEnabled, "kept in its place, disabled")
        viewModel.onIntent(ListIntent.ApplyHere(key))

        assertTrue(harness.navigator.drilled.isEmpty())
    }
}
