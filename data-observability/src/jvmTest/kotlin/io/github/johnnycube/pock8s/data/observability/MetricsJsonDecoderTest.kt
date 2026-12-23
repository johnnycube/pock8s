package io.github.johnnycube.pock8s.data.observability

import io.github.johnnycube.pock8s.domain.model.ApiServiceCondition
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.MetricsDecoding
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsPayload
import io.github.johnnycube.pock8s.domain.model.MetricsRefusal
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * metrics-server's answers as k3s v1.35.5 served them on a throwaway k3d cluster (recorded with `kubectl get --raw`, the
 * node's name made neutral), and hostile ones that must be refused or skipped, never read as zero.
 */
class MetricsJsonDecoderTest {
    private val decoder = MetricsDecoders.json()

    private fun fixture(name: String) = MetricsPayload(checkNotNull(javaClass.getResource("/metrics/$name")).readBytes())

    private fun text(json: String) = MetricsPayload(json.encodeToByteArray())

    @Test
    fun nodesAreReadWithTheirTimestampAndWindow() {
        val decoded = assertIs<MetricsDecoding.Decoded>(decoder.nodes(fixture("nodes.json")))
        assertEquals(0, decoded.skipped)
        val server = decoded.entries.single()
        assertEquals(UsageKey(GroupKind.NODE, null, "k3d-test-server-0"), server.key)
        assertEquals(Usage(88_529_212, 655_904L * 1024), server.usage)
        assertEquals(Instant.parse("2026-12-23T16:37:42Z"), server.timestamp)
        assertEquals(10.seconds + 13.milliseconds, server.window)
    }

    @Test
    fun aPodsContainersAreSummed() {
        val decoded = assertIs<MetricsDecoding.Decoded>(decoder.pods(fixture("pods.json")))
        assertEquals(0, decoded.skipped)
        assertEquals(6, decoded.entries.size)
        // Two pause containers: CPU "0", memory 216Ki and 220Ki.
        val web = decoded.entries.single { it.key.name == "web" }
        assertEquals(UsageKey(GroupKind.POD, "shop", "web"), web.key)
        assertEquals(Usage(0, (216L + 220) * 1024), web.usage)
        val dns = decoded.entries.first()
        assertEquals(UsageKey(GroupKind.POD, "kube-system", "coredns-8db54c48d-d2r76"), dns.key)
        assertEquals(Usage(917_282, 14_372L * 1024), dns.usage)
        assertEquals(16.seconds + 381.milliseconds, dns.window)
        assertEquals(Usage(0, (312L + 340) * 1024), decoded.entries.single { it.key.name.startsWith("svclb-traefik") }.usage)
    }

    @Test
    fun onePodAsTheApiAnswersItsGet() {
        val decoded = assertIs<MetricsDecoding.Decoded>(decoder.pods(fixture("pod.json")))
        val web = decoded.entries.single()
        assertEquals(UsageKey(GroupKind.POD, "shop", "web"), web.key)
        assertEquals(Usage(0, (216L + 220) * 1024), web.usage)
        assertEquals(15.seconds, web.window)
        assertEquals(Instant.parse("2026-12-23T16:37:52Z"), web.timestamp)
    }

    @Test
    fun oneObjectIsReadLikeAListOfOne() {
        val single = """{"kind":"PodMetrics","metadata":{"name":"api","namespace":"shop"},""" +
            """"containers":[{"name":"c","usage":{"cpu":"5m","memory":"10Mi"}}]}"""
        val decoded = assertIs<MetricsDecoding.Decoded>(decoder.pods(text(single)))
        assertEquals(Usage(5_000_000, 10L * 1024 * 1024), decoded.entries.single().usage)
    }

    @Test
    fun anEntryWithAQuantityThatCannotBeReadIsSkippedNotZero() {
        val json = """{"kind":"NodeMetricsList","items":[
            {"metadata":{"name":"a"},"usage":{"cpu":"lots","memory":"1Ki"}},
            {"metadata":{"name":"b"},"usage":{"cpu":"1m"}},
            {"metadata":{"name":"c/d"},"usage":{"cpu":"1m","memory":"1Ki"}},
            {"metadata":{"name":"e"},"usage":{"cpu":"-1","memory":"1Ki"}},
            {"metadata":{"name":"ok"},"usage":{"cpu":"1m","memory":"1Ki"}}]}"""
        val decoded = assertIs<MetricsDecoding.Decoded>(decoder.nodes(text(json)))
        assertEquals(listOf("ok"), decoded.entries.map { it.key.name })
        assertEquals(4, decoded.skipped)
        val pods = """{"kind":"PodMetricsList","items":[
            {"metadata":{"name":"half","namespace":"shop"},"containers":[{"usage":{"cpu":"1m","memory":"1Ki"}},{"usage":{"cpu":"x","memory":"1Ki"}}]},
            {"metadata":{"name":"nons"},"containers":[]}]}"""
        val skipped = assertIs<MetricsDecoding.Decoded>(decoder.pods(text(pods)))
        assertEquals(emptyList(), skipped.entries, "a pod with one unreadable container has no sum at all")
        assertEquals(2, skipped.skipped)
    }

    @Test
    fun aPodWhoseContainersSumBeyondALongIsSkippedNotNegative() {
        val json = """{"kind":"PodMetricsList","items":[
            {"metadata":{"name":"big","namespace":"shop"},"containers":[
                {"usage":{"cpu":"9","memory":"9E"}},{"usage":{"cpu":"9","memory":"9E"}}]},
            {"metadata":{"name":"cpu","namespace":"shop"},"containers":[
                {"usage":{"cpu":"9E","memory":"1Ki"}}]}]}"""
        val decoded = assertIs<MetricsDecoding.Decoded>(decoder.pods(text(json)))
        assertEquals(emptyList(), decoded.entries)
        assertEquals(2, decoded.skipped)
    }

    @Test
    fun whatIsNoMetricsIsRefused() {
        listOf(
            "",
            "not json",
            "[]",
            """{"kind":"PodList","items":[]}""",
            """{"kind":"NodeMetricsList","items":{}}""",
            """{"kind":"NodeMetricsList","items":[1]}""",
            "{".repeat(100) + "}".repeat(100),
        ).forEach { assertEquals(MetricsDecoding.Refused(MetricsRefusal.NOT_METRICS), decoder.nodes(text(it)), it.take(40)) }
        assertEquals(MetricsDecoding.Refused(MetricsRefusal.NOT_METRICS), decoder.pods(fixture("nodes.json")))
    }

    @Test
    fun moreEntriesThanTheLimitAreRefusedWholeNotCut() {
        val item = """{"metadata":{"name":"n"},"usage":{"cpu":"1m","memory":"1Ki"}}"""
        val json = """{"kind":"NodeMetricsList","items":[${List(MetricsLimits.MAX_ITEMS + 1) { item }.joinToString(",")}]}"""
        assertEquals(MetricsDecoding.Refused(MetricsRefusal.TOO_MANY), decoder.nodes(text(json)))
    }

    @Test
    fun theApiServicesAvailableConditionIsRead() {
        // metrics-server scaled to zero.
        assertEquals(
            ApiServiceCondition(
                available = false,
                reason = "MissingEndpoints",
                message = "endpointslices for service/metrics-server in \"kube-system\" have no addresses with port name \"https\"",
            ),
            decoder.apiService(fixture("apiservice-unavailable.json")),
        )
        // An APIService whose service never existed, so the aggregator never reached it.
        assertEquals(
            ApiServiceCondition(
                available = false,
                reason = "ServiceNotFound",
                message = "service/pock8s-it-no-such-service in \"kube-system\" is not present",
            ),
            decoder.apiService(fixture("apiservice-never-reached.json")),
        )
        assertNull(decoder.apiService(text("""{"kind":"APIService","status":{}}""")))
        assertNull(decoder.apiService(fixture("nodes.json")))
        val unknown = """{"kind":"APIService","status":{"conditions":[{"type":"Available","status":"Unknown"}]}}"""
        assertEquals(ApiServiceCondition(null, null, null), decoder.apiService(text(unknown)))
    }
}
