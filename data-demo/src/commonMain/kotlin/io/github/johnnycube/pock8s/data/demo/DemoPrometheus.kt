package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.port.PrometheusPort

/** The demo runs no Prometheus, and says so as a cluster without one does: no Service is found, and there is none to ask. */
internal class DemoPrometheus(private val isClosed: () -> Boolean) : PrometheusPort {
    override suspend fun services(selector: String, namespace: String?): Outcome<List<DetectedService>> =
        if (isClosed()) Outcome.Failure(KubeFailure.SessionClosed) else Outcome.Success(emptyList())

    override suspend fun probe(endpoint: PrometheusEndpoint, atSeconds: Long): PrometheusAnswer = nobody()

    override suspend fun query(endpoint: PrometheusEndpoint, path: String, parameters: List<Pair<String, String>>): PrometheusAnswer =
        nobody()

    private fun nobody(): PrometheusAnswer =
        if (isClosed()) PrometheusAnswer.Failed(KubeFailure.SessionClosed) else PrometheusAnswer.NotReached(ProxyProblem.SERVICE_NOT_FOUND)
}
