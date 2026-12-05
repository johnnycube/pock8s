package io.github.johnnycube.pock8s.data.db

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.QuickFilter
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

class NavigationStateStoreTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val clusters = SqlClusterRepository(db.database, EmptyCoroutineContext)
    private val store = SqlNavigationStateStore(db.database, EmptyCoroutineContext, recentLimit = 3)
    private val lab = ClusterId("lab")
    private val prod = ClusterId("prod")

    private suspend fun seed() {
        clusters.save(Fixtures.cluster(id = "lab"))
        clusters.save(Fixtures.cluster(id = "prod", name = "prod", code = "PRD"))
    }

    @Test
    fun `selection starts empty, is saved, and forgets a removed cluster`() = runTest {
        seed()
        store.selection().test {
            assertEquals(ClusterSelection(), awaitItem())
            store.saveSelection(ClusterSelection(active = lab, previous = prod))
            assertEquals(ClusterSelection(active = lab, previous = prod), awaitItem())
            clusters.remove(prod)
            assertEquals(ClusterSelection(active = lab, previous = null), expectMostRecentItem())
        }
    }

    @Test
    fun `a selection naming an unknown cluster stores nothing for it`() = runTest {
        seed()
        store.saveSelection(ClusterSelection(active = ClusterId("ghost"), previous = lab))
        assertEquals(ClusterSelection(active = null, previous = lab), store.selection().first())
    }

    @Test
    fun `cluster state round trips every namespace scope and kind`() = runTest {
        seed()
        assertEquals(ClusterNavState(), store.clusterState(lab).first())
        val states = listOf(
            ClusterNavState(NamespaceScope.Named("shop"), NamespaceScope.All, GroupKind.DEPLOYMENT, GroupKind.POD),
            ClusterNavState(NamespaceScope.ClusterWide, NamespaceScope.Named("kube-system"), GroupKind("example.com", "Widget"), null),
            ClusterNavState(),
        )
        states.forEach { state ->
            store.saveClusterState(lab, state)
            assertEquals(state, store.clusterState(lab).first())
        }
        assertEquals(ClusterNavState(), store.clusterState(prod).first())
    }

    @Test
    fun `recents are most recent first, deduplicated and capped`() = runTest {
        seed()
        store.recents(lab, HistoryType.NAMESPACE).test {
            assertEquals(emptyList(), awaitItem())
            listOf("a", "b", "c", "a", "d").forEach { store.touchRecent(lab, HistoryType.NAMESPACE, it) }
            assertEquals(listOf("d", "a", "c"), expectMostRecentItem())
        }
        assertEquals(emptyList(), store.recents(lab, HistoryType.KIND).first())
        assertEquals(emptyList(), store.recents(prod, HistoryType.NAMESPACE).first())
    }

    @Test
    fun `favourites keep the order the user built`() = runTest {
        seed()
        store.setFavourite(lab, HistoryType.KIND, "Pod", true)
        store.setFavourite(lab, HistoryType.KIND, "Deployment.apps", true)
        store.setFavourite(lab, HistoryType.KIND, "Pod", true)
        store.setFavourite(lab, HistoryType.KIND, "Job.batch", true)
        store.setFavourite(lab, HistoryType.KIND, "Deployment.apps", false)
        assertEquals(listOf("Pod", "Job.batch"), store.favourites(lab, HistoryType.KIND).first())
        assertEquals(emptyList(), store.favourites(lab, HistoryType.NAMESPACE).first())
    }

    @Test
    fun `list preferences round trip per cluster and kind`() = runTest {
        seed()
        val prefs = ListPrefs(
            sort = SortOrder(SortKey.Column("Restarts"), descending = true),
            quickFilters = setOf(QuickFilter.WARNINGS, QuickFilter.FAILING),
            text = ListFilter.Text("api-.*", inverse = true),
            labelSelector = "app=api",
            wideColumns = true,
        )
        store.saveListPrefs(lab, GroupKind.POD, prefs)
        store.saveListPrefs(lab, GroupKind.DEPLOYMENT, ListPrefs(sort = SortOrder(SortKey.Age)))
        assertEquals(prefs, store.listPrefs(lab, GroupKind.POD).first())
        assertEquals(ListPrefs(sort = SortOrder(SortKey.Age)), store.listPrefs(lab, GroupKind.DEPLOYMENT).first())
        assertEquals(ListPrefs(), store.listPrefs(prod, GroupKind.POD).first())
        listOf(SortKey.Name, SortKey.Health).forEach { key ->
            store.saveListPrefs(lab, GroupKind.POD, ListPrefs(sort = SortOrder(key)))
            assertEquals(ListPrefs(sort = SortOrder(key)), store.listPrefs(lab, GroupKind.POD).first())
        }
    }

    @Test
    fun `writes for an unknown cluster are dropped instead of failing`() = runTest {
        val ghost = ClusterId("ghost")
        store.saveClusterState(ghost, ClusterNavState(kind = GroupKind.POD))
        store.touchRecent(ghost, HistoryType.NAMESPACE, "a")
        store.setFavourite(ghost, HistoryType.NAMESPACE, "a", true)
        store.saveListPrefs(ghost, GroupKind.POD, ListPrefs(wideColumns = true))
        listOf("cluster_nav_state", "recent", "favourite", "list_prefs").forEach { assertEquals(0, db.rows(it), it) }
    }
}
