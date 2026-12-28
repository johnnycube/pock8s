package io.github.johnnycube.pock8s.feature.shell.home

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.SummaryPolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSummaryStore
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeSummaryPort
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.OpenDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.home.ObserveLastKnownSummaries
import io.github.johnnycube.pock8s.domain.usecase.home.ObserveLiveClusters
import io.github.johnnycube.pock8s.domain.usecase.home.RefreshClusterSummaries
import io.github.johnnycube.pock8s.feature.shell.ShellHarness
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Home over the domain-testing fakes and the real summary use case: production (pinned), staging and the lab, each a
 * scripted cluster. [time] is the clock of ages and of the "asked a moment ago" rule; [now] is what the screen is told
 * the time is, moved by the test.
 */
class HomeHarness(clusters: List<ClusterConfig> = listOf(ShellHarness.PROD.copy(pinned = true), ShellHarness.STAGING, ShellHarness.LAB)) {
    val time = TestTime()
    val repository = FakeClusterRepository(clusters)
    val sessions = FakeClusterSessions()
    val store = FakeClusterSummaryStore()
    val now = MutableStateFlow(time.now())
    val navigation = FakeNavigationStateStore()

    /** Runs before a cluster is stored: a phone whose storage takes its time, or that has none left. */
    var beforeSave: suspend () -> Unit = {}
    private val storedClusters = object : ClusterRepository by repository {
        override suspend fun save(config: ClusterConfig) {
            beforeSave()
            repository.save(config)
        }
    }

    val useCases = HomeUseCases(
        observeClusters = ObserveClusters(repository),
        observeLastKnown = ObserveLastKnownSummaries(store, repository),
        observeLiveClusters = ObserveLiveClusters(sessions),
        addDemoCluster = AddDemoCluster(storedClusters, { ShellHarness.DEMO.copy(addedAt = it) }, time),
        openDemoCluster = OpenDemoCluster(repository, navigation),
        refresh = RefreshClusterSummaries(sessions, repository, FakeNavigationStateStore(), store, time, time, SummaryPolicy.Default),
        timeSource = time,
    )

    fun port(id: ClusterId): FakeSummaryPort = sessions.session(id).summary

    fun viewModel(scope: CoroutineScope, savedState: SavedStateHandle = SavedStateHandle()): HomeViewModel =
        useCases.viewModel(savedState, time, now, scope)

    companion object {
        val PROD = ShellHarness.PROD.id
        val STAGING = ShellHarness.STAGING.id
        val LAB = ShellHarness.LAB.id
    }
}
