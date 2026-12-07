package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.port.ClusterSummaryStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * [ClusterSummaryStore] on `cluster_summary`: one row per cluster, replaced by every successful refresh of Home and
 * deleted with the cluster by the schema. The row is numbers and a time; the version text a server reports is cut to
 * [ClusterSummary.MAX_VERSION_LENGTH] code points before it is written, so a hostile server cannot fill the database
 * through it.
 */
class SqlClusterSummaryStore(
    private val database: Pock8sDatabase,
    private val context: CoroutineContext,
) : ClusterSummaryStore {
    private val queries = database.clusterSummaryQueries

    override fun observeAll(): Flow<Map<ClusterId, LastKnownSummary>> =
        queries.selectAllSummaries().asFlow().mapToList(context).map { rows ->
            rows.associate { row ->
                val ready = row.nodes_ready
                val total = row.nodes_total
                ClusterId(row.cluster_id) to LastKnownSummary(
                    checkedAt = Codecs.instant(row.checked_at),
                    serverVersion = row.server_version,
                    nodes = if (ready != null && total != null) NodeCount(ready.toInt(), total.toInt()) else null,
                    failed = row.failed.toInt(),
                    warnings = row.warnings.toInt(),
                    partial = Codecs.bool(row.partial),
                )
            }
        }

    override suspend fun save(cluster: ClusterId, summary: LastKnownSummary): Unit = withContext(context) {
        database.transaction {
            // A refresh can outlive its cluster: the answer of a cluster the user removed meanwhile is dropped.
            if (!database.navigationQueries.clusterExists(cluster.value).executeAsOne()) return@transaction
            queries.upsertSummary(
                cluster_id = cluster.value,
                checked_at = Codecs.nanos(summary.checkedAt),
                server_version = ClusterSummary.versionOf(summary.serverVersion),
                nodes_ready = summary.nodes?.ready?.toLong(),
                nodes_total = summary.nodes?.total?.toLong(),
                failed = summary.failed.toLong(),
                warnings = summary.warnings.toLong(),
                partial = Codecs.bool(summary.partial),
            )
        }
    }
}
