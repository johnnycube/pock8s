package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The dock's three values. Null when no cluster is active, for example before the first import or after the active
 * cluster was removed without a previous one. ViewModels `flatMapLatest` from here (decision 0001).
 */
@Inject
class ObserveBrowseContext(
    private val clusters: ClusterRepository,
    private val navigation: NavigationStateStore,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(): Flow<BrowseContext?> = navigation.selection().flatMapLatest { selection ->
        val id = selection.active ?: return@flatMapLatest flowOf(null)
        combine(clusters.observeAll().map { all -> all.firstOrNull { it.id == id } }, navigation.clusterState(id)) { config, state ->
            config?.let {
                BrowseContext(
                    cluster = it,
                    namespace = state.namespace ?: BrowseContext.defaultNamespace(it),
                    kind = state.kind ?: BrowseContext.DEFAULT_KIND,
                    previousCluster = selection.previous,
                    previousNamespace = state.previousNamespace,
                    previousKind = state.previousKind,
                )
            }
        }
    }.distinctUntilChanged()
}
