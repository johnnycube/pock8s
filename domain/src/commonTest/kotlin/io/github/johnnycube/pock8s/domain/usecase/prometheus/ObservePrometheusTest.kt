package io.github.johnnycube.pock8s.domain.usecase.prometheus

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ChartPoint
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NoAnswerReason
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakePrometheus
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusDecoder
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val cluster = Fixtures.cluster().id
private val start = Instant.parse("2026-12-23T10:00:30Z")
private val endpoint = PrometheusEndpoint("monitoring", "prometheus", "web")
private val pod = UsageTarget.Pod("shop", "api-1")

/**
 * The Prometheus charts of one object: nothing read while off, the warnings and when they are hidden, the built-in queries
 * over a fixed range, and the state of each chart.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObservePrometheusTest {
    private val sessions = FakeClusterSessions()
    private val session = sessions.session(cluster)
    private val prometheus: FakePrometheusPort = session.prometheus.also { it.latency = 1.milliseconds }
    private val settings = FakeClusterSettingsStore()
    private val decoder = FakePrometheusDecoder()
    private lateinit var detections: PrometheusDetections

    private fun TestScope.observe(): ObservePrometheus {
        val clock = object : Clock {
            override fun now(): Instant = start + testScheduler.currentTime.milliseconds
        }
        session.access.decide = { _, _ -> true }
        val detections = PrometheusDetections(sessions, settings, FakeClusterRepository(), decoder, clock, backgroundScope)
        this@ObservePrometheusTest.detections = detections
        return ObservePrometheus(sessions, settings, detections, decoder, clock)
    }

    /** The charts read from the endpoint the user entered; the detection's own tests hold how Automatic finds one. */
    private fun on() = settings.setPrometheus(cluster, PrometheusSetting(PrometheusMode.CUSTOM, endpoint))

    private fun automatic(vararg found: DetectedService, dismissed: PrometheusWarning? = null) {
        settings.setPrometheus(cluster, PrometheusSetting(dismissed = dismissed))
        prometheus.services[PrometheusLimits.NAME_SELECTOR] = Outcome.Success(found.toList())
    }

    private val queries get() = prometheus.calls.filter { it.startsWith("query") }

    @Test
    fun offOrASettingThatCannotBeReadShowsNothingAndOpensNoSession() = runTest {
        val observe = observe()
        val nothing = listOf(PrometheusMode.OFF, PrometheusMode.UNREADABLE)
        for (mode in nothing) {
            settings.setPrometheus(cluster, PrometheusSetting(mode, endpoint))
            observe(cluster, pod).test {
                assertEquals(PrometheusState.Hidden, awaitItem())
                expectNoEvents()
            }
        }
        settings.damage(cluster)
        observe(cluster, pod).test {
            assertEquals(PrometheusState.Hidden, awaitItem())
            expectNoEvents()
        }
        assertEquals(emptyList(), prometheus.calls)
        assertTrue(sessions.opened.isEmpty(), "no session is opened for a cluster with the charts off")
    }

    @Test
    fun theOnlyPrometheusFoundShowsChartsWithoutAChoice() = runTest {
        automatic(FakePrometheus.service("monitoring", "prometheus", "web" to 9090))
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            val ready = assertIs<PrometheusState.Ready>(awaitItem())
            assertEquals(endpoint, ready.endpoint)
            assertEquals(FoundBy.PROMETHEUS_NAME, ready.how)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** What was put away is this cause: the same warning is hidden, without a trace of the search, and the search goes on. */
    @Test
    fun aWarningPutAwayIsHiddenAndChartsStillAppear() = runTest {
        automatic(dismissed = PrometheusWarning.NOT_INSTALLED)
        val observe = observe()
        observe(cluster, pod).test {
            assertEquals(PrometheusState.Hidden, awaitItem())
            testScheduler.advanceTimeBy(1.seconds)
            expectNoEvents()
            assertEquals(3, prometheus.calls.size)
            settings.setPrometheus(cluster, PrometheusSetting())
            assertEquals(PrometheusState.Warning(PrometheusDetection.NotInstalled, dismissible = true), awaitItem())
            settings.setPrometheus(cluster, PrometheusSetting(dismissed = PrometheusWarning.NOT_INSTALLED))
            assertEquals(PrometheusState.Hidden, awaitItem())
            assertEquals(3, prometheus.calls.size, "putting a warning away asks nothing")
            automatic(FakePrometheus.service("monitoring", "prometheus", "web" to 9090), dismissed = PrometheusWarning.NOT_INSTALLED)
            DetectPrometheus(sessions, settings, detections)(cluster)
            assertIs<PrometheusState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aWarningWithAnotherCauseThanTheOnePutAwayIsShown() = runTest {
        val found = FakePrometheus.service("monitoring", "prometheus", "web" to 9090)
        automatic(found, dismissed = PrometheusWarning.NOT_INSTALLED)
        prometheus.probe = { PrometheusAnswer.NotReached(ProxyProblem.NO_ENDPOINTS) }
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Hidden, awaitItem())
            val warning = assertIs<PrometheusState.Warning>(awaitItem())
            assertIs<PrometheusDetection.NoAnswer>(warning.detection)
            assertTrue(warning.dismissible, "one that does not answer can be put away like the others")
            cancelAndIgnoreRemainingEvents()
        }
        prometheus.probe = { PrometheusAnswer.Failed(KubeFailure.Forbidden(PrometheusDetections.proxyQuery(it), it.namespace)) }
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Hidden, awaitItem())
            assertIs<PrometheusDetection.NotAllowed>(assertIs<PrometheusState.Warning>(awaitItem()).detection)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Put away like the other causes in Automatic, and still asked, so it shows its charts when it answers. */
    @Test
    fun aPrometheusThatDoesNotAnswerCanBePutAwayAndIsStillAsked() = runTest {
        automatic(FakePrometheus.service("monitoring", "prometheus", "web" to 9090), dismissed = PrometheusWarning.NO_ANSWER)
        prometheus.probe = { PrometheusAnswer.Rejected(401) }
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Hidden, awaitItem())
            testScheduler.advanceTimeBy(9.minutes)
            expectNoEvents()
            assertEquals(1, prometheus.calls.count { it.startsWith("probe") }, "a refused sign-in is not asked again each minute")
            prometheus.probe = { PrometheusAnswer.Body(FakePrometheus.one) }
            assertIs<PrometheusState.Ready>(awaitItem())
            prometheus.answer = { PrometheusAnswer.NotReached(ProxyProblem.NO_ENDPOINTS) }
            assertFalse(assertIs<PrometheusState.Warning>(awaitItem()).dismissible, "after charts it is news")
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Charts were there and are gone: that is news in this session, even where the user put the same warning away before. */
    @Test
    fun afterChartsNoWarningIsHidden() = runTest {
        automatic(FakePrometheus.service("monitoring", "prometheus", "web" to 9090), dismissed = PrometheusWarning.NOT_INSTALLED)
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Hidden, awaitItem())
            assertIs<PrometheusState.Ready>(awaitItem())
            automatic(dismissed = PrometheusWarning.NOT_INSTALLED)
            prometheus.answer = { PrometheusAnswer.NotReached(ProxyProblem.SERVICE_NOT_FOUND) }
            prometheus.probe = { PrometheusAnswer.NotReached(ProxyProblem.SERVICE_NOT_FOUND) }
            var shown = awaitItem()
            while (assertIs<PrometheusState.Warning>(shown).detection is PrometheusDetection.NoAnswer) shown = awaitItem()
            assertEquals(PrometheusState.Warning(PrometheusDetection.NotInstalled, dismissible = false), shown)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(6, prometheus.calls.count { it.startsWith("services") }, "looked for once more after five minutes")
    }

    @Test
    fun aCustomEndpointThatDoesNotAnswerIsAlwaysSaidAndAskedAgain() = runTest {
        settings.setPrometheus(cluster, PrometheusSetting(PrometheusMode.CUSTOM, endpoint, PrometheusWarning.NOT_ALLOWED))
        prometheus.probe = { PrometheusAnswer.Rejected(404) }
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Hidden, awaitItem())
            val detection = PrometheusDetection.NoAnswer(endpoint, FoundBy.CUSTOM, NoAnswerReason.Rejected(404))
            assertEquals(PrometheusState.Warning(detection, dismissible = false), awaitItem())
            prometheus.probe = { PrometheusAnswer.Body(FakePrometheus.one) }
            assertIs<PrometheusState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(prometheus.calls.none { it.startsWith("services") })
    }

    @Test
    fun aPrometheusThatStopsAnsweringIsSaidAndItsChartsComeBack() = runTest {
        on()
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertIs<PrometheusState.Ready>(awaitItem())
            prometheus.answer = { PrometheusAnswer.NotReached(ProxyProblem.NO_ENDPOINTS) }
            val detection = PrometheusDetection.NoAnswer(endpoint, FoundBy.CUSTOM, NoAnswerReason.Proxy(ProxyProblem.NO_ENDPOINTS))
            assertEquals(PrometheusState.Warning(detection, dismissible = false), awaitItem())
            val done = DetectionStatus.Done(detection, afterCharts = true)
            assertEquals(done, detections.status(cluster).first(), "the settings say the same")
            prometheus.answer = { PrometheusAnswer.Body(FakePrometheus.series(1_000L to 1.0)) }
            assertIs<PrometheusState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun a403OfAQueryEndsTheReads() = runTest {
        on()
        prometheus.answer = {
            PrometheusAnswer.Failed(KubeFailure.Forbidden(PrometheusDetections.proxyQuery(endpoint), "monitoring"))
        }
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertIs<PrometheusDetection.NotAllowed>(assertIs<PrometheusState.Warning>(awaitItem()).detection)
            expectNoEvents()
        }
        assertEquals(1, queries.size)
    }

    /** The detection asks once; the renewal after "Confirm it is you" or a credential added again asks anew. */
    @Test
    fun theDetectionRunsAgainOnceTheCredentialIsResolved() = runTest {
        automatic()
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
            assertEquals(endpoint, assertIs<PrometheusState.Ready>(awaitItem()).endpoint)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun turningTheChartsOffStopsTheReads() = runTest {
        on()
        observe()(cluster, pod).test {
            assertEquals(PrometheusState.Loading, awaitItem())
            assertIs<PrometheusState.Ready>(awaitItem())
            ChangePrometheusMode(settings, detections)(cluster, PrometheusMode.OFF)
            assertEquals(PrometheusState.Hidden, awaitItem())
            val reads = prometheus.calls.size
            testScheduler.advanceTimeBy(PrometheusLimits.REFRESH_INTERVAL * 2)
            expectNoEvents()
            assertEquals(reads, prometheus.calls.size)
        }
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
            assertEquals(endpoint, ready.endpoint)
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
        assertTrue(queries.all { it.startsWith("query ${PrometheusLimits.RANGE_PATH} monitoring/prometheus:web ") })
        assertTrue(
            queries.first().endsWith(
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
            assertIs<PrometheusDetection.NotAllowed>(assertIs<PrometheusState.Warning>(awaitItem()).detection)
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
