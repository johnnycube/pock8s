package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.RawGet
import io.github.johnnycube.kubekmp.client.RawResponse
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsPayload
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** metrics-server's API as the gateway reads it (M7-3): GETs of fixed paths, each with its own body limit, bytes only. */
class MetricsPortTest {
    private val client = FakeKubeClient()

    private fun TestScope.metrics() = KubeClusterSession(
        ClusterId("lab"),
        ClientHolder { client },
        ApiDocumentCache.None,
        TestTime(),
        AuthContext.None,
        CoroutineScope(backgroundScope.coroutineContext),
        KubeWriteChannels.forTests(TestWriteAuthority().guard),
        masking = KubeFixtures.editMasking(),
    ).metrics

    private fun answer(path: String, body: String) = client.setRaw(path, RawResponse(200, "application/json", body.encodeToByteArray()))

    @Test
    fun theNodesAndOneNodeAreReadAsBytesWithTheNodeLimit() = runTest {
        answer("/apis/metrics.k8s.io/v1beta1/nodes", """{"kind":"NodeMetricsList"}""")
        answer("/apis/metrics.k8s.io/v1beta1/nodes/n1", """{"kind":"NodeMetrics"}""")
        val port = metrics()
        val list = assertIs<Outcome.Success<MetricsPayload>>(port.nodes()).value
        assertContentEquals("""{"kind":"NodeMetricsList"}""".encodeToByteArray(), list.bytes)
        assertIs<Outcome.Success<*>>(port.nodes("n1"))
        val options = client.calls.filter { it.verb == Verb.GET_RAW }.map { it.options as RawGet }
        assertEquals(listOf(MetricsLimits.MAX_NODE_BYTES, MetricsLimits.MAX_NODE_BYTES), options.map { it.maxBodyBytes })
    }

    @Test
    fun podsAreReadPerNamespaceOrAllWithTheSelectorAsAQueryParameter() = runTest {
        answer("/apis/metrics.k8s.io/v1beta1/namespaces/shop/pods", "{}")
        answer("/apis/metrics.k8s.io/v1beta1/pods", "{}")
        answer("/apis/metrics.k8s.io/v1beta1/namespaces/shop/pods/api-1", "{}")
        val port = metrics()
        assertIs<Outcome.Success<*>>(port.pods("shop", selector = "app=api,tier in (web)"))
        assertIs<Outcome.Success<*>>(port.pods(null))
        assertIs<Outcome.Success<*>>(port.pods("shop", "api-1"))
        val calls = client.calls.filter { it.verb == Verb.GET_RAW }
        assertEquals(
            listOf("app=api,tier in (web)"),
            (calls[0].options as RawGet).query.filter {
                it.first == "labelSelector"
            }.map { it.second },
        )
        assertEquals(MetricsLimits.MAX_POD_BYTES, (calls[1].options as RawGet).maxBodyBytes)
        assertTrue(calls[2].path.endsWith("/namespaces/shop/pods/api-1"), calls[2].path)
    }

    @Test
    fun namesThatWouldReachAnotherPathAreRefusedWithoutARequest() = runTest {
        val port = metrics()
        assertEquals(Outcome.Failure(KubeFailure.InvalidName("Shop")), port.pods("Shop"))
        assertEquals(Outcome.Failure(KubeFailure.InvalidName("a/b")), port.pods("shop", "a/b"))
        assertEquals(Outcome.Failure(KubeFailure.InvalidName("api")), port.pods(null, "api"))
        assertEquals(Outcome.Failure(KubeFailure.InvalidName("..")), port.nodes(".."))
        assertEquals(emptyList(), client.calls.filter { it.verb == Verb.GET_RAW })
    }

    @Test
    fun anAnswerLargerThanTheLimitFailsBeforeItIsRead() = runTest {
        answer("/apis/metrics.k8s.io/v1beta1/nodes", "x".repeat(MetricsLimits.MAX_NODE_BYTES.toInt() + 1))
        val failure = assertIs<Outcome.Failure>(metrics().nodes()).failure
        assertEquals(KubeFailure.Unexpected("The response is larger than the app accepts"), failure)
    }

    @Test
    fun aDenialNamesTheMetricsPermissionAndA503IsTheServers() = runTest {
        val port = metrics()
        client.failNext(Verb.GET_RAW, KubeException.Api(KubeStatus(code = 403, status = "Failure", reason = "Forbidden", message = "no")))
        val denied = assertIs<KubeFailure.Forbidden>(assertIs<Outcome.Failure>(port.pods("shop")).failure)
        assertEquals("list", denied.query.verb)
        assertEquals("pods.metrics.k8s.io", denied.query.target)
        assertEquals("shop", denied.namespace)
        client.failNext(
            Verb.GET_RAW,
            KubeException.Api(KubeStatus(code = 503, status = "Failure", reason = "ServiceUnavailable", message = "unavailable")),
        )
        assertEquals(KubeFailure.Server(503, "unavailable"), assertIs<Outcome.Failure>(port.nodes()).failure)
    }

    @Test
    fun a405NamesTheReadTheServerDoesNotOffer() = runTest {
        val port = metrics()
        client.failNext(
            Verb.GET_RAW,
            KubeException.Api(KubeStatus(code = 405, status = "Failure", reason = "MethodNotAllowed", message = "no list")),
        )
        assertEquals(
            KubeFailure.NotAllowed("list", "nodes.metrics.k8s.io", "no list"),
            assertIs<Outcome.Failure>(port.nodes()).failure,
        )
    }

    @Test
    fun theApiServiceIsOneGetOfItsName() = runTest {
        answer("/apis/apiregistration.k8s.io/v1/apiservices/v1beta1.metrics.k8s.io", """{"kind":"APIService"}""")
        assertIs<Outcome.Success<*>>(metrics().apiService())
    }
}
