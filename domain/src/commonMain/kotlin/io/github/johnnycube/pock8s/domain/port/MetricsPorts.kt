package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.ApiServiceCondition
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsDecoding
import io.github.johnnycube.pock8s.domain.model.MetricsPayload
import io.github.johnnycube.pock8s.domain.model.Outcome

/**
 * metrics-server's API on one cluster (backlog M7-3): GETs of `metrics.k8s.io/v1beta1`, each bounded by its own body
 * limit (`MetricsLimits`), and of the metrics APIService. A session port of the read gateway; it decodes nothing and
 * writes nothing. A forbidden read fails with `Forbidden` naming the list or get permission of the metrics API; a
 * metrics API that does not answer fails as the server said (503, 404).
 */
interface MetricsPort {
    /** `GET /apis/metrics.k8s.io/v1beta1/nodes`, or one node's when [name] is set. */
    suspend fun nodes(name: String? = null): Outcome<MetricsPayload>

    /**
     * The pods of [namespace] (all namespaces when null), only those [selector] selects when it is set, or one pod's when
     * [name] is set (then [namespace] is required).
     */
    suspend fun pods(namespace: String?, name: String? = null, selector: String? = null): Outcome<MetricsPayload>

    /** `GET /apis/apiregistration.k8s.io/v1/apiservices/v1beta1.metrics.k8s.io`, for the reason it is not available. */
    suspend fun apiService(): Outcome<MetricsPayload>

    /** The port of a session that cannot read metrics; every call fails without a request. */
    object Unavailable : MetricsPort {
        private val failure = Outcome.Failure(KubeFailure.Unexpected("Reading metrics is not available"))

        override suspend fun nodes(name: String?): Outcome<MetricsPayload> = failure

        override suspend fun pods(namespace: String?, name: String?, selector: String?): Outcome<MetricsPayload> = failure

        override suspend fun apiService(): Outcome<MetricsPayload> = failure
    }
}

/**
 * Decodes the answers of the metrics API (`data-observability`): NodeMetrics and PodMetrics, alone or as a list, and the
 * `Available` condition of an APIService. Stateless and app-scoped; it reads no cluster and sends nothing. A refusal
 * carries nothing of the answer.
 */
interface MetricsDecoder {
    /** Node usage, keyed by node name. */
    fun nodes(payload: MetricsPayload): MetricsDecoding

    /** Pod usage, the containers of each pod summed, keyed by namespace and name. */
    fun pods(payload: MetricsPayload): MetricsDecoding

    /** The `Available` condition of an APIService, or null when the answer has none or is no APIService. */
    fun apiService(payload: MetricsPayload): ApiServiceCondition?
}
