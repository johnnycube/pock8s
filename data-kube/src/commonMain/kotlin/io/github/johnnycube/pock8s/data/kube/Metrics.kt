package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.RawGet
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsPayload
import io.github.johnnycube.pock8s.domain.model.Names
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.MetricsPort

/**
 * metrics-server's API on one cluster (M7-3): raw GETs of `metrics.k8s.io/v1beta1`, each bounded by its own `maxBodyBytes`
 * ([MetricsLimits.MAX_NODE_BYTES], [MetricsLimits.MAX_POD_BYTES]) so a large cluster's answer fails as too large before it
 * is read whole, and one GET of the metrics APIService. The answers leave as bytes for the domain's decoder; nothing is
 * parsed here, and nothing is cached.
 *
 * Paths are built from validated segments by kube-kmp; a namespace must be a DNS label and a name may not hold a `/`, so
 * neither reaches another path. A label selector goes as the query parameter `labelSelector`, encoded by the engine. The
 * permission named by a 403 is list or get on `nodes.metrics.k8s.io` or `pods.metrics.k8s.io`.
 */
internal class KubeMetricsPort(private val holder: ClientHolder, private val auth: AuthContext) : MetricsPort {
    override suspend fun nodes(name: String?): Outcome<MetricsPayload> {
        if (name != null && !isName(name)) return Outcome.Failure(KubeFailure.InvalidName(name))
        val subject = RequestSubject(if (name == null) "list" else "get", MetricsLimits.GROUP, NODES, null, name)
        return read(subject, listOfNotNull(*BASE, NODES, name), emptyList(), MetricsLimits.MAX_NODE_BYTES)
    }

    override suspend fun pods(namespace: String?, name: String?, selector: String?): Outcome<MetricsPayload> {
        if (namespace != null && !Names.isDns1123Label(namespace)) return Outcome.Failure(KubeFailure.InvalidName(namespace))
        if (name != null && (namespace == null || !isName(name))) return Outcome.Failure(KubeFailure.InvalidName(name))
        val subject = RequestSubject(if (name == null) "list" else "get", MetricsLimits.GROUP, PODS, namespace, name)
        val segments = buildList {
            addAll(BASE)
            if (namespace != null) {
                add("namespaces")
                add(namespace)
            }
            add(PODS)
            name?.let(::add)
        }
        val query = selector?.takeIf { name == null }?.let { listOf("labelSelector" to it) }.orEmpty()
        return read(subject, segments, query, MetricsLimits.MAX_POD_BYTES)
    }

    override suspend fun apiService(): Outcome<MetricsPayload> {
        val subject = RequestSubject("get", API_REGISTRATION, "apiservices", null, MetricsLimits.API_SERVICE)
        val segments = listOf("apis", API_REGISTRATION, "v1", "apiservices", MetricsLimits.API_SERVICE)
        return read(subject, segments, emptyList(), MAX_API_SERVICE_BYTES)
    }

    private suspend fun read(
        subject: RequestSubject,
        segments: List<String>,
        query: List<Pair<String, String>>,
        maxBodyBytes: Long,
    ): Outcome<MetricsPayload> = outcomeOf(subject, auth) {
        MetricsPayload(holder.get().getRaw(RawGet.of(segments, query, maxBodyBytes = maxBodyBytes)).body)
    }

    override fun toString(): String = "KubeMetricsPort"

    private companion object {
        val BASE = arrayOf("apis", MetricsLimits.GROUP, MetricsLimits.VERSION)
        const val NODES = "nodes"
        const val PODS = "pods"
        const val API_REGISTRATION = "apiregistration.k8s.io"
        const val MAX_API_SERVICE_BYTES = 64L * 1024
        const val MAX_NAME = 253

        fun isName(name: String): Boolean = name.isNotEmpty() && name.length <= MAX_NAME && '/' !in name && name != "." && name != ".."
    }
}
