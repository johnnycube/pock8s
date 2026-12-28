package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveBrowseContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class OpenDemoClusterTest {
    private val lab = Fixtures.cluster()
    private val demo = Fixtures.cluster(id = ClusterId.DEMO.value, name = "demo", code = "DEMO", defaultNamespace = "shop")
    private val navigation = FakeNavigationStateStore()

    @Test
    fun theDemoOpensOnItsDeploymentsInOneChange() = runTest(UnconfinedTestDispatcher()) {
        val clusters = FakeClusterRepository(listOf(demo))
        val shown = mutableListOf<Triple<ClusterId, NamespaceScope, GroupKind>?>()
        backgroundScope.launch {
            ObserveBrowseContext(clusters, navigation)().collect { context ->
                shown += context?.let { Triple(it.cluster.id, it.namespace, it.kind) }
            }
        }
        assertEquals(Outcome.Success(Unit), OpenDemoCluster(clusters, navigation)())
        val opened = Triple(ClusterId.DEMO, NamespaceScope.Named("shop"), GroupKind.DEPLOYMENT)
        assertEquals(listOf(opened), shown.filterNotNull().distinct(), "never another kind of the demo on the way")
    }

    @Test
    fun theClusterBeforeItIsThePreviousOne() = runTest {
        navigation.selection.value = ClusterSelection(active = lab.id)
        OpenDemoCluster(FakeClusterRepository(listOf(lab, demo)), navigation)()
        assertEquals(ClusterSelection(active = ClusterId.DEMO, previous = lab.id), navigation.selection.value)
    }

    @Test
    fun withoutItsRowNothingChanges() = runTest {
        navigation.selection.value = ClusterSelection(active = lab.id)
        val outcome = OpenDemoCluster(FakeClusterRepository(listOf(lab)), navigation)()
        assertEquals(KubeFailure.UnknownCluster(ClusterId.DEMO), outcome.failureOrNull())
        assertEquals(ClusterSelection(active = lab.id), navigation.selection.value)
        assertEquals(ClusterNavState(), navigation.clusterState(ClusterId.DEMO).first())
    }

    @Test
    fun aStorageThatFailsIsSaidWithoutItsText() = runTest {
        val failing = object : NavigationStateStore by navigation {
            override suspend fun saveSelection(selection: ClusterSelection) = throw IllegalStateException("secret")
        }
        val outcome = OpenDemoCluster(FakeClusterRepository(listOf(demo)), failing)()
        assertEquals(KubeFailure.LocalData(saving = true), outcome.failureOrNull())
    }
}
