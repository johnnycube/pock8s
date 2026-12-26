package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart

/** All configured clusters, pinned first, for the cluster list, the cluster picker and the rail. */
@Inject
class ObserveClusters(private val clusters: ClusterRepository) {
    operator fun invoke(): Flow<List<ClusterConfig>> = clusters.observeAll()

    /**
     * The short code of the cluster [id] as a screen names it: [known] at once, then what the list says. Null while the list has
     * not loaded, as after a restore, and for a cluster that is not in it: a screen then names none, and never shows the id.
     * Collected again, as when the app comes back to the front, it begins with the last one.
     */
    fun code(id: ClusterId, known: String? = null): Flow<String?> {
        val last = MutableStateFlow(known)
        return clusters.observeAll()
            .map { all -> all.firstOrNull { it.id == id }?.profile?.code }
            .onEach { last.value = it }
            .onStart { emit(last.value) }
            .distinctUntilChanged()
    }
}
