package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOneOrNull
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.port.PrometheusSettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * [PrometheusSettingsStore] on `prometheus_source` (schema 7): a row is on, no row is off. A stored Service that is not
 * valid (written by hand, say) reads as on without a choice, so it is never sent; the detection offers again.
 */
class SqlPrometheusSettingsStore(
    private val database: Pock8sDatabase,
    private val context: CoroutineContext,
) : PrometheusSettingsStore {
    private val queries = database.prometheusSourceQueries

    override fun observe(cluster: ClusterId): Flow<PrometheusSetting> =
        queries.selectPrometheusSource(cluster.value).asFlow().mapToOneOrNull(context).map { row ->
            if (row == null) {
                PrometheusSetting.Off
            } else {
                val namespace = row.namespace
                val service = row.service
                val port = row.port
                val source = if (namespace != null && service != null && port != null) PrometheusSource(namespace, service, port) else null
                PrometheusSetting(enabled = true, source = source?.takeIf { it.isValid })
            }
        }.distinctUntilChanged()

    override suspend fun save(cluster: ClusterId, setting: PrometheusSetting): Unit = withContext(context) {
        database.transaction {
            if (!setting.enabled) {
                queries.deletePrometheusSource(cluster.value)
                return@transaction
            }
            // A setting can outlive its cluster: one for a cluster the user removed meanwhile is dropped.
            if (!database.navigationQueries.clusterExists(cluster.value).executeAsOne()) return@transaction
            val source = setting.source?.takeIf { it.isValid }
            queries.upsertPrometheusSource(cluster.value, source?.namespace, source?.service, source?.port)
        }
    }
}
