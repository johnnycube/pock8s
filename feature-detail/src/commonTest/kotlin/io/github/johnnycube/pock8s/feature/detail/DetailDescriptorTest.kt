package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NotLookedUp
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.RelationState
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.detail.DescriptorDetails.applied
import io.github.johnnycube.pock8s.feature.detail.DescriptorDetails.broken
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.widget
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
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Backlog M6-2, step A3: the detail of a kind with a descriptor, in the ViewModel. */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailDescriptorTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = DetailHarness()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.detail(): DetailViewModel {
        val viewModel = harness.viewModel(widget, dispatcher, DetailArgs(harness.cluster, widget))
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    /** M6-2's acceptance for details: a forbidden and a missing relation each show their state in place. */
    @Test
    fun relationsShowTheirStatesInPlace() = runTest(dispatcher) {
        harness.applied()
        val state = detail().state.value
        val described = state.described
        assertEquals(KindComfort.Applied(DescriptorDetails.entry), described.comfort)
        assertEquals(listOf("Class", "Size", "Since"), described.sections.first().entries.map { it.label })
        val (source, parts, inventory) = described.relations
        assertEquals(RelationState.Found, source.targets.single().state)
        assertEquals(
            listOf(
                RelationState.Missing,
                RelationState.Forbidden(MissingPermission(DescriptorDetails.forbidden.query, "vault", Fixtures.ada)),
                RelationState.NotAllowed("RoleBinding.rbac.authorization.k8s.io"),
                RelationState.Unreadable,
            ),
            parts.targets.map { it.state },
        )
        assertEquals(212, inventory.total)
        assertEquals(9, inventory.shown)
        assertEquals(RelationState.Unreachable(KubeFailure.Unreachable()), inventory.targets[1].state)
        // Eight reads in all: the source's and the parts' namespaces, then six of the inventory's; the rest are cut.
        assertEquals(List(3) { RelationState.Cut(NotLookedUp.READS) }, inventory.targets.takeLast(3).map { it.state })
        // The generic overview stays under it.
        assertNotNull(state.overview)
    }

    @Test
    fun onlyAFoundTargetOpens() = runTest(dispatcher) {
        harness.applied()
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.OpenRelation(DescriptorDetails.gone))
        viewModel.onIntent(DetailIntent.OpenRelation(DescriptorDetails.token))
        viewModel.onIntent(DetailIntent.OpenRelation(ObjectRef(DescriptorDetails.settings.kind, "shop", "never-shown")))
        assertTrue(harness.navigator.drilled.isEmpty())
        viewModel.onIntent(DetailIntent.OpenRelation(DescriptorDetails.settings))
        val opened = assertIs<Route.Detail>(harness.navigator.drilled.single())
        assertEquals(DescriptorDetails.settings, opened.ref)
    }

    /** M6-2's acceptance for details: a broken descriptor shows its banner over the generic detail and reads nothing. */
    @Test
    fun aBrokenDescriptorLeavesTheGenericDetailUnderItsBanner() = runTest(dispatcher) {
        harness.broken()
        val state = detail().state.value
        assertIs<KindComfort.Broken>(state.described.comfort)
        assertTrue(state.described.sections.isEmpty() && state.described.relations.isEmpty())
        assertNotNull(state.overview)
        assertEquals(0, harness.descriptors.readObjectCount)
        assertTrue(harness.session.resources.lookups.isEmpty())
    }

    @Test
    fun theDescriptorsDrillDecidesTheDrillWord() = runTest(dispatcher) {
        harness.applied()
        val viewModel = detail()
        // Managed objects are the relations at the overview's top: no drill button for them.
        assertEquals(null, viewModel.state.value.actions.drill)
        harness.descriptors.publish(
            ComfortCatalog(listOf(DescriptorDetails.entry.copy(drill = DrillTarget.OwnedJobs)), revision = 2),
        )
        assertEquals(DrillWord.JOBS, viewModel.state.value.actions.drill)
        // Without a descriptor the generic rule holds: a widget's scale subresource drills to its pods.
        harness.descriptors.publish(ComfortCatalog(emptyList(), revision = 3))
        assertEquals(DrillWord.PODS, viewModel.state.value.actions.drill)
    }

    /** Review M22: the detail says the health the list says, from the descriptor's rules, the reason only where both agree. */
    @Test
    fun theDescriptorsHealthIsTheDetailsHealth() = runTest(dispatcher) {
        harness.applied()
        harness.obj(widget).value = ObjectState.Ready(Fixtures.widgetDetail().copy(health = HealthVerdict(HealthState.HEALTHY, "Ready")))
        harness.descriptors.objectReadings[widget.kind] = DescriptorDetails.reading.copy(health = HealthState.WARNING)
        val other = detail().state.value.overview
        assertEquals(HealthState.WARNING, other?.health)
        assertEquals(null, other?.reason, "the generic reason is for another state")

        harness.descriptors.objectReadings[widget.kind] = DescriptorDetails.reading.copy(health = HealthState.HEALTHY)
        val same = detail().state.value.overview
        assertEquals(HealthState.HEALTHY, same?.health)
        assertEquals("Ready", same?.reason)

        harness.descriptors.objectReadings[widget.kind] = DescriptorDetails.reading
        assertEquals(HealthState.HEALTHY, detail().state.value.overview?.health, "no rule of the descriptor matched")
    }

    @Test
    fun aDeletedObjectKeepsItsLastReading() = runTest(dispatcher) {
        harness.applied()
        val viewModel = detail()
        harness.obj(widget).value = ObjectState.Deleted(Fixtures.widgetDetail())
        assertEquals(3, viewModel.state.value.described.relations.size)
    }
}
