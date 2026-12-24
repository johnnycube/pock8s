package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSettings
import io.github.johnnycube.pock8s.domain.model.ClusterSettingsRead
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusDecoding
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusPayload
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.SettingsWrite
import kotlinx.coroutines.flow.Flow

/**
 * Prometheus on one cluster: a session port of the read gateway, so every call goes through the session's credentials,
 * its trust and its consent like any other read. It writes nothing and decodes nothing.
 */
interface PrometheusPort {
    /**
     * The Services of [namespace], or of all namespaces when it is null, that [selector] (one of
     * `PrometheusLimits.SELECTORS`) selects, at most `PrometheusLimits.MAX_SERVICES`, with their ports. A denial fails with
     * `Forbidden` naming `list services`.
     */
    suspend fun services(selector: String, namespace: String? = null): Outcome<List<DetectedService>>

    /**
     * One GET of the query API with `PrometheusLimits.PROBE_QUERY` at [atSeconds], bounded by `PROBE_MAX_BODY_BYTES` and
     * `PROBE_TIMEOUT`: whether [endpoint] is a Prometheus at all. It names nothing of the cluster.
     */
    suspend fun probe(endpoint: PrometheusEndpoint, atSeconds: Long): PrometheusAnswer

    /**
     * One GET of [path] (only `PrometheusLimits.QUERY_PATH` or `RANGE_PATH`) behind the path prefix of [endpoint], through
     * the API server's proxy of its Service, bounded by `PrometheusLimits.MAX_BODY_BYTES` and `TIMEOUT`. A denial fails with
     * `Forbidden` naming `get services/proxy` on the Service.
     */
    suspend fun query(endpoint: PrometheusEndpoint, path: String, parameters: List<Pair<String, String>>): PrometheusAnswer

    /** The port of a session that cannot read Prometheus; every call fails without a request. */
    object Unavailable : PrometheusPort {
        private val failure = KubeFailure.Unexpected("Reading Prometheus is not available")

        override suspend fun services(selector: String, namespace: String?): Outcome<List<DetectedService>> = Outcome.Failure(failure)

        override suspend fun probe(endpoint: PrometheusEndpoint, atSeconds: Long): PrometheusAnswer = PrometheusAnswer.Failed(failure)

        override suspend fun query(endpoint: PrometheusEndpoint, path: String, parameters: List<Pair<String, String>>): PrometheusAnswer =
            PrometheusAnswer.Failed(failure)
    }
}

/**
 * Decodes an answer of Prometheus's query API (`data-observability`), strictly: only the [PrometheusResultType] the query
 * asks for. Stateless; it reads no cluster and sends nothing. A refusal carries nothing of the answer.
 */
fun interface PrometheusDecoder {
    fun decode(payload: PrometheusPayload, expected: PrometheusResultType): PrometheusDecoding
}

/**
 * The settings document of each cluster (schema 8). Nothing stored is every default. Removing a cluster removes its
 * document. Only the use cases that `ClusterSettingsArchitectureTest` names call [update].
 */
interface ClusterSettingsStore {
    fun observe(cluster: ClusterId): Flow<ClusterSettingsRead>

    /**
     * Reads, changes and writes in one transaction, so two changes at once both stay. Only what [change] changed is
     * written; everything the app does not know in the document stays as it is.
     */
    suspend fun update(cluster: ClusterId, change: (ClusterSettings) -> ClusterSettings): SettingsWrite
}
