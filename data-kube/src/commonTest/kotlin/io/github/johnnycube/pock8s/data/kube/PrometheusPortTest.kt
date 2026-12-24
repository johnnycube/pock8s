package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.RawResponse
import io.github.johnnycube.kubekmp.client.ServiceProxyGet
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.ServicePortInfo
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

/**
 * Prometheus as the gateway reads it: Services listed by their labels with only names and ports kept, and GETs through
 * kube-kmp's Service proxy to the two query paths only, bounded, with the API server's failures told by code.
 */
class PrometheusPortTest {
    private val client = FakeKubeClient()
    private val endpoint = PrometheusEndpoint("monitoring", "prometheus", "web")

    private fun TestScope.prometheus() = KubeClusterSession(
        ClusterId("lab"),
        ClientHolder { client },
        ApiDocumentCache.None,
        TestTime(),
        AuthContext.None,
        CoroutineScope(backgroundScope.coroutineContext),
        KubeWriteChannels.forTests(TestWriteAuthority().guard),
        masking = KubeFixtures.editMasking(),
    ).prometheus

    private fun service(
        namespace: String,
        name: String,
        labels: String,
        ports: String,
        rest: String = ""","selector":{"app":"prometheus"},"type":"ClusterIP"""",
    ) = KubeObject(
        Json.parseToJsonElement(
            """{"apiVersion":"v1","kind":"Service","metadata":{"name":"$name","namespace":"$namespace","labels":{$labels}},""" +
                """"spec":{"ports":[$ports]$rest}}""",
        ).jsonObject,
    )

    private val request = ServiceProxyGet.of("monitoring", "prometheus", PrometheusLimits.QUERY_PATH, port = "web")

    private fun apiError(code: Int, message: String) =
        KubeException.Api(KubeStatus(code = code, status = "Failure", reason = "x", message = message))

    @Test
    fun servicesAreListedAcrossNamespacesByOneLabelWithTheirPorts() = runTest {
        client.put(
            SERVICES,
            service(
                "monitoring",
                "prometheus-operated",
                "\"operated-prometheus\":\"true\"",
                """{"name":"web","port":9090},{"port":8080}""",
            ),
            service("shop", "api", "\"app\":\"api\"", """{"name":"http","port":80}"""),
        )
        val found = assertIs<Outcome.Success<List<DetectedService>>>(prometheus().services("operated-prometheus=true")).value
        assertEquals(
            listOf(
                DetectedService(
                    "monitoring",
                    "prometheus-operated",
                    listOf(ServicePortInfo("web", 9090), ServicePortInfo(null, 8080)),
                    selector = mapOf("app" to "prometheus"),
                ),
            ),
            found,
        )
        val options = client.calls.single { it.verb == Verb.LIST }.options as ListOptions
        assertEquals("operated-prometheus=true", options.labelSelector)
        assertEquals(PrometheusLimits.MAX_SERVICES, options.limit)
        assertEquals(PrometheusLimits.MAX_SERVICE_BYTES, options.maxBodyBytes)
    }

    /** Both point where their author says, not at pods of the cluster: Automatic must know and leave them. */
    @Test
    fun aServiceThatSelectsNoPodsIsToldApart() = runTest {
        val port = """{"name":"web","port":9090}"""
        val label = "\"operated-prometheus\":\"true\""
        client.put(
            SERVICES,
            service("a", "external", label, port, ""","type":"ExternalName","externalName":"prometheus.example""""),
            service("a", "external-selecting", label, port, ""","type":"ExternalName","selector":{"app":"x"}"""),
            service("a", "by-hand", label, port, rest = ""),
            service("a", "empty", label, port, ""","selector":{}"""),
            service("a", "pods", label, port),
        )
        val found = assertIs<Outcome.Success<List<DetectedService>>>(prometheus().services("operated-prometheus=true")).value
        assertEquals(listOf("pods"), found.filter { it.selectsPods }.map { it.name })
        assertEquals(5, found.size)
    }

    @Test
    fun aVictoriaMetricsIsToldByItsLabelNotByItsName() = runTest {
        val port = """{"name":"http","port":8429}"""
        client.put(
            SERVICES,
            service("a", "metrics", "\"app.kubernetes.io/name\":\"vmsingle\"", port),
            service("a", "vmsingle-like", "\"app.kubernetes.io/name\":\"prometheus\"", port),
        )
        val found = assertIs<Outcome.Success<List<DetectedService>>>(prometheus().services(PrometheusLimits.NAME_SELECTOR)).value
        assertEquals(mapOf("metrics" to true, "vmsingle-like" to false), found.associate { it.name to it.vmSingle })
    }

    @Test
    fun oneNamespaceIsListedWhenItIsNamed() = runTest {
        val label = "\"operated-prometheus\":\"true\""
        client.put(SERVICES, service("team", "p", label, """{"port":9090}"""), service("other", "p", label, """{"port":9090}"""))
        val port = prometheus()
        val found = assertIs<Outcome.Success<List<DetectedService>>>(port.services("operated-prometheus=true", "team")).value
        assertEquals(listOf("team"), found.map { it.namespace })
        client.failNext(Verb.LIST, apiError(403, "no"))
        val denied = assertIs<Outcome.Failure>(port.services("operated-prometheus=true", "team")).failure
        assertEquals("team", assertIs<KubeFailure.Forbidden>(denied).namespace)
        assertIs<Outcome.Failure>(port.services("operated-prometheus=true", "../team"))
        assertEquals(2, client.calls.count { it.verb == Verb.LIST })
    }

    @Test
    fun theProbeIsOneSmallQueryThatNamesNothingAndThePrefixStandsBeforeThePath() = runTest {
        val port = prometheus()
        val prefixed = PrometheusEndpoint("vm", "vmselect-main", "8481", "/select/0/prometheus")
        port.probe(prefixed, 7)
        port.query(prefixed, PrometheusLimits.RANGE_PATH, listOf("query" to "up"))
        port.probe(endpoint, 7)
        val (probe, query, plain) = client.calls.map { it.options as ServiceProxyGet }
        val root = "/api/v1/namespaces/vm/services/vmselect-main%3A8481/proxy/select/0/prometheus"
        assertEquals("$root/api/v1/query", probe.path)
        assertEquals(listOf("query" to "vector(1)", "time" to "7"), probe.query)
        assertEquals(64L * 1024, probe.maxBodyBytes)
        assertEquals(10.seconds, probe.timeout)
        assertEquals("$root/api/v1/query_range", query.path)
        assertEquals("/api/v1/namespaces/monitoring/services/prometheus%3Aweb/proxy/api/v1/query", plain.path)
    }

    /** A login page in front of the Service answers with a redirect: it is not followed, and it is no failure of the cluster. */
    @Test
    fun aRedirectIsNoPrometheus() = runTest {
        val port = prometheus()
        val redirect = KubeException.Transport(TransportFailure.RedirectRefused, "The server sent a redirect")
        client.failNext(Verb.SERVICE_PROXY_GET, redirect)
        assertEquals(PrometheusAnswer.Refused(PrometheusRefusal.NOT_PROMETHEUS), port.probe(endpoint, 7))
        client.failNext(Verb.SERVICE_PROXY_GET, redirect)
        val chart = port.query(endpoint, PrometheusLimits.RANGE_PATH, emptyList())
        assertEquals(PrometheusAnswer.Refused(PrometheusRefusal.NOT_PROMETHEUS), chart)
    }

    @Test
    fun onlyTheKnownSelectorsAreListed() = runTest {
        assertEquals(Outcome.Failure(KubeFailure.InvalidName("app=api")), prometheus().services("app=api"))
        assertEquals(emptyList(), client.calls)
    }

    @Test
    fun aDeniedListNamesListServices() = runTest {
        client.failNext(Verb.LIST, apiError(403, "no"))
        val failure =
            assertIs<KubeFailure.Forbidden>(assertIs<Outcome.Failure>(prometheus().services(PrometheusLimits.SELECTORS[0])).failure)
        assertEquals("list", failure.query.verb)
        assertEquals("services", failure.query.target)
    }

    @Test
    fun servicesPastTheLimitsAreAFailureAndNotAnEmptyList() = runTest {
        client.failNext(Verb.LIST, KubeException.Decode("too many values", overLimit = true))
        assertEquals(Outcome.Failure(KubeFailures.OVER_LIMIT), prometheus().services(PrometheusLimits.SELECTORS[0]))
    }

    @Test
    fun aQueryIsOneBoundedProxyGetWithItsParameters() = runTest {
        client.setServiceProxy(request, RawResponse(200, "application/json", """{"status":"success"}""".encodeToByteArray()))
        val answer = prometheus().query(endpoint, PrometheusLimits.QUERY_PATH, listOf("query" to "sum(up)", "time" to "1"))
        assertContentEquals("""{"status":"success"}""".encodeToByteArray(), assertIs<PrometheusAnswer.Body>(answer).payload.bytes)
        val call = client.calls.single { it.verb == Verb.SERVICE_PROXY_GET }
        val sent = call.options as ServiceProxyGet
        assertEquals("/api/v1/namespaces/monitoring/services/prometheus%3Aweb/proxy/api/v1/query", sent.path)
        assertEquals(listOf("query" to "sum(up)", "time" to "1"), sent.query)
        assertEquals(PrometheusLimits.MAX_BODY_BYTES, sent.maxBodyBytes)
        assertEquals(20.seconds, sent.timeout)
        assertEquals("application/json", sent.accept)
    }

    @Test
    fun noOtherPathAndNoInvalidServiceIsAsked() = runTest {
        val port = prometheus()
        assertIs<PrometheusAnswer.Failed>(port.query(endpoint, "/api/v1/admin/tsdb/snapshot", emptyList()))
        assertIs<PrometheusAnswer.Failed>(port.query(endpoint, "/federate", emptyList()))
        assertIs<PrometheusAnswer.Failed>(port.query(endpoint.copy(service = "a:b"), PrometheusLimits.QUERY_PATH, emptyList()))
        assertIs<PrometheusAnswer.Failed>(port.query(endpoint.copy(namespace = "../x"), PrometheusLimits.QUERY_PATH, emptyList()))
        assertIs<PrometheusAnswer.Failed>(port.query(endpoint.copy(pathPrefix = "/a/../b"), PrometheusLimits.QUERY_PATH, emptyList()))
        assertIs<PrometheusAnswer.Failed>(port.probe(endpoint.copy(pathPrefix = "/x?query=up"), 7))
        assertEquals(emptyList(), client.calls)
    }

    @Test
    fun anAnswerLargerThanTheLimitIsRefusedBeforeItIsRead() = runTest {
        val body = ByteArray(PrometheusLimits.MAX_BODY_BYTES.toInt() + 1) { 'x'.code.toByte() }
        client.setServiceProxy(request, RawResponse(200, "application/json", body))
        assertEquals(
            PrometheusAnswer.Refused(PrometheusRefusal.TOO_LARGE),
            prometheus().query(endpoint, PrometheusLimits.QUERY_PATH, emptyList()),
        )
    }

    @Test
    fun theApiServersFailuresAreToldByWhatTheProxySaid() = runTest {
        val port = prometheus()
        suspend fun after(error: Throwable): PrometheusAnswer {
            client.failNext(Verb.SERVICE_PROXY_GET, error)
            return port.query(endpoint, PrometheusLimits.RANGE_PATH, emptyList())
        }
        assertEquals(
            PrometheusAnswer.NotReached(ProxyProblem.NO_ENDPOINTS),
            after(apiError(503, "no endpoints available for service \"prometheus\"")),
        )
        assertEquals(
            PrometheusAnswer.NotReached(ProxyProblem.UNREACHABLE),
            after(apiError(503, "error trying to reach service: dial tcp 10.42.0.9:9090: connect: connection refused")),
        )
        assertEquals(PrometheusAnswer.NotReached(ProxyProblem.SERVICE_NOT_FOUND), after(apiError(404, "services \"prometheus\" not found")))
        val denied = assertIs<KubeFailure.Forbidden>(assertIs<PrometheusAnswer.Failed>(after(API_SERVER_403)).failure)
        assertEquals("services/proxy", denied.query.target)
        assertEquals("prometheus:web", denied.query.name)
        assertEquals("monitoring", denied.namespace)
        assertEquals(PrometheusAnswer.Failed(KubeFailure.Unauthorized), after(API_SERVER_401))
        // Prometheus's own refusal of a query: the code only, nothing of the body.
        assertEquals(PrometheusAnswer.Rejected(400), after(apiError(400, "bad_data: <anything the workload wrote>")))
        assertEquals(PrometheusAnswer.Rejected(503), after(apiError(503, "query timed out")))
    }

    /**
     * A proxy in front of Prometheus (kube-rbac-proxy, oauth-proxy) gets no token from the API server and answers 401 or 403
     * of its own, plain text or JSON that is no `Status`. That is Prometheus refusing, not the session's credentials or RBAC:
     * no sign-in shown, no permission named, the access cache kept.
     */
    @Test
    fun aWorkloads401Or403IsItsOwnRefusal() = runTest {
        val port = prometheus()
        suspend fun after(code: Int, reason: String?, message: String?): PrometheusAnswer {
            client.failNext(Verb.SERVICE_PROXY_GET, KubeException.Api(KubeStatus(code, "Failure", reason, message)))
            return port.query(endpoint, PrometheusLimits.RANGE_PATH, emptyList())
        }
        // A body that is no Status: kube-kmp keeps no message and names the reason by the code alone.
        assertEquals(PrometheusAnswer.Rejected(401), after(401, "Unauthorized", null))
        assertEquals(PrometheusAnswer.Rejected(403), after(403, "Forbidden", null))
        // A Status that is not the authorizer's refusal of this path: another Service's name, another message.
        assertEquals(PrometheusAnswer.Rejected(403), after(403, "Forbidden", "services \"other:web\" is forbidden: x"))
        assertEquals(PrometheusAnswer.Rejected(401), after(401, "Unauthorized", "token expired"))
        // The API server's own answers stay what they are.
        assertIs<PrometheusAnswer.Failed>(after(403, "Forbidden", FORBIDDEN_MESSAGE))
        assertEquals(PrometheusAnswer.Failed(KubeFailure.Unauthorized), after(401, "Unauthorized", "Unauthorized"))
    }

    private companion object {
        val SERVICES = GroupVersionResource("", "v1", "services")

        /** The authorizer's message for this path, as k3s v1.35.5 wrote it for a service account without the rule. */
        const val FORBIDDEN_MESSAGE = "services \"prometheus:web\" is forbidden: User \"system:serviceaccount:monitoring:by-name\" " +
            "cannot get resource \"services/proxy\" in API group \"\" in the namespace \"monitoring\""
        val API_SERVER_403 = KubeException.Api(KubeStatus(403, "Failure", "Forbidden", FORBIDDEN_MESSAGE))
        val API_SERVER_401 = KubeException.Api(KubeStatus(401, "Failure", "Unauthorized", "Unauthorized"))
    }
}
