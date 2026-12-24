package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.RawResponse
import io.github.johnnycube.kubekmp.client.ServiceProxyGet
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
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
 * Prometheus as the gateway reads it (M7-4): Services listed by their labels with only names and ports kept, and GETs
 * through kube-kmp's Service proxy to the two query paths only, bounded, with the API server's failures told by code.
 */
class PrometheusPortTest {
    private val client = FakeKubeClient()
    private val source = PrometheusSource("monitoring", "prometheus", "web")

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

    private fun service(namespace: String, name: String, labels: String, ports: String) = KubeObject(
        Json.parseToJsonElement(
            """{"apiVersion":"v1","kind":"Service","metadata":{"name":"$name","namespace":"$namespace","labels":{$labels}},""" +
                """"spec":{"ports":[$ports]}}""",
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
            listOf(DetectedService("monitoring", "prometheus-operated", listOf(ServicePortInfo("web", 9090), ServicePortInfo(null, 8080)))),
            found,
        )
        val options = client.calls.single { it.verb == Verb.LIST }.options as ListOptions
        assertEquals("operated-prometheus=true", options.labelSelector)
        assertEquals(PrometheusLimits.MAX_SERVICES, options.limit)
        assertEquals(PrometheusLimits.MAX_SERVICE_BYTES, options.maxBodyBytes)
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
        val answer = prometheus().query(source, PrometheusLimits.QUERY_PATH, listOf("query" to "sum(up)", "time" to "1"))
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
        assertIs<PrometheusAnswer.Failed>(port.query(source, "/api/v1/admin/tsdb/snapshot", emptyList()))
        assertIs<PrometheusAnswer.Failed>(port.query(source, "/federate", emptyList()))
        assertIs<PrometheusAnswer.Failed>(port.query(source.copy(service = "a:b"), PrometheusLimits.QUERY_PATH, emptyList()))
        assertIs<PrometheusAnswer.Failed>(port.query(source.copy(namespace = "../x"), PrometheusLimits.QUERY_PATH, emptyList()))
        assertEquals(emptyList(), client.calls)
    }

    @Test
    fun anAnswerLargerThanTheLimitIsRefusedBeforeItIsRead() = runTest {
        val body = ByteArray(PrometheusLimits.MAX_BODY_BYTES.toInt() + 1) { 'x'.code.toByte() }
        client.setServiceProxy(request, RawResponse(200, "application/json", body))
        assertEquals(
            PrometheusAnswer.Refused(PrometheusRefusal.TOO_LARGE),
            prometheus().query(source, PrometheusLimits.QUERY_PATH, emptyList()),
        )
    }

    @Test
    fun theApiServersFailuresAreToldByWhatTheProxySaid() = runTest {
        val port = prometheus()
        suspend fun after(error: Throwable): PrometheusAnswer {
            client.failNext(Verb.SERVICE_PROXY_GET, error)
            return port.query(source, PrometheusLimits.RANGE_PATH, emptyList())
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
            return port.query(source, PrometheusLimits.RANGE_PATH, emptyList())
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
