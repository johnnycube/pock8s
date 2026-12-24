package io.github.johnnycube.pock8s.domain.usecase.prometheus

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NoAnswerReason
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusDenial
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusPayload
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.ServicePortInfo
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakePrometheus
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusDecoder
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val STACK = PrometheusLimits.STACK_SELECTOR
private val GOVERNING = PrometheusLimits.GOVERNING_SELECTOR
private val NAME = PrometheusLimits.NAME_SELECTOR
private const val APP = "app.kubernetes.io/name"

/** Which Services are looked for, which one is asked, how often, and that nothing is sent once the user said no. */
@OptIn(ExperimentalCoroutinesApi::class)
class PrometheusDetectionTest {
    private val config: ClusterConfig = Fixtures.cluster()
    private val cluster: ClusterId = config.id
    private val time = TestTime()
    private val sessions = FakeClusterSessions(time)
    private val session = sessions.session(cluster).also { it.access.decide = { _, _ -> true } }
    private val port = session.prometheus
    private val store = FakeClusterSettingsStore()
    private val clusters = FakeClusterRepository(listOf(config.copy(defaultNamespace = "team")))
    private val endpoint = PrometheusEndpoint("monitoring", "prometheus", "web")

    private fun TestScope.detections() = PrometheusDetections(sessions, store, clusters, FakePrometheusDecoder(), time, backgroundScope)

    private fun PrometheusDetections.detect() = DetectPrometheus(sessions, store, this)

    private suspend fun PrometheusDetections.now(): PrometheusDetection? {
        val opened = assertIs<Outcome.Success<ClusterSession>>(sessions.open(cluster))
        return look(opened.value, PrometheusChoice.of(store.prometheus(cluster)))
    }

    private fun services(selector: String, vararg found: DetectedService) {
        port.services[selector] = Outcome.Success(found.toList())
    }

    private fun prometheus(namespace: String = "monitoring", name: String = "prometheus") =
        FakePrometheus.service(namespace, name, "web" to 9090)

    /** The operator's shared Service, in front of every pod that is a Prometheus, and one in front of [instance] alone. */
    private val shared = prometheus(name = "prometheus-operated").copy(selector = mapOf(APP to "prometheus"))

    private fun DetectedService.of(instance: String) = copy(selector = mapOf(APP to "prometheus", "instance" to instance))

    // Off, and a change while a detection runs

    @Test
    fun turnedOffDuringADetectionNothingMoreIsSent() = runTest {
        services(STACK, prometheus())
        val gate = CompletableDeferred<Unit>().also { port.gate = it }
        val detections = detections()
        val running = async { detections.detect()(cluster) }
        runCurrent()
        assertEquals(listOf("services $STACK"), port.calls)
        assertEquals(DetectionStatus.Looking, detections.status(cluster).first())
        ChangePrometheusMode(store, detections)(cluster, PrometheusMode.OFF)
        gate.complete(Unit)
        assertEquals(Outcome.Success(null), running.await())
        assertEquals(listOf("services $STACK"), port.calls)
        assertEquals(DetectionStatus.NotLooked, detections.status(cluster).first())
        assertEquals(0, detections.size)
    }

    @Test
    fun offAndASettingThatCannotBeReadSendNothingWhateverTheScreenAsks() = runTest {
        val detections = detections()
        for (mode in listOf(PrometheusMode.OFF, PrometheusMode.UNREADABLE)) {
            store.setPrometheus(cluster, PrometheusSetting(mode, endpoint))
            assertEquals(Outcome.Success(null), detections.detect()(cluster))
        }
        store.damage(cluster)
        assertEquals(Outcome.Success(null), detections.detect()(cluster))
        assertEquals(emptyList(), port.calls)
        assertTrue(sessions.opened.isEmpty())
    }

    @Test
    fun aChangedSettingDropsWhatWasFound() = runTest {
        services(STACK, prometheus())
        val detections = detections()
        assertIs<PrometheusDetection.Found>(detections.now())
        val change = ChangePrometheusMode(store, detections)
        change(cluster, PrometheusMode.OFF)
        change(cluster, PrometheusMode.AUTOMATIC)
        assertEquals(DetectionStatus.NotLooked, detections.status(cluster).first())
        val before = port.calls.size
        assertIs<PrometheusDetection.Found>(detections.now())
        assertEquals(before + 4, port.calls.size)
    }

    // What is asked

    @Test
    fun oneCandidateTakesThreeListsAndOneProbe() = runTest {
        services(NAME, prometheus())
        assertEquals(PrometheusDetection.Found(endpoint, FoundBy.PROMETHEUS_NAME), detections().now())
        assertEquals(listOf("services $STACK", "services $GOVERNING", "services $NAME", "probe monitoring/prometheus:web"), port.calls)
    }

    @Test
    fun customProbesTheEndpointAndListsNothing() = runTest {
        val custom = PrometheusEndpoint("vm", "vmselect-main", "8481", "/select/0/prometheus")
        store.setPrometheus(cluster, PrometheusSetting(PrometheusMode.CUSTOM, custom))
        assertEquals(PrometheusDetection.Found(custom, FoundBy.CUSTOM), detections().now())
        assertEquals(listOf("probe vm/vmselect-main:8481/select/0/prometheus"), port.calls)
    }

    @Test
    fun customWithoutAnEndpointIsNotSetUpAndSendsNothing() = runTest {
        store.setPrometheus(cluster, PrometheusSetting(PrometheusMode.CUSTOM))
        assertEquals(PrometheusDetection.NotSetUp, detections().now())
        assertEquals(emptyList(), port.calls)
    }

    @Test
    fun severalAreOfferedAndNoneIsProbed() = runTest {
        services(NAME, prometheus("b"), prometheus("a"))
        val several = assertIs<PrometheusDetection.Ambiguous>(detections().now())
        assertEquals(listOf("a", "b"), several.candidates.map { it.endpoint.namespace })
        assertFalse(several.more)
        assertTrue(port.calls.none { it.startsWith("probe") || it.startsWith("query") })
    }

    @Test
    fun moreThanTwentyAreCutAndSaidToBeMore() = runTest {
        services(NAME, *Array(21) { prometheus("team-$it") })
        val several = assertIs<PrometheusDetection.Ambiguous>(detections().now())
        assertEquals(PrometheusLimits.MAX_CANDIDATES, several.candidates.size)
        assertTrue(several.more)
    }

    @Test
    fun theOperatorsSharedServiceAndAHeadlessOneAreTheSamePrometheus() = runTest {
        services(STACK, FakePrometheus.service("monitoring", "kps-prometheus", "http-web" to 9090).of("kps"))
        services(GOVERNING, shared)
        assertEquals("kps-prometheus", assertIs<PrometheusDetection.Found>(detections().now()).endpoint.service)
        // kube-prometheus has no label of the stack: its own Service carries the name label.
        port.services.clear()
        services(GOVERNING, shared)
        services(NAME, prometheus(name = "prometheus-k8s").of("k8s"))
        assertEquals("prometheus-k8s", assertIs<PrometheusDetection.Found>(detections().now()).endpoint.service)
        port.services.clear()
        services(NAME, prometheus(name = "prometheus-server"), prometheus(name = "prometheus-server-headless"))
        assertEquals("prometheus-server", assertIs<PrometheusDetection.Found>(detections().now()).endpoint.service)
        // Alone it is the candidate, and in another namespace, or beside a VictoriaMetrics, it is another server.
        port.services.clear()
        services(GOVERNING, shared)
        assertEquals(FoundBy.PROMETHEUS_OPERATOR, assertIs<PrometheusDetection.Found>(detections().now()).how)
        services(NAME, FakePrometheus.service("monitoring", "vmsingle-main", "http" to 8428).copy(vmSingle = true))
        assertIs<PrometheusDetection.Ambiguous>(detections().now())
    }

    /** The chart's own Prometheus and one the operator runs are two, though they share a namespace: neither is read unasked. */
    @Test
    fun theOperatorsSharedServiceBesideAnotherInstallIsAnotherPrometheus() = runTest {
        services(GOVERNING, shared)
        services(NAME, prometheus(name = "prometheus-server").of("server"))
        val several = assertIs<PrometheusDetection.Ambiguous>(detections().now())
        assertEquals(listOf("prometheus-operated", "prometheus-server"), several.candidates.map { it.endpoint.service })
        assertTrue(port.calls.none { it.startsWith("probe") })
    }

    /** The stack's own name proves nothing when the two Services select other pods: they are two Prometheus, or not known to be one. */
    @Test
    fun theOperatorsSharedServiceIsLeftOutOnlyWhereItSelectsThePodsOfTheOther() = runTest {
        services(GOVERNING, shared)
        for (selector in listOf(mapOf(APP to "other", "instance" to "kps"), mapOf("instance" to "kps"), emptyMap())) {
            services(STACK, prometheus(name = "kps-prometheus").copy(selector = selector))
            val several = assertIs<PrometheusDetection.Ambiguous>(detections().now(), "$selector")
            assertEquals(listOf("kps-prometheus", "prometheus-operated"), several.candidates.map { it.endpoint.service })
        }
        services(GOVERNING, shared.copy(selector = emptyMap()))
        services(STACK, prometheus(name = "kps-prometheus").of("kps"))
        assertIs<PrometheusDetection.Ambiguous>(detections().now(), "a selector that is not known proves nothing")
    }

    @Test
    fun aServiceThatSelectsNoPodsIsNoCandidate() = runTest {
        // An ExternalName Service, or one whose endpoints are written by hand, points where its author says.
        services(NAME, prometheus().copy(selectsPods = false))
        assertEquals(PrometheusDetection.NotInstalled, detections().now())
        assertTrue(port.calls.none { it.startsWith("probe") })
    }

    @Test
    fun theWebPortByItsNameThenItsNumberThenTheOnlyPort() {
        fun of(name: String, vararg ports: ServicePortInfo) =
            PrometheusDetections.candidateOf(DetectedService("m", name, ports.toList()), NAME)?.endpoint?.port
        assertEquals("web", of("p", ServicePortInfo("reloader-web", 8080), ServicePortInfo("web", 9090)))
        assertEquals("http-web", of("p", ServicePortInfo("http", 80), ServicePortInfo("http-web", 9090)))
        assertEquals("9090", of("p", ServicePortInfo(null, 9090), ServicePortInfo("grpc", 10901)))
        val vm = DetectedService("m", "metrics", listOf(ServicePortInfo(null, 9090), ServicePortInfo(null, 8429)), vmSingle = true)
        val found = PrometheusDetections.candidateOf(vm, NAME)
        assertEquals("8429", found?.endpoint?.port)
        assertEquals(FoundBy.VM_SINGLE, found?.how, "by its label, whatever its name")
        assertEquals("metrics", of("p", ServicePortInfo("metrics", 8080)))
        assertNull(of("p", ServicePortInfo("a", 1), ServicePortInfo("b", 2)))
        assertNull(of("p"))
        assertNull(of("Not a name", ServicePortInfo("web", 9090)))
    }

    // Permissions

    @Test
    fun aKnownDenialOfTheListSendsNoRequest() = runTest {
        session.access.decide = { _, query -> query.resource != "services" }
        val denied = assertIs<PrometheusDetection.NotAllowed>(detections().now()).what
        assertEquals("services", assertIs<PrometheusDenial.ListServices>(denied).failure.query.target)
        assertEquals(emptyList(), port.calls)
    }

    @Test
    fun aKnownDenialOfTheProxySendsNoProbe() = runTest {
        services(NAME, prometheus())
        session.access.rules["monitoring"] = AccessRules(listOf(ResourceRule(setOf("get"), setOf(""), setOf("pods"))))
        val denied = assertIs<PrometheusDenial.Proxy>(assertIs<PrometheusDetection.NotAllowed>(detections().now()).what)
        assertEquals("prometheus:web", denied.failure.query.name)
        assertTrue(port.calls.none { it.startsWith("probe") })
    }

    /** Listing everywhere is denied: the cluster's own namespace is tried where the rules allow it, and no other. */
    @Test
    fun onlyTheClustersOwnNamespaceIsTriedWhenListingEverywhereIsDenied() = runTest {
        session.access.decide = { namespace, _ -> namespace != null }
        session.access.rules["team"] = AccessRules(listOf(ResourceRule(setOf("list"), setOf(""), setOf("services"))))
        assertIs<PrometheusDetection.NotAllowed>(detections().now())
        assertEquals(PrometheusLimits.SELECTORS.map { "services $it in team" }, port.calls)

        port.calls.clear()
        port.namespaced["team" to NAME] = Outcome.Success(listOf(prometheus("team")))
        val list = ResourceRule(setOf("list"), setOf(""), setOf("services"))
        session.access.rules["team"] = AccessRules(listOf(list, ResourceRule(setOf("get"), setOf(""), setOf("services/proxy"))))
        session.accessCache.invalidateAll()
        assertEquals("team", assertIs<PrometheusDetection.Found>(detections().now()).endpoint.namespace)
        assertTrue(port.calls.all { it.startsWith("probe team/") || it.endsWith(" in team") }, port.calls.toString())
    }

    @Test
    fun a403OfTheListIsADenialAndLookingAgainAsksTheServerAnew() = runTest {
        clusters.clusters.value = mapOf(cluster to config.copy(defaultNamespace = null))
        port.services[STACK] = Outcome.Failure(KubeFailure.Forbidden(AccessQuery("list", "", "services"), null))
        val detections = detections()
        assertIs<PrometheusDetection.NotAllowed>(detections.now())
        assertEquals(1, port.calls.size)
        services(STACK, prometheus())
        assertIs<PrometheusDetection.NotAllowed>(detections.now(), "kept for ten minutes")
        assertIs<PrometheusDetection.Found>(assertIs<Outcome.Success<*>>(detections.detect()(cluster)).value)
    }

    // The probe's answers

    @Test
    fun onlyOneSampleOfOneIsAPrometheus() = runTest {
        services(NAME, prometheus())
        fun reason(answer: PrometheusAnswer) = answer to PrometheusDetection.NoAnswer(
            endpoint,
            FoundBy.PROMETHEUS_NAME,
            when (answer) {
                is PrometheusAnswer.NotReached -> NoAnswerReason.Proxy(answer.problem)
                is PrometheusAnswer.Rejected -> NoAnswerReason.Rejected(answer.code)
                else -> NoAnswerReason.NotPrometheus
            },
        )
        fun body(payload: PrometheusPayload) = PrometheusAnswer.Body(payload)
        val answers = listOf(
            reason(body(FakePrometheus.empty)),
            reason(body(FakePrometheus.series(1L to 0.0))),
            reason(body(FakePrometheus.series(1L to 1.0, 2L to 1.0))),
            // A scalar, or no query API at all.
            reason(body(FakePrometheus.refused(PrometheusRefusal.WRONG_TYPE))),
            reason(body(FakePrometheus.refused(PrometheusRefusal.NOT_PROMETHEUS))),
            reason(body(FakePrometheus.error("bad_data"))),
            reason(PrometheusAnswer.Refused(PrometheusRefusal.TOO_LARGE)),
            reason(PrometheusAnswer.NotReached(ProxyProblem.NO_ENDPOINTS)),
            reason(PrometheusAnswer.Rejected(404)),
        )
        for ((answer, expected) in answers) {
            port.probe = { answer }
            assertEquals(expected, detections().now())
        }
    }

    @Test
    fun a403OfTheProxyIsADenialAndAnotherFailureSaysNothing() = runTest {
        services(NAME, prometheus())
        port.probe = { PrometheusAnswer.Failed(KubeFailure.Forbidden(PrometheusDetections.proxyQuery(it), it.namespace)) }
        assertIs<PrometheusDenial.Proxy>(assertIs<PrometheusDetection.NotAllowed>(detections().now()).what)
        port.probe = { PrometheusAnswer.Failed(KubeFailure.Unauthorized) }
        assertEquals(PrometheusDetection.Unknown(KubeFailure.Unauthorized), detections().now())
    }

    // How often

    @Test
    fun twoScreensShareOneDetection() = runTest {
        services(NAME, prometheus())
        val gate = CompletableDeferred<Unit>().also { port.gate = it }
        val detections = detections()
        val both = List(2) { async { detections.now() } }
        runCurrent()
        gate.complete(Unit)
        both.forEach { assertIs<PrometheusDetection.Found>(it.await()) }
        assertEquals(4, port.calls.size)
    }

    @Test
    fun whatIsNotThereIsLookedForAgainAfterTenMinutesOrWhenTheUserAsks() = runTest {
        val detections = detections()
        assertEquals(PrometheusDetection.NotInstalled, detections.now())
        time.advanceBy(10.minutes - 1.seconds)
        assertEquals(PrometheusDetection.NotInstalled, detections.now())
        assertEquals(3, port.calls.size)
        detections.detect()(cluster)
        assertEquals(6, port.calls.size)
        assertEquals(DetectionStatus.Done(PrometheusDetection.NotInstalled), detections.status(cluster).first())
        time.advanceBy(10.minutes)
        services(NAME, prometheus())
        assertIs<PrometheusDetection.Found>(detections.now(), "one installed meanwhile")
        time.advanceBy(100.minutes)
        assertIs<PrometheusDetection.Found>(detections.now())
        assertEquals(10, port.calls.size, "what was found is not looked for again")
    }

    @Test
    fun aDenialAndSeveralAreLookedAtAgainAfterTenMinutes() = runTest {
        clusters.clusters.value = mapOf(cluster to config.copy(defaultNamespace = null))
        port.services[STACK] = Outcome.Failure(KubeFailure.Forbidden(AccessQuery("list", "", "services"), null))
        val detections = detections()
        assertIs<PrometheusDetection.NotAllowed>(detections.now())
        port.services.clear()
        services(NAME, prometheus("a"), prometheus("b"))
        time.advanceBy(10.minutes)
        assertIs<PrometheusDetection.Ambiguous>(detections.now())
        services(NAME, prometheus("a"))
        time.advanceBy(10.minutes)
        assertIs<PrometheusDetection.Found>(detections.now())
    }

    @Test
    fun aPrometheusThatDoesNotAnswerIsProbedAgainWithoutAList() = runTest {
        services(NAME, prometheus())
        port.probe = { PrometheusAnswer.NotReached(ProxyProblem.NO_ENDPOINTS) }
        val detections = detections()
        assertIs<PrometheusDetection.NoAnswer>(detections.now())
        assertIs<PrometheusDetection.NoAnswer>(detections.now())
        assertEquals(4, port.calls.size)
        port.probe = { PrometheusAnswer.Body(FakePrometheus.one) }
        time.advanceBy(PrometheusLimits.RETRY_AFTER)
        assertIs<PrometheusDetection.Found>(detections.now())
        assertEquals("probe monitoring/prometheus:web", port.calls.drop(4).single())
    }

    /** A proxy in front of Prometheus wants a sign-in that never comes: asking each minute would only fill its log. */
    @Test
    fun aRefusedSignInIsKeptForTenMinutesUnlessSomethingChanged() = runTest {
        services(NAME, prometheus())
        for (code in listOf(401, 403)) {
            port.calls.clear()
            port.probe = { PrometheusAnswer.Rejected(code) }
            val detections = detections()
            fun probes() = port.calls.count { it.startsWith("probe") }
            assertIs<PrometheusDetection.NoAnswer>(detections.now())
            time.advanceBy(10.minutes - 1.seconds)
            assertIs<PrometheusDetection.NoAnswer>(detections.now())
            assertEquals(1, probes(), "$code")
            time.advanceBy(1.seconds)
            detections.now()
            assertEquals(2, probes(), "$code")
            detections.detect()(cluster)
            assertEquals(3, probes(), "the user asks")
            SavePrometheusEndpoint(store, detections)(cluster, endpoint)
            detections.now()
            assertEquals(4, probes(), "a changed setting")
            store.setPrometheus(cluster, PrometheusSetting())
        }
        val detections = detections()
        assertIs<PrometheusDetection.NoAnswer>(detections.now())
        sessions.scriptNew = {
            it.access.decide = { _, _ -> true }
            it.prometheus.services[NAME] = Outcome.Success(listOf(prometheus()))
        }
        sessions.renew(listOf(cluster))
        assertIs<PrometheusDetection.Found>(detections.now(), "a renewed session asks at once")
    }

    /** The ten minutes are the wall clock's, which goes on while the phone sleeps and which the user can set. */
    @Test
    fun aClockSetToAnotherTimeNeverHoldsAnAnswerBack() = runTest {
        val detections = detections()
        detections.now()
        time.jumpWallClock(time.now() - 60.minutes)
        detections.now()
        assertEquals(6, port.calls.size, "set back")
        time.jumpWallClock(time.now() + 60.minutes)
        detections.now()
        assertEquals(9, port.calls.size, "set forward")
    }

    @Test
    fun aServiceThatIsGoneIsLookedForAgainAtMostEveryFiveMinutes() = runTest {
        services(NAME, prometheus())
        port.probe = { PrometheusAnswer.NotReached(ProxyProblem.SERVICE_NOT_FOUND) }
        val detections = detections()
        assertIs<PrometheusDetection.NoAnswer>(detections.now())
        time.advanceBy(PrometheusLimits.LOOK_AGAIN_AFTER - 1.seconds)
        assertIs<PrometheusDetection.NoAnswer>(detections.now())
        assertEquals(3, port.calls.count { it.startsWith("services") })
        time.advanceBy(1.seconds)
        services(NAME, prometheus(name = "prometheus-new"))
        port.probe = { PrometheusAnswer.Body(FakePrometheus.one) }
        assertEquals("prometheus-new", assertIs<PrometheusDetection.Found>(detections.now()).endpoint.service)
        assertEquals(6, port.calls.count { it.startsWith("services") })
    }

    @Test
    fun aServerThatCouldNotBeAskedIsAskedAgainSoonButNotAtOnce() = runTest {
        port.services[STACK] = Outcome.Failure(KubeFailure.Unreachable())
        val detections = detections()
        assertIs<PrometheusDetection.Unknown>(detections.now())
        assertIs<PrometheusDetection.Unknown>(detections.now())
        assertEquals(1, port.calls.size)
        port.services.clear()
        time.advanceBy(PrometheusLimits.RETRY_AFTER)
        assertEquals(PrometheusDetection.NotInstalled, detections.now())
    }

    @Test
    fun aDetectionEndsAfterItsTime() = runTest {
        port.gate = CompletableDeferred()
        assertEquals(PrometheusDetection.Unknown(KubeFailure.Timeout), detections().now())
        assertEquals(PrometheusLimits.DETECTION_TIMEOUT.inWholeMilliseconds, testScheduler.currentTime)
    }

    @Test
    fun aRenewedSessionAndALockForgetTheAnswer() = runTest {
        val detections = detections()
        detections.now()
        runCurrent()
        assertEquals(1, detections.size)
        sessions.scriptNew = { it.access.decide = { _, _ -> true } }
        sessions.renew(listOf(cluster))
        runCurrent()
        assertEquals(0, detections.size)
        detections.now()
        assertEquals(1, detections.size)
        sessions.disposeAll()
        runCurrent()
        assertEquals(0, detections.size)
    }

    @Test
    fun aScreenThatLeavesLeavesNoDetectionBehind() = runTest {
        port.gate = CompletableDeferred()
        val detections = detections()
        val screen = launch { detections.now() }
        runCurrent()
        screen.cancel()
        runCurrent()
        assertEquals(DetectionStatus.NotLooked, detections.status(cluster).first())
        port.gate = null
        assertEquals(PrometheusDetection.NotInstalled, detections.now())
    }
}
