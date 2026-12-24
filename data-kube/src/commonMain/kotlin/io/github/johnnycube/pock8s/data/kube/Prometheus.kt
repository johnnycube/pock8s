package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.ServiceProxyFailure
import io.github.johnnycube.kubekmp.client.ServiceProxyGet
import io.github.johnnycube.kubekmp.client.serviceProxyFailure
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.core.StatusReasons
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Names
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusPayload
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.ServicePortInfo
import io.github.johnnycube.pock8s.domain.port.PrometheusPort
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

/**
 * Prometheus on one cluster, through this session's client and nothing else, so its credentials, its TLS trust and its
 * consent apply as to every read.
 *
 * The detection is one list of Services per selector of [PrometheusLimits.SELECTORS], across namespaces or in one, bounded
 * by [PrometheusLimits.MAX_SERVICES] and [PrometheusLimits.MAX_SERVICE_BYTES]; of each Service only its namespace, its name,
 * its ports, its selector, whether it selects pods and whether it is labelled a VictoriaMetrics are read. The probe and a
 * query are one kube-kmp `serviceProxyGet` each: a GET, to the two paths of Prometheus's query API only behind the endpoint's
 * checked path prefix, with the query as encoded parameters, `Accept: application/json` and a limit of size and time.
 *
 * The answer leaves as bytes for the domain's decoder; one larger than the limit is not read at all and is refused as
 * [PrometheusRefusal.TOO_LARGE], that chart's alone. An error answer is told by its code alone: the API server's own
 * (kube-kmp's [serviceProxyFailure]), its own 403 as `get services/proxy` and its own 401 as refused credentials, else
 * Prometheus's code. A 401 or 403 is the API server's only when it is its `Status` ([isApiServerDenial],
 * [KubeException.Api.isCredentialRejection]): a proxy in front of Prometheus (kube-rbac-proxy, oauth-proxy) answers 401 or
 * 403 of its own, which says nothing about the session's credentials or its RBAC. Nothing of an error body is kept, the
 * API server's message included, since the workload can write it.
 */
internal class KubePrometheusPort(private val holder: ClientHolder, private val auth: AuthContext) : PrometheusPort {
    override suspend fun services(selector: String, namespace: String?): Outcome<List<DetectedService>> {
        if (selector !in PrometheusLimits.SELECTORS) return Outcome.Failure(KubeFailure.InvalidName(selector))
        if (namespace != null && !Names.isDns1123Label(namespace)) return Outcome.Failure(KubeFailure.InvalidName(namespace))
        val subject = RequestSubject("list", "", SERVICES.resource, namespace)
        val services = if (namespace == null) SERVICES_REF.allNamespaces() else SERVICES_REF.inNamespace(namespace)
        return outcomeOf(subject, auth) {
            val options = ListOptions(
                labelSelector = selector,
                limit = PrometheusLimits.MAX_SERVICES,
                maxBodyBytes = PrometheusLimits.MAX_SERVICE_BYTES,
            )
            holder.get().list(services, options).items.mapNotNull(::serviceOf)
        }
    }

    override suspend fun query(endpoint: PrometheusEndpoint, path: String, parameters: List<Pair<String, String>>): PrometheusAnswer {
        if (path != PrometheusLimits.QUERY_PATH && path != PrometheusLimits.RANGE_PATH) {
            return PrometheusAnswer.Failed(KubeFailure.InvalidName(path))
        }
        return get(endpoint, path, parameters, PrometheusLimits.MAX_BODY_BYTES, PrometheusLimits.TIMEOUT)
    }

    override suspend fun probe(endpoint: PrometheusEndpoint, atSeconds: Long): PrometheusAnswer = get(
        endpoint,
        PrometheusLimits.QUERY_PATH,
        listOf("query" to PrometheusLimits.PROBE_QUERY, "time" to atSeconds.toString()),
        PrometheusLimits.PROBE_MAX_BODY_BYTES,
        PrometheusLimits.PROBE_TIMEOUT,
    )

    private suspend fun get(
        endpoint: PrometheusEndpoint,
        path: String,
        parameters: List<Pair<String, String>>,
        maxBodyBytes: Long,
        timeout: Duration,
    ): PrometheusAnswer {
        if (!endpoint.isValid) return PrometheusAnswer.Failed(KubeFailure.InvalidName(endpoint.label))
        val subject = RequestSubject("get", "", SERVICES.resource, endpoint.namespace, endpoint.proxyName, subresource = PROXY)
        return try {
            val request = ServiceProxyGet.of(
                namespace = endpoint.namespace,
                service = endpoint.service,
                path = endpoint.pathPrefix + path,
                query = parameters,
                port = endpoint.port,
                accept = JSON,
                maxBodyBytes = maxBodyBytes,
                timeout = timeout,
            )
            PrometheusAnswer.Body(PrometheusPayload(holder.get().serviceProxyGet(request).body))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: KubeException.Api) {
            when (error.serviceProxyFailure) {
                ServiceProxyFailure.SERVICE_NOT_FOUND -> PrometheusAnswer.NotReached(ProxyProblem.SERVICE_NOT_FOUND)
                ServiceProxyFailure.PORT_NOT_FOUND -> PrometheusAnswer.NotReached(ProxyProblem.PORT_NOT_FOUND)
                ServiceProxyFailure.NO_ENDPOINTS -> PrometheusAnswer.NotReached(ProxyProblem.NO_ENDPOINTS)
                ServiceProxyFailure.UNREACHABLE -> PrometheusAnswer.NotReached(ProxyProblem.UNREACHABLE)
                else -> when {
                    isApiServerDenial(error, endpoint) -> PrometheusAnswer.Failed(KubeFailure.Forbidden(subject.query, endpoint.namespace))
                    error.isCredentialRejection -> PrometheusAnswer.Failed(KubeFailure.Unauthorized)
                    else -> PrometheusAnswer.Rejected(error.code)
                }
            }
        } catch (error: KubeException.Transport) {
            when (error.failure) {
                is TransportFailure.Timeout -> PrometheusAnswer.NotReached(ProxyProblem.TIMEOUT)
                is TransportFailure.ResponseTooLarge -> PrometheusAnswer.Refused(PrometheusRefusal.TOO_LARGE)
                // The API server hands the workload's redirect on (a login page in front of it); it is never followed, and
                // it says nothing about the cluster.
                TransportFailure.RedirectRefused -> PrometheusAnswer.Refused(PrometheusRefusal.NOT_PROMETHEUS)
                else -> PrometheusAnswer.Failed(KubeFailures.of(error, subject, auth))
            }
        } catch (error: Exception) {
            PrometheusAnswer.Failed(KubeFailures.of(error, subject, auth))
        }
    }

    override fun toString(): String = "KubePrometheusPort"

    private companion object {
        val SERVICES = GroupVersionResource("", "v1", "services")
        val SERVICES_REF = ResourceRef(SERVICES, namespaced = true)
        const val PROXY = "proxy"
        const val JSON = "application/json"
        const val MAX_PORTS = 32

        /**
         * The API server's own refusal of the proxy request by RBAC: a 403 `Status` with reason `Forbidden` whose message
         * starts as its authorizer writes it for this path, `services "<service>:<port>" is forbidden: `. A body that is
         * no `Status` has no message (kube-kmp keeps none), so a workload's plain 403 is never this. A workload could still
         * write that `Status`; then the app shows a missing permission, the cautious reading.
         */
        fun isApiServerDenial(error: KubeException.Api, endpoint: PrometheusEndpoint): Boolean =
            error.isForbidden &&
                error.status.reason == StatusReasons.FORBIDDEN &&
                error.status.message.orEmpty().startsWith("services \"${endpoint.proxyName}\" is forbidden: ")

        /** What the detection reads of a Service, or null for one whose names the proxy would refuse. */
        fun serviceOf(obj: KubeObject): DetectedService? {
            val namespace = obj.namespace?.takeIf(Names::isDns1123Label) ?: return null
            val name = obj.name?.takeIf(PrometheusLimits::isServiceName) ?: return null
            val spec = obj.raw["spec"] as? JsonObject
            val ports = (spec?.get("ports") as? JsonArray).orEmpty().take(MAX_PORTS).mapNotNull { port ->
                val fields = port as? JsonObject ?: return@mapNotNull null
                val number = (fields["port"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: return@mapNotNull null
                val portName = (fields["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(PrometheusLimits::isPort)
                ServicePortInfo(portName, number).takeIf { number in 1..MAX_PORT }
            }
            val external = (spec?.get("type") as? JsonPrimitive)?.content == "ExternalName"
            val selector = (spec?.get("selector") as? JsonObject).orEmpty()
                .mapValues { (_, value) -> (value as? JsonPrimitive)?.content.orEmpty() }
            val vmSingle = obj.labels[PrometheusLimits.NAME_LABEL] == PrometheusLimits.VM_SINGLE
            return DetectedService(namespace, name, ports, selector.isNotEmpty() && !external, vmSingle, selector)
        }

        const val MAX_PORT = 65535
    }
}
