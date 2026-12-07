package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.QuickFilter
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * [NavigationStateStore] on its own tables, apart from the cluster row (architecture review, finding 8).
 *
 * Every per-cluster row references the cluster, so a write for a cluster that does not exist (any more) is dropped
 * instead of failing: a screen that saves its filters while the cluster is being removed must not crash, and the
 * row would be meaningless anyway. The selection forgets unknown clusters for the same reason.
 */
class SqlNavigationStateStore(
    private val database: Pock8sDatabase,
    private val context: CoroutineContext,
    private val recentLimit: Int = RECENT_LIMIT,
) : NavigationStateStore {
    private val queries = database.navigationQueries

    override fun selection(): Flow<ClusterSelection> = queries.selectSelection().asFlow().mapToOneOrNull(context).map { row ->
        ClusterSelection(active = row?.active_cluster_id?.let(::ClusterId), previous = row?.previous_cluster_id?.let(::ClusterId))
    }

    override suspend fun saveSelection(selection: ClusterSelection): Unit = withContext(context) {
        database.transaction {
            queries.upsertSelection(selection.active?.known()?.value, selection.previous?.known()?.value)
        }
    }

    override fun clusterState(cluster: ClusterId): Flow<ClusterNavState> =
        queries.selectNavState(cluster.value).asFlow().mapToOneOrNull(context).map { row -> row?.let(::navState) ?: ClusterNavState() }

    override suspend fun saveClusterState(cluster: ClusterId, state: ClusterNavState): Unit = withContext(context) {
        database.transaction {
            if (cluster.known() == null) return@transaction
            val (scope, name) = Codecs.scopeColumns(state.namespace)
            val (previousScope, previousName) = Codecs.scopeColumns(state.previousNamespace)
            queries.upsertNavState(
                cluster_id = cluster.value,
                namespace_scope = scope,
                namespace_name = name,
                previous_namespace_scope = previousScope,
                previous_namespace_name = previousName,
                kind_group = state.kind?.group,
                kind_name = state.kind?.kind,
                previous_kind_group = state.previousKind?.group,
                previous_kind_name = state.previousKind?.kind,
            )
        }
    }

    override fun recents(cluster: ClusterId, type: HistoryType): Flow<List<String>> =
        queries.selectRecents(cluster.value, type.name).asFlow().mapToList(context)

    override suspend fun touchRecent(cluster: ClusterId, type: HistoryType, value: String): Unit = withContext(context) {
        database.transaction {
            if (cluster.known() == null || value.isEmpty()) return@transaction
            val next = queries.nextRecentSeq(cluster.value, type.name).executeAsOne()
            queries.upsertRecent(cluster.value, type.name, value, next)
            queries.trimRecents(cluster.value, type.name, recentLimit.toLong())
        }
    }

    override fun favourites(cluster: ClusterId, type: HistoryType): Flow<List<String>> =
        queries.selectFavourites(cluster.value, type.name).asFlow().mapToList(context)

    /** A favourite that exists keeps its place; the list stays in the order the user built it. */
    override suspend fun setFavourite(cluster: ClusterId, type: HistoryType, value: String, favourite: Boolean): Unit =
        withContext(context) {
            database.transaction {
                if (!favourite) {
                    queries.deleteFavourite(cluster.value, type.name, value)
                    return@transaction
                }
                if (cluster.known() == null || value.isEmpty()) return@transaction
                val position = queries.nextFavouritePosition(cluster.value, type.name).executeAsOne()
                queries.insertFavourite(cluster.value, type.name, value, position)
            }
        }

    override fun listPrefs(cluster: ClusterId, kind: GroupKind): Flow<ListPrefs> =
        queries.selectListPrefs(cluster.value, kind.group, kind.kind).asFlow().mapToOneOrNull(context).map { row ->
            row?.let(::listPrefs) ?: ListPrefs()
        }

    override suspend fun saveListPrefs(cluster: ClusterId, kind: GroupKind, prefs: ListPrefs): Unit = withContext(context) {
        database.transaction {
            if (cluster.known() == null) return@transaction
            val sortKey = prefs.sort.key
            queries.upsertListPrefs(
                cluster_id = cluster.value,
                kind_group = kind.group,
                kind_name = kind.kind,
                sort_key = when (sortKey) {
                    SortKey.Name -> "NAME"
                    SortKey.Age -> "AGE"
                    SortKey.Health -> "HEALTH"
                    is SortKey.Column -> "COLUMN"
                },
                sort_column = (sortKey as? SortKey.Column)?.name,
                sort_descending = Codecs.bool(prefs.sort.descending),
                quick_filters = prefs.quickFilters.map { it.name }.sorted().joinToString(","),
                text_pattern = prefs.text?.pattern,
                text_inverse = Codecs.bool(prefs.text?.inverse == true),
                // Unused since a typed selector lives in the list's route; a selector 0.1 saved here is cleared.
                label_selector = null,
                wide_columns = Codecs.bool(prefs.wideColumns),
            )
        }
    }

    private fun ClusterId.known(): ClusterId? = takeIf { queries.clusterExists(value).executeAsOne() }

    private fun navState(row: Cluster_nav_state): ClusterNavState = ClusterNavState(
        namespace = Codecs.scope(row.namespace_scope, row.namespace_name),
        previousNamespace = Codecs.scope(row.previous_namespace_scope, row.previous_namespace_name),
        kind = Codecs.kind(row.kind_group, row.kind_name),
        previousKind = Codecs.kind(row.previous_kind_group, row.previous_kind_name),
    )

    private fun listPrefs(row: List_prefs): ListPrefs {
        val column = row.sort_column
        val key = when (row.sort_key) {
            "AGE" -> SortKey.Age
            "HEALTH" -> SortKey.Health
            "COLUMN" -> column?.let(SortKey::Column) ?: SortKey.Name
            else -> SortKey.Name
        }
        val names = row.quick_filters.split(',')
        return ListPrefs(
            sort = SortOrder(key, Codecs.bool(row.sort_descending)),
            quickFilters = QuickFilter.entries.filterTo(mutableSetOf()) { it.name in names },
            text = row.text_pattern?.let { ListFilter.Text(it, Codecs.bool(row.text_inverse)) },
            wideColumns = Codecs.bool(row.wide_columns),
        )
    }

    companion object {
        /** Recents per cluster and type. The pickers show a handful; more is noise. */
        const val RECENT_LIMIT: Int = 20
    }
}
