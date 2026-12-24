package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOneOrNull
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSettings
import io.github.johnnycube.pock8s.domain.model.ClusterSettingsRead
import io.github.johnnycube.pock8s.domain.model.SettingsWrite
import io.github.johnnycube.pock8s.domain.port.ClusterSettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** [ClusterSettingsStore] on `cluster_settings` (schema 8): one document per cluster, no row is every default. */
class SqlClusterSettingsStore(
    private val database: Pock8sDatabase,
    private val context: CoroutineContext,
) : ClusterSettingsStore {
    private val queries = database.clusterSettingsQueries
    private val writing = Mutex()

    override fun observe(cluster: ClusterId): Flow<ClusterSettingsRead> =
        queries.selectClusterSettings(cluster.value).asFlow().mapToOneOrNull(context).map { text ->
            if (text == null) return@map ClusterSettingsRead()
            ClusterSettingsCodec.parse(text)?.let { ClusterSettingsRead(ClusterSettingsCodec.read(it)) } ?: ClusterSettingsRead.Damaged
        }.distinctUntilChanged()

    /**
     * One change at a time, each on what is stored then: a transaction alone would let two of them read the same document
     * where the driver shares one connection.
     */
    override suspend fun update(cluster: ClusterId, change: (ClusterSettings) -> ClusterSettings): SettingsWrite = withContext(context) {
        writing.withLock { write(cluster, change) }
    }

    private fun write(cluster: ClusterId, change: (ClusterSettings) -> ClusterSettings): SettingsWrite =
        database.transactionWithResult {
            val exists = database.navigationQueries.clusterExists(cluster.value).executeAsOne()
            if (!exists) return@transactionWithResult SettingsWrite.CLUSTER_GONE
            val text = queries.selectClusterSettings(cluster.value).executeAsOneOrNull()
            val root = if (text == null) ClusterSettingsCodec.EMPTY else ClusterSettingsCodec.parse(text)
            if (root == null) return@transactionWithResult SettingsWrite.DAMAGED
            val before = ClusterSettingsCodec.read(root)
            val merged = ClusterSettingsCodec.merge(root, before, change(before))
            if (merged == root) return@transactionWithResult SettingsWrite.SAVED
            // Never a document that would read as damaged afterwards: `parse` holds every limit.
            val changed = ClusterSettingsCodec.encode(merged)
            if (ClusterSettingsCodec.parse(changed) == null) return@transactionWithResult SettingsWrite.TOO_LARGE
            queries.upsertClusterSettings(cluster.value, changed)
            SettingsWrite.SAVED
        }
}
