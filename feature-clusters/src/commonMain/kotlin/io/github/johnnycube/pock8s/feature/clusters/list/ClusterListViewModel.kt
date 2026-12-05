package io.github.johnnycube.pock8s.feature.clusters.list

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@Immutable
data class ClusterListState(val clusters: List<ClusterSummary> = emptyList(), val loaded: Boolean = false)

sealed interface ClusterListIntent {
    data class Open(val id: ClusterId) : ClusterListIntent

    data object Add : ClusterListIntent
}

/** The configured clusters with their trust at a glance; a row opens the cluster's settings. Nothing is removed here. */
class ClusterListViewModel(
    useCases: ClustersUseCases,
    private val navigator: Navigator,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    val state: StateFlow<ClusterListState> = useCases.observeClusters()
        .map { all -> ClusterListState(all.map(ClusterSummary::of), loaded = true) }
        .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ClusterListState())

    fun onIntent(intent: ClusterListIntent) {
        when (intent) {
            is ClusterListIntent.Open -> navigator.drill(Route.ClusterSettings(intent.id))
            ClusterListIntent.Add -> navigator.navigate(Route.ImportCluster)
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
