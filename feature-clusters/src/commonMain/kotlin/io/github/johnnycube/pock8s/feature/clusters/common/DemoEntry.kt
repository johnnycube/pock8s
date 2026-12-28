package io.github.johnnycube.pock8s.feature.clusters.common

import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.SingleFlight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The button **Try the demo cluster** of a screen of this module: it adds the demo and makes it the active cluster, and the shell
 * then shows its list. Only [tapped] adds it. A second tap while the first one saves starts nothing.
 */
internal class DemoEntry(private val useCases: ClustersUseCases, private val scope: CoroutineScope) {
    private val adding = SingleFlight()
    private val notAdded = MutableStateFlow(false)

    /** The last tap did not add it. */
    val failed: StateFlow<Boolean> get() = notAdded

    fun tapped() {
        adding.start(scope) {
            notAdded.value = false
            val opened = useCases.addDemoCluster() is Outcome.Success && useCases.openDemoCluster() is Outcome.Success
            notAdded.value = !opened
        }
    }

    fun forget() {
        notAdded.value = false
    }
}
