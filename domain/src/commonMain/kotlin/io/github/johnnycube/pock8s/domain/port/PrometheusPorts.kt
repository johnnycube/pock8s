package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusDecoding
import io.github.johnnycube.pock8s.domain.model.PrometheusPayload
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import kotlinx.coroutines.flow.Flow

/**
 * Prometheus on one cluster (backlog M7-4): a session port of the read gateway, so every call goes
 * through the session's credentials, its trust and its consent like any other read. It writes nothing and decodes nothing.
 */
interface PrometheusPort {
    /**
     * The Services of all namespaces that [selector] (one `key=value` of `PrometheusLimits.SELECTORS`) selects, at most
     * `PrometheusLimits.MAX_SERVICES`, with their ports. A denial fails with `Forbidden` naming `list services`.
     */
    suspend fun services(selector: String): Outcome<List<DetectedService>>

    /**
     * One GET of [path] (only `PrometheusLimits.QUERY_PATH` or `RANGE_PATH`) through the API server's proxy of [source],
     * bounded by `PrometheusLimits.MAX_BODY_BYTES` and `TIMEOUT`. A denial fails with `Forbidden` naming
     * `get services/proxy` on the Service.
     */
    suspend fun query(source: PrometheusSource, path: String, parameters: List<Pair<String, String>>): PrometheusAnswer

    /** The port of a session that cannot read Prometheus; every call fails without a request. */
    object Unavailable : PrometheusPort {
        private val failure = KubeFailure.Unexpected("Reading Prometheus is not available")

        override suspend fun services(selector: String): Outcome<List<DetectedService>> = Outcome.Failure(failure)

        override suspend fun query(source: PrometheusSource, path: String, parameters: List<Pair<String, String>>): PrometheusAnswer =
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
 * The per-cluster opt-in of the Prometheus charts and the Service chosen (schema 7). Off when nothing is stored; turning it
 * off forgets the Service. Removing a cluster removes its row.
 */
interface PrometheusSettingsStore {
    fun observe(cluster: ClusterId): Flow<PrometheusSetting>

    /** Stores [setting]; one that is not enabled removes the row. */
    suspend fun save(cluster: ClusterId, setting: PrometheusSetting)
}
