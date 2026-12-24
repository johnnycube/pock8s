package io.github.johnnycube.pock8s.domain.usecase.prometheus

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ChartPoint
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakePrometheus
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusDecoder
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusPort
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusSettingsStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

private val cluster = Fixtures.cluster().id
private val start = Instant.parse("2026-12-23T10:00:30Z")
private val source = PrometheusSource("monitoring", "prometheus", "web")
private val pod = UsageTarget.Pod("shop", "api-1")

/**
 * The Prometheus charts (M7-4): nothing read while off, detection by labels only, the user's choice, the permission asked
 * first, the built-in queries over a fixed range, and the states of the proxy and of each chart.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObservePrometheusTest {
    private val sessions = FakeClusterSessions()
    private val session = sessions.session(cluster)
    private val prometheus: FakePrometheusPort = session.prometheus
    private val settings = FakePrometheusSettingsStore()
    private val decoder = FakePrometheusDecoder()

    private fun TestScope.observe(): ObservePrometheus {
        val clock = object : Clock {
            override fun now(): Instant = start + testScheduler.currentTime.milliseconds
        }
        session.access.decide = { _, _ -> true }
        return ObservePrometheus(sessions, settings, decoder, clock)
    }

    private suspend fun on(chosen: PrometheusSource? = source) = settings.save(cluster, PrometheusSetting(true, chosen))

    @Test
    fun offReadsNothingNotEvenTheServices() = runTest {
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Off, awaitItem())
            expectNoEvents()
        }
        assertEquals(emptyList(), prometheus.calls)
        assertTrue(sessions.opened.isEmpty(), "no session is opened for a cluster with the charts off")
    }

    @Test
    fun aPodsChartsAreReadOverTheFixedRangeAndAgainEveryInterval() = runTest {
        on()
        prometheus.answer = { promql ->
            when {
                "container_cpu_usage_seconds_total" in promql -> PrometheusAnswer.Body(FakePrometheus.series(1_000L to 0.25, 1_060L to 0.5))
                else -> PrometheusAnswer.Body(FakePrometheus.series(1_000L to 1048576.0))
            }
        }
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            val ready = assertIs<PrometheusState.Ready>(awaitItem())
            assertEquals(source, ready.source)
            assertEquals(listOf(PrometheusMeasure.CPU, PrometheusMeasure.MEMORY), ready.charts.map { it.measure })
            val cpu = assertIs<ChartState.Values>(ready.charts[0].state)
            assertEquals(
                listOf(ChartPoint(Instant.fromEpochSeconds(1_000), 250_000_000), ChartPoint(Instant.fromEpochSeconds(1_060), 500_000_000)),
                cpu.points,
            )
            assertEquals(1048576, assertIs<ChartState.Values>(ready.charts[1].state).points.single().value)
            assertIs<PrometheusState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        val first = prometheus.parameters.first().toMap()
        val end = start.epochSeconds - start.epochSeconds % 60
        assertEquals(end.toString(), first["end"])
        assertEquals((end - 3600).toString(), first["start"])
        assertEquals("60", first["step"])
        assertTrue(prometheus.calls.all { it.startsWith("query ${PrometheusLimits.RANGE_PATH} monitoring/prometheus:web ") })
        assertTrue(
            prometheus.calls.first().endsWith(
                """sum(rate(container_cpu_usage_seconds_total{namespace="shop",pod="api-1",container!="",container!="POD"}[5m]))""",
            ),
        )
        val reads = prometheus.calls.size
        testScheduler.advanceTimeBy(PrometheusLimits.REFRESH_INTERVAL * 3)
        assertEquals(reads, prometheus.calls.size, "nothing is read once nobody collects")
    }

    @Test
    fun aWorkloadAddsItsRestartsAsAnInstantQuery() = runTest {
        on()
        prometheus.answer = { promql ->
            if ("restarts" in
                promql
            ) {
                PrometheusAnswer.Body(FakePrometheus.series(2_000L to 3.0))
            } else {
                PrometheusAnswer.Body(FakePrometheus.empty)
            }
        }
        val web = UsageTarget.Workload(ObjectRef(GroupKind.DEPLOYMENT, "shop", "web"), "app=web")
        observe()(cluster, web).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            val ready = assertIs<PrometheusState.Ready>(awaitItem())
            assertEquals(ChartState.Empty, ready.charts[0].state)
            assertEquals(ChartState.Empty, ready.charts[1].state)
            assertEquals(PrometheusMeasure.RESTARTS, ready.charts[2].measure)
            assertEquals(3, assertIs<ChartState.Values>(ready.charts[2].state).points.single().value)
            cancelAndIgnoreRemainingEvents()
        }
        val restarts = prometheus.calls.single { "restarts" in it }
        assertTrue(restarts.startsWith("query ${PrometheusLimits.QUERY_PATH} "), restarts)
        assertTrue("""pod=~"web-[a-z0-9]{1,10}-[a-z0-9]{5}"""" in restarts, restarts)
        assertEquals(setOf("query", "time"), prometheus.parameters.last().map { it.first }.toSet())
    }

    /**
     * A Service's labels are anyone's who may create a Service, and each query names what the user opens: the only Service
     * found is offered to choose like several, and gets no query before the user chose it.
     */
    @Test
    fun withoutAChoiceTheOnlyServiceFoundIsOfferedAndNotQueried() = runTest {
        on(chosen = null)
        prometheus.services["operated-prometheus=true"] =
            Outcome.Success(listOf(FakePrometheus.service("monitoring", "prometheus-operated", "web" to 9090, "reloader-web" to 8080)))
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertEquals(PrometheusState.Choose(listOf(PrometheusSource("monitoring", "prometheus-operated", "web"))), awaitItem())
            expectNoEvents()
            settings.save(cluster, PrometheusSetting(true, PrometheusSource("monitoring", "prometheus-operated", "web")))
            assertEquals(PrometheusState.Loading, awaitItem())
            assertEquals(PrometheusSource("monitoring", "prometheus-operated", "web"), assertIs<PrometheusState.Ready>(awaitItem()).source)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(PrometheusLimits.SELECTORS.map { "services $it" }, prometheus.calls.filter { it.startsWith("services") }.distinct())
        assertTrue(prometheus.calls.filter { it.startsWith("query") }.all { " monitoring/prometheus-operated:web " in it })
    }

    /** kube-prometheus-stack's own Service and the operator's governing one are the same Prometheus: one is offered. */
    @Test
    fun kubePrometheusStacksTwoServicesAreOfferedAsOne() = runTest {
        on(chosen = null)
        prometheus.services["operated-prometheus=true"] = Outcome.Success(
            listOf(
                FakePrometheus.service("monitoring", "prometheus-operated", "web" to 9090),
                // Another namespace's operator Prometheus without the stack's Service stays a candidate.
                FakePrometheus.service("team", "prometheus-operated", "web" to 9090),
            ),
        )
        prometheus.services["app=kube-prometheus-stack-prometheus"] =
            Outcome.Success(listOf(FakePrometheus.service("monitoring", "kps-kube-prometheus-stack-prometheus", "http-web" to 9090)))
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertEquals(
                PrometheusState.Choose(
                    listOf(
                        PrometheusSource("monitoring", "kps-kube-prometheus-stack-prometheus", "http-web"),
                        PrometheusSource("team", "prometheus-operated", "web"),
                    ),
                ),
                awaitItem(),
            )
            expectNoEvents()
        }
    }

    @Test
    fun severalServicesAreOfferedAndNoneIsQueried() = runTest {
        on(chosen = null)
        prometheus.services["app.kubernetes.io/name=prometheus"] = Outcome.Success(
            listOf(
                FakePrometheus.service("b", "prometheus-server", "http" to 80),
                FakePrometheus.service("a", "prom", null to 9090),
                // No port the detection knows and more than one: not a candidate.
                FakePrometheus.service("c", "prom-other", "metrics" to 8080, "grpc" to 10901),
            ),
        )
        prometheus.services["operated-prometheus=true"] = Outcome.Success(listOf(FakePrometheus.service("a", "prom", null to 9090)))
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertEquals(
                PrometheusState.Choose(listOf(PrometheusSource("a", "prom", "9090"), PrometheusSource("b", "prometheus-server", "http"))),
                awaitItem(),
            )
            expectNoEvents()
        }
        assertTrue(prometheus.calls.none { it.startsWith("query") })
    }

    @Test
    fun noServiceWithTheLabelsIsNotFound() = runTest {
        on(chosen = null)
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertEquals(PrometheusState.NotFound, awaitItem())
            expectNoEvents()
        }
    }

    @Test
    fun aKnownDenialOfTheProxyIsForbiddenBeforeAnyQuery() = runTest {
        on()
        val observe = observe()
        // A complete rules review of the namespace that grants reading pods and nothing of services/proxy.
        session.access.rules["monitoring"] = AccessRules(listOf(ResourceRule(setOf("get"), setOf(""), setOf("pods"))))
        observe(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            val failure = assertIs<PrometheusState.Forbidden>(awaitItem()).failure
            assertEquals("services/proxy", failure.query.target)
            assertEquals("get", failure.query.verb)
            assertEquals("prometheus:web", failure.query.name)
            assertEquals("monitoring", failure.namespace)
            expectNoEvents()
        }
        assertEquals(emptyList(), prometheus.calls)
    }

    @Test
    fun aRuleForTheServiceAndPortAllowsTheProxyAndOneForTheServiceAloneDoesNot() = runTest {
        on()
        prometheus.answer = { PrometheusAnswer.Body(FakePrometheus.series(1_000L to 1.0)) }
        // As the API server authorizes the proxy path: by `prometheus:web`, so a rule naming `prometheus` alone is refused.
        session.access.rules["monitoring"] = AccessRules(
            listOf(ResourceRule(setOf("get"), setOf(""), setOf("services/proxy"), setOf("prometheus:web"))),
        )
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertIs<PrometheusState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        session.access.rules["monitoring"] = AccessRules(
            listOf(ResourceRule(setOf("get"), setOf(""), setOf("services/proxy"), setOf("prometheus"))),
        )
        session.accessCache.invalidate("monitoring")
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertIs<PrometheusState.Forbidden>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun a403OfTheProxyEndsTheReads() = runTest {
        on()
        prometheus.answer = {
            PrometheusAnswer.Failed(KubeFailure.Forbidden(ObservePrometheus.proxyQuery(source), "monitoring"))
        }
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertIs<PrometheusState.Forbidden>(awaitItem())
            expectNoEvents()
        }
        assertEquals(1, prometheus.calls.size)
    }

    @Test
    fun aDeniedListOfServicesIsForbidden() = runTest {
        on(chosen = null)
        val observe = observe()
        session.access.decide = { _, query -> query.resource != "services" }
        observe(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertEquals("services", assertIs<PrometheusState.Forbidden>(awaitItem()).failure.query.target)
            expectNoEvents()
        }
    }

    @Test
    fun aProxyThatCannotReachPrometheusIsUnreachableAndTheReadsGoOn() = runTest {
        on()
        prometheus.answer = { PrometheusAnswer.NotReached(ProxyProblem.NO_ENDPOINTS) }
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertEquals(PrometheusState.Unreachable(source, ProxyProblem.NO_ENDPOINTS), awaitItem())
            prometheus.answer = { PrometheusAnswer.Body(FakePrometheus.series(1_000L to 1.0)) }
            assertIs<PrometheusState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** As for usage: the client key, the credential and the Keystore are told as themselves, never as an unreachable Prometheus. */
    @Test
    fun aFailureOfTheCredentialIsToldAsItselfAndTheReadsGoOn() = runTest {
        on()
        val observe = observe()
        val failures =
            listOf(KubeFailure.ClientKeyNeedsAuthentication, KubeFailure.CredentialMissing, KubeFailure.KeystoreUnavailable)
        for (failure in failures) {
            prometheus.answer = { PrometheusAnswer.Failed(failure) }
            observe(cluster, pod).test {
                assertEquals(PrometheusState.Loading, awaitItem())
                assertEquals(PrometheusState.Failed(failure), awaitItem())
                prometheus.answer = { PrometheusAnswer.Body(FakePrometheus.series(1_000L to 1.0)) }
                assertIs<PrometheusState.Ready>(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    /** The detection asks once; the renewal after "Confirm it is you" or a credential added again asks anew. */
    @Test
    fun theDetectionRunsAgainOnceTheCredentialIsResolved() = runTest {
        on(chosen = null)
        val first = PrometheusLimits.SELECTORS.first()
        prometheus.services[first] = Outcome.Failure(KubeFailure.ClientKeyNeedsAuthentication)
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertEquals(PrometheusState.Failed(KubeFailure.ClientKeyNeedsAuthentication), awaitItem())
            sessions.scriptNew = { renewed ->
                renewed.access.decide = { _, _ -> true }
                val found = FakePrometheus.service("monitoring", "prometheus", "web" to 9090)
                renewed.prometheus.services[first] = Outcome.Success(listOf(found))
            }
            sessions.renew(listOf(cluster), resolved = true)
            assertEquals(PrometheusState.Choose(listOf(source)), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun eachChartHasItsOwnQueryErrorRefusalOrSkippedValues() = runTest {
        on()
        prometheus.answer = { promql ->
            when {
                "cpu" in promql -> PrometheusAnswer.Body(FakePrometheus.error("bad_data"))
                else -> PrometheusAnswer.Rejected(503)
            }
        }
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            val ready = assertIs<PrometheusState.Ready>(awaitItem())
            assertEquals(ChartState.QueryError(errorType = "bad_data"), ready.charts[0].state)
            assertEquals(ChartState.QueryError(code = 503), ready.charts[1].state)
            prometheus.answer = { promql ->
                when {
                    "cpu" in promql -> PrometheusAnswer.Body(FakePrometheus.refused(PrometheusRefusal.TOO_MANY))
                    // NaN and a negative working set are no value: skipped and counted, never zero.
                    else -> PrometheusAnswer.Body(FakePrometheus.series(1L to Double.NaN, 2L to -5.0, 3L to 7.0))
                }
            }
            val next = assertIs<PrometheusState.Ready>(awaitItem())
            assertEquals(ChartState.Unreadable(PrometheusRefusal.TOO_MANY), next.charts[0].state)
            assertEquals(ChartState.Values(listOf(ChartPoint(Instant.fromEpochSeconds(3), 7)), skipped = 2), next.charts[1].state)
            // An answer too large to read is that chart's alone: the other chart of the round stays.
            prometheus.answer = { promql ->
                when {
                    "cpu" in promql -> PrometheusAnswer.Refused(PrometheusRefusal.TOO_LARGE)
                    else -> PrometheusAnswer.Body(FakePrometheus.series(3L to 7.0))
                }
            }
            val third = assertIs<PrometheusState.Ready>(awaitItem())
            assertEquals(ChartState.Unreadable(PrometheusRefusal.TOO_LARGE), third.charts[0].state)
            assertIs<ChartState.Values>(third.charts[1].state)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun turningTheChartsOffStopsTheReads() = runTest {
        on()
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertIs<PrometheusState.Ready>(awaitItem())
            settings.save(cluster, PrometheusSetting.Off)
            assertEquals(PrometheusState.Off, awaitItem())
            val reads = prometheus.calls.size
            testScheduler.advanceTimeBy(PrometheusLimits.REFRESH_INTERVAL * 2)
            expectNoEvents()
            assertEquals(reads, prometheus.calls.size)
        }
    }

    @Test
    fun aNameThatMayNotGoIntoAQueryGetsNone() = runTest {
        on()
        observe()(cluster, UsageTarget.Pod("shop", "api\"}) or vector(1")).test {
            // The name alone goes to the screen, not the target with its class and fields.
            assertEquals(PrometheusState.Failed(KubeFailure.InvalidName("api\"}) or vector(1")), awaitItem())
            awaitComplete()
        }
        assertEquals(emptyList(), prometheus.calls)
    }

    @Test
    fun aLockEndsTheReads() = runTest {
        on()
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertIs<PrometheusState.Ready>(awaitItem())
            sessions.disposeAll()
            val reads = prometheus.calls.size
            testScheduler.advanceTimeBy(PrometheusLimits.REFRESH_INTERVAL * 2)
            assertEquals(reads, prometheus.calls.size, "a locked app reads nothing")
            cancelAndIgnoreRemainingEvents()
        }
    }
}
