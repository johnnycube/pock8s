package io.github.johnnycube.pock8s.domain.usecase.browse

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SwitchToObjectTest {
    private val lab = Fixtures.cluster()
    private val prod = Fixtures.cluster(id = "prod", name = "prod", code = "PRD")
    private val clusters = FakeClusterRepository(listOf(lab, prod))
    private val navigation = FakeNavigationStateStore().apply { selection.value = ClusterSelection(active = lab.id) }
    private val switch = SwitchToObject(clusters, navigation)
    private val pod = ObjectRef(GroupKind.POD, "payments", "api-7d9f8-9mzt1")

    @Test
    fun theContextBecomesTheObjectsClusterNamespaceAndKindInOneStep() = runTest {
        navigation.saveClusterState(prod.id, ClusterNavState(namespace = NamespaceScope.Named("shop"), kind = GroupKind.DEPLOYMENT))
        ObserveBrowseContext(clusters, navigation)().test {
            assertEquals(lab.id, awaitItem()?.cluster?.id)

            assertEquals(Outcome.Success(Unit), switch(prod.id, pod))

            val context = awaitItem()!!
            assertEquals(
                listOf<Any?>(prod.id, NamespaceScope.Named("payments"), GroupKind.POD),
                context.run { listOf(cluster.id, namespace, kind) },
            )
            assertEquals(
                listOf<Any?>(lab.id, NamespaceScope.Named("shop"), GroupKind.DEPLOYMENT),
                context.run { listOf(previousCluster, previousNamespace, previousKind) },
                "long press on a chip still leads back",
            )
            expectNoEvents()
        }
        assertEquals(listOf("payments"), navigation.recents(prod.id, HistoryType.NAMESPACE).first())
        assertEquals(listOf("Pod"), navigation.recents(prod.id, HistoryType.KIND).first())
    }

    @Test
    fun anObjectOfTheActiveClusterChangesNamespaceAndKindTogether() = runTest {
        navigation.saveClusterState(lab.id, ClusterNavState(namespace = NamespaceScope.Named("shop"), kind = GroupKind.DEPLOYMENT))
        ObserveBrowseContext(clusters, navigation)().test {
            awaitItem()
            switch(lab.id, pod)
            val context = awaitItem()!!
            assertEquals(listOf<Any?>(NamespaceScope.Named("payments"), GroupKind.POD), listOf(context.namespace, context.kind))
            expectNoEvents()
        }
    }

    @Test
    fun aNodeKeepsTheNamespaceThatWasChosen() = runTest {
        navigation.saveClusterState(prod.id, ClusterNavState(namespace = NamespaceScope.Named("shop"), kind = GroupKind.POD))
        switch(prod.id, ObjectRef(GroupKind.NODE, null, "node-1"))
        assertEquals(
            ClusterNavState(namespace = NamespaceScope.Named("shop"), kind = GroupKind.NODE, previousKind = GroupKind.POD),
            navigation.clusterState(prod.id).first(),
        )
        assertEquals(emptyList(), navigation.recents(prod.id, HistoryType.NAMESPACE).first())
    }

    @Test
    fun aClusterThatIsGoneAndANamespaceNoServerCouldHaveChangeNothing() = runTest {
        assertEquals(Outcome.Failure(KubeFailure.UnknownCluster(ClusterId("gone"))), switch(ClusterId("gone"), pod))
        assertEquals(
            Outcome.Failure(KubeFailure.InvalidName("../etc")),
            switch(prod.id, ObjectRef(GroupKind.POD, "../etc", "x")),
        )
        assertEquals(ClusterSelection(active = lab.id), navigation.selection.value)
        assertEquals(ClusterNavState(), navigation.clusterState(prod.id).first())
    }
}
