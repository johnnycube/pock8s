package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import kotlin.test.Test

/** Every list state at compact, medium and expanded width in light and dark (CONTRIBUTING.md, testing rules). */
class ResourceListScreenshotTest {
    @Test
    fun podsWithoutPane() = screenshotMatrix("list_pods") { ListFixtures.Screen(ListFixtures.ready(), withPane = false) }

    @Test
    fun podsWithDetailPane() = screenshotMatrix("list_pods_detail") { ListFixtures.Screen(ListFixtures.ready()) }

    @Test
    fun deploymentsSortedByReadyWithSheet() = screenshotMatrix("list_sheet") {
        ListFixtures.Screen(ListFixtures.withSheet(), withPane = false)
    }

    @Test
    fun syncing() = screenshotMatrix("list_syncing") {
        ListFixtures.Screen(ResourceListState(kindLabel = "pods", scope = ListFixtures.ready().scope), withPane = false)
    }

    @Test
    fun empty() = screenshotMatrix("list_empty") { ListFixtures.Screen(ListFixtures.ready(Fixtures2.emptyPods), withPane = false) }

    @Test
    fun filteredEmpty() = screenshotMatrix("list_filtered_empty") {
        ListFixtures.Screen(ListFixtures.ready(prefs = ListPrefs(text = ListFilter.Text("nothing-matches"))), withPane = false)
    }

    @Test
    fun filteredWithCounterRow() = screenshotMatrix("list_filtered", sizes = listOf(WindowSize.COMPACT)) {
        ListFixtures.Screen(
            ListFixtures.ready(prefs = ListPrefs(
                text = ListFilter.Text("api"),
                sort = SortOrder(SortKey.Column("Restarts"), descending = true),
            )),
            withPane = false,
        )
    }

    @Test
    fun forbidden() = screenshotMatrix("list_forbidden") { ListFixtures.Screen(ListFixtures.forbidden(), withPane = false) }

    @Test
    fun unreachableWithStaleRows() = screenshotMatrix("list_unreachable") {
        ListFixtures.Screen(
            ListFixtures.unreachable(),
            withPane = false,
        )
    }

    @Test
    fun failed() = screenshotMatrix("list_failed", sizes = listOf(WindowSize.COMPACT, WindowSize.EXPANDED)) {
        ListFixtures.Screen(
            ResourceListState(
                kindLabel = "widgets",
                scope = ListFixtures.ready().scope,
                phase = ListPhase.Failed(KubeFailure.Server(500, "etcdserver: request timed out")),
            ),
            withPane = false,
        )
    }
}

private object Fixtures2 {
    val emptyPods = io.github.johnnycube.pock8s.domain.testing.Fixtures.podTable()
}
