package io.github.johnnycube.pock8s.domain.usecase.browse

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.QuickFilter
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val lab = Fixtures.cluster(id = "lab", name = "homelab", defaultNamespace = "apps")
private val prod = Fixtures.cluster(id = "prod", name = "prod-eu", code = "PRD")

class ObserveBrowseContextTest {
    private val clusters = FakeClusterRepository(listOf(lab, prod))
    private val navigation = FakeNavigationStateStore()

    @Test
    fun startsInTheDefaultNamespaceOnPodsAndFollowsEveryChange() = runTest {
        ObserveBrowseContext(clusters, navigation)().test {
            assertNull(awaitItem())
            navigation.selection.value = ClusterSelection(lab.id)
            assertEquals(BrowseContext(lab, NamespaceScope.Named("apps"), GroupKind.POD), awaitItem())
            navigation.state(lab.id).value = ClusterNavState().withNamespace(NamespaceScope.Named("shop")).withKind(GroupKind.DEPLOYMENT)
            assertEquals(BrowseContext(lab, NamespaceScope.Named("shop"), GroupKind.DEPLOYMENT), awaitItem())
            navigation.selection.value = ClusterSelection(prod.id, lab.id)
            assertEquals(BrowseContext(prod, NamespaceScope.Named("default"), GroupKind.POD, previousCluster = lab.id), awaitItem())
            clusters.remove(prod.id)
            assertNull(awaitItem())
        }
    }
}

class SwitchClusterTest {
    private val clusters = FakeClusterRepository(listOf(lab, prod))
    private val navigation = FakeNavigationStateStore()
    private val switch = SwitchCluster(clusters, navigation)

    @Test
    fun selectsAndGoesBack() = runTest {
        assertEquals(Outcome.Success(lab.id), switch(ClusterTarget.To(lab.id)))
        assertEquals(Outcome.Success(prod.id), switch(ClusterTarget.To(prod.id)))
        assertEquals(Outcome.Success(lab.id), switch(ClusterTarget.Previous))
        assertEquals(ClusterSelection(lab.id, prod.id), navigation.selection.value)
    }

    @Test
    fun refusesUnknownClustersAndAMissingPrevious() = runTest {
        assertEquals(Outcome.Failure(KubeFailure.UnknownCluster(ClusterId("x"))), switch(ClusterTarget.To(ClusterId("x"))))
        assertTrue(switch(ClusterTarget.Previous) is Outcome.Failure)
        assertEquals(ClusterSelection(), navigation.selection.value)
    }
}

class SwitchNamespaceTest {
    private val navigation = FakeNavigationStateStore()
    private val switch = SwitchNamespace(navigation)

    @Test
    fun remembersThePreviousNamespaceAndRecents() = runTest {
        switch(lab.id, NamespaceTarget.To(NamespaceScope.Named("shop")))
        switch(lab.id, NamespaceTarget.To(NamespaceScope.All))
        assertEquals(Outcome.Success(NamespaceScope.Named("shop")), switch(lab.id, NamespaceTarget.Previous))
        assertEquals(NamespaceScope.All, navigation.state(lab.id).value.previousNamespace)
        assertEquals(listOf("shop"), navigation.recentList(lab.id, HistoryType.NAMESPACE).value.distinct())
    }

    @Test
    fun rejectsInvalidNamesAndClusterWide() = runTest {
        assertEquals(Outcome.Failure(KubeFailure.InvalidName("Shop_1")), switch(lab.id, NamespaceTarget.To(NamespaceScope.Named("Shop_1"))))
        assertTrue(switch(lab.id, NamespaceTarget.To(NamespaceScope.ClusterWide)) is Outcome.Failure)
        assertTrue(switch(lab.id, NamespaceTarget.Previous) is Outcome.Failure)
        assertEquals(ClusterNavState(), navigation.state(lab.id).value)
    }
}

class SwitchKindTest {
    @Test
    fun switchesPerClusterAndGoesBack() = runTest {
        val navigation = FakeNavigationStateStore()
        val switch = SwitchKind(navigation)
        switch(lab.id, KindTarget.To(GroupKind.DEPLOYMENT))
        switch(lab.id, KindTarget.To(Fixtures.widgets.groupKind))
        assertEquals(Outcome.Success(GroupKind.DEPLOYMENT), switch(lab.id, KindTarget.Previous))
        assertNull(navigation.state(prod.id).value.kind)
        assertTrue("Widget.example.com" in navigation.recentList(lab.id, HistoryType.KIND).value)
        assertTrue(switch(prod.id, KindTarget.Previous) is Outcome.Failure)
    }
}

class ObserveListPrefsTest {
    @Test
    fun prefsArePerClusterAndKind() = runTest {
        val navigation = FakeNavigationStateStore()
        navigation.prefsOf(lab.id, GroupKind.POD).value = ListPrefs(quickFilters = setOf(QuickFilter.FAILING))
        ObserveListPrefs(navigation)(lab.id, GroupKind.POD).test {
            assertEquals(setOf(QuickFilter.FAILING), awaitItem().quickFilters)
        }
        ObserveListPrefs(navigation)(prod.id, GroupKind.POD).test {
            assertEquals(ListPrefs(), awaitItem())
        }
    }
}

class SaveListPrefsTest {
    @Test
    fun blankFiltersAreNotStored() = runTest {
        val navigation = FakeNavigationStateStore()
        SaveListPrefs(navigation)(lab.id, GroupKind.POD, ListPrefs(text = ListFilter.Text("  "), wideColumns = true))
        assertEquals(ListPrefs(wideColumns = true), navigation.prefsOf(lab.id, GroupKind.POD).value)
        SaveListPrefs(navigation)(lab.id, GroupKind.POD, ListPrefs(text = ListFilter.Text("api")))
        assertEquals(ListFilter.Text("api"), navigation.prefsOf(lab.id, GroupKind.POD).value.text)
    }
}

/**
 * The palette's `/text`: the text filter of one kind changes, its sort, quick filters and columns stay, and the list on
 * screen hears of it.
 */
class SaveListTextTest {
    @Test
    fun setsTheTextAndKeepsTheRest() = runTest {
        val navigation = FakeNavigationStateStore()
        val sort = SortOrder(SortKey.Age, descending = true)
        val kept = ListPrefs(sort, setOf(QuickFilter.FAILING), ListFilter.Text("old"), wideColumns = true)
        navigation.prefsOf(lab.id, GroupKind.POD).value = kept
        val save = SaveListText(navigation, ListTextChanges())

        save(lab.id, GroupKind.POD, ListFilter.Text("api", inverse = true))
        assertEquals(kept.copy(text = ListFilter.Text("api", inverse = true)), navigation.prefsOf(lab.id, GroupKind.POD).value)

        save(lab.id, GroupKind.POD, ListFilter.Text("  "))
        assertEquals(kept.copy(text = null), navigation.prefsOf(lab.id, GroupKind.POD).value, "a blank pattern is no filter")

        save(lab.id, GroupKind.POD, ListFilter.Text("web"))
        save(lab.id, GroupKind.POD, null)
        assertNull(navigation.prefsOf(lab.id, GroupKind.POD).value.text)
        assertEquals(ListPrefs(), navigation.prefsOf(lab.id, GroupKind.DEPLOYMENT).value, "other kinds are untouched")
    }
}

/** The list on screen hears a text set from outside its field, once it is stored, and only for its own kind and cluster. */
class ObserveListTextChangesTest {
    @Test
    fun theListOnScreenHearsTheTextAfterItIsStored() = runTest(UnconfinedTestDispatcher()) {
        val navigation = FakeNavigationStateStore()
        val changes = ListTextChanges()
        val heard = mutableListOf<Pair<ListFilter.Text?, ListFilter.Text?>>()
        backgroundScope.launch {
            ObserveListTextChanges(changes)(lab.id, GroupKind.POD).collect { text ->
                heard += text to navigation.prefsOf(lab.id, GroupKind.POD).value.text
            }
        }

        SaveListText(navigation, changes)(lab.id, GroupKind.POD, ListFilter.Text("api"))
        SaveListText(navigation, changes)(lab.id, GroupKind.POD, ListFilter.Text(" "))
        SaveListText(navigation, changes)(lab.id, GroupKind.DEPLOYMENT, ListFilter.Text("web"))
        SaveListText(navigation, changes)(ClusterId("other"), GroupKind.POD, ListFilter.Text("web"))

        assertEquals(listOf(ListFilter.Text("api") to ListFilter.Text("api"), null to null), heard, "only this kind of this cluster")
    }
}
