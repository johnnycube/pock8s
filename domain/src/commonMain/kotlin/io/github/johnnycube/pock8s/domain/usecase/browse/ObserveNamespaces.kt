package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Rows of the namespace picker. Listing namespaces is often forbidden for ordinary users; then the picker offers the
 * kubeconfig context's namespace, the current and previous ones, favourites, recents and manual entry (spec,
 * "RBAC-aware UI"). An empty picker never stands in for "forbidden".
 */
@Inject
class ObserveNamespaces(
    private val sessions: ClusterSessions,
    private val clusters: ClusterRepository,
    private val navigation: NavigationStateStore,
) {
    operator fun invoke(cluster: ClusterId): Flow<NamespaceChoices> = flow {
        val config = clusters.find(cluster)
        val defaultNamespace = config?.defaultNamespace
        val listing = sessions.flowIn<ListState>(cluster, { ListState.Failed(it) }) { session ->
            session.resources.watchTable(NAMESPACES, NamespaceScope.ClusterWide)
        }
        emitAll(
            combine(
                listing,
                navigation.clusterState(cluster),
                navigation.favourites(cluster, HistoryType.NAMESPACE),
                navigation.recents(cluster, HistoryType.NAMESPACE),
            ) { state, nav, favourites, recents ->
                // Before the user chose one, the namespace that lists open in: the picker says that it is in use.
                val current = nav.namespace ?: config?.let(BrowseContext::defaultNamespace)
                val fallback = (
                    listOfNotNull(defaultNamespace, nav.namespace.nameOrNull(), nav.previousNamespace.nameOrNull()) +
                        favourites + recents + listOfNotNull(current.nameOrNull())
                    ).distinct()
                fun choices(names: List<String>, source: NamespaceSource, manual: Boolean, failure: KubeFailure? = null) =
                    NamespaceChoices(names, source, current, nav.previousNamespace, favourites, recents, manual, failure)
                when (state) {
                    is ListState.Ready -> choices(names(state.table), NamespaceSource.LISTED, manual = false)
                    is ListState.Syncing -> state.previous?.let { choices(names(it), NamespaceSource.STALE, manual = false) }
                        ?: choices(fallback, NamespaceSource.LOADING, manual = false)
                    is ListState.Unreachable -> state.stale?.let { choices(names(it), NamespaceSource.STALE, manual = true, state.cause) }
                        ?: choices(fallback, NamespaceSource.FALLBACK, manual = true, state.cause)
                    is ListState.Forbidden -> choices(fallback, NamespaceSource.FALLBACK, manual = true, state.failure)
                    is ListState.Failed -> choices(fallback, NamespaceSource.FALLBACK, manual = true, state.failure)
                }
            },
        )
    }

    private fun names(table: ResourceTable): List<String> = table.rows.map { it.ref.name }.sorted()

    private fun NamespaceScope?.nameOrNull(): String? = (this as? NamespaceScope.Named)?.name

    companion object {
        /** Namespaces are core `v1` everywhere, so the picker needs no discovery round trip. */
        val NAMESPACES: ResourceType = ResourceType(
            gvk = GroupVersionKind(GroupKind.NAMESPACE, "v1"),
            plural = "namespaces",
            namespaced = false,
            verbs = setOf("get", "list", "watch"),
            singular = "namespace",
            shortNames = listOf("ns"),
        )
    }
}
