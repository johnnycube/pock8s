package io.github.johnnycube.pock8s.feature.clusters.list

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.feature.clusters.common.DemoEntry
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

@Immutable
data class ClusterListState(
    val clusters: List<ClusterSummary> = emptyList(),
    val loaded: Boolean = false,
    /** The user asked for the demo cluster and it could not be added. */
    val demoFailed: Boolean = false,
)

sealed interface ClusterListIntent {
    data class Open(val id: ClusterId) : ClusterListIntent

    data object Add : ClusterListIntent

    /** Without a cluster: adds the demo cluster and opens it. */
    data object TryDemo : ClusterListIntent
}

/** The configured clusters with their trust at a glance; a row opens the cluster's settings. Nothing is removed here. */
class ClusterListViewModel(
    useCases: ClustersUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val demo = DemoEntry(useCases, scope)

    val state: StateFlow<ClusterListState> = combine(useCases.observeClusters(), demo.failed) { all, failed ->
        ClusterListState(all.map(ClusterSummary::of), loaded = true, demoFailed = failed)
    }
        .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ClusterListState())

    fun onIntent(intent: ClusterListIntent) {
        when (intent) {
            is ClusterListIntent.Open -> navigator.drill(Route.ClusterSettings(intent.id))
            ClusterListIntent.Add -> navigator.navigate(Route.ImportCluster)
            ClusterListIntent.TryDemo -> demo.tapped()
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
