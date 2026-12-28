package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.data.observability.MetricsDecoders
import io.github.johnnycube.pock8s.data.observability.PrometheusDecoders
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.RowView
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.usecase.metrics.MetricsHistory
import io.github.johnnycube.pock8s.domain.usecase.metrics.ObserveUsage
import io.github.johnnycube.pock8s.domain.usecase.metrics.UsageCapacities
import io.github.johnnycube.pock8s.domain.usecase.prometheus.DismissPrometheusWarning
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObservePrometheus
import io.github.johnnycube.pock8s.domain.usecase.prometheus.PrometheusDetections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What the app's own "top" says of the demo, read with the decoder it reads every metrics-server with. */
internal class DemoUsageRig(kit: DemoKit, scope: CoroutineScope) {
    private val observe = ObserveUsage(kit.sessions, MetricsDecoders.json(), MetricsHistory(kit.sessions, scope), kit.clock)

    suspend fun of(target: UsageTarget): UsageState.Ready =
        assertIs<UsageState.Ready>(observe(ClusterId.DEMO, target).first { it !is UsageState.Loading }, "$target")
}

@OptIn(ExperimentalCoroutinesApi::class)
class DemoUsageTest {
    @Test
    fun everyRunningPodUsesAPartOfWhatItAsksFor() = runTest {
        val kit = DemoKit(this)
        val usage = DemoUsageRig(kit, backgroundScope).of(UsageTarget.Pods(null))
        assertEquals(0, usage.skipped)
        val pods = kit.session().table(GroupKind.POD).rows
        assertEquals(pods.map { UsageKey(GroupKind.POD, it.ref.namespace, it.ref.name) }.toSet(), usage.usage.keys)
        for (row in pods) {
            val used = usage.usage.getValue(UsageKey(GroupKind.POD, row.ref.namespace, row.ref.name))
            val asked = UsageCapacities.of(assertIs<ObjectState.Ready>(kit.session().resources.observe(row.ref).first()).detail)
            assertTrue(used.cpuNanocores in 1..checkNotNull(asked.cpuRequest), "${row.ref} $used $asked")
            assertTrue(used.memoryBytes in 1..checkNotNull(asked.memoryRequest), "${row.ref} $used $asked")
        }
        assertEquals(pods.size, usage.usage.values.toSet().size, "no two pods use the same")
    }

    /** A node uses what its pods use and something for itself, and has room left. */
    @Test
    fun aNodeUsesMoreThanItsPods() = runTest {
        val kit = DemoKit(this)
        val rig = DemoUsageRig(kit, backgroundScope)
        val pods = rig.of(UsageTarget.Pods(null)).usage
        val nodes = rig.of(UsageTarget.Nodes).usage
        assertEquals(3, nodes.size)
        val table = kit.session().table(GroupKind.POD)
        for ((node, used) in nodes) {
            val on = table.rows.filter { table.cell(it, "Node").display == node.name }
                .map { pods.getValue(UsageKey(GroupKind.POD, it.ref.namespace, it.ref.name)) }
            assertTrue(used.cpuNanocores > on.sumOf { it.cpuNanocores } && used.memoryBytes > on.sumOf { it.memoryBytes }, node.name)
            val ref = ObjectRef(GroupKind.NODE, null, node.name)
            val room = UsageCapacities.of(assertIs<ObjectState.Ready>(kit.session().resources.observe(ref).first()).detail)
            assertTrue(used.cpuNanocores < checkNotNull(room.cpuAllocatable) / 2 && used.memoryBytes < checkNotNull(room.memoryAllocatable))
            assertEquals(used, rig.of(UsageTarget.Node(node.name)).usage.values.single())
        }
    }

    @Test
    fun theListsSortByWhatIsUsed() = runTest {
        val kit = DemoKit(this)
        val rig = DemoUsageRig(kit, backgroundScope)
        for ((kind, target) in listOf(GroupKind.POD to UsageTarget.Pods(null), GroupKind.NODE to UsageTarget.Nodes)) {
            val usage = rig.of(target).usage
            val table = kit.session().table(kind)
            fun key(ref: ObjectRef) = usage.getValue(UsageKey(kind, ref.namespace, ref.name))
            val byCpu = RowView.sort(table, table.rows, SortOrder(SortKey.Cpu, descending = true), usage).map { key(it.ref).cpuNanocores }
            assertEquals(byCpu.sortedDescending(), byCpu)
            val byMemory = RowView.sort(table, table.rows, SortOrder(SortKey.Memory, descending = true), usage)
            assertEquals(byMemory.map { key(it.ref).memoryBytes }.sortedDescending(), byMemory.map { key(it.ref).memoryBytes })
            if (kind == GroupKind.POD) assertTrue(byMemory.first().ref.name.startsWith("worker-"), "the worker asks for the most")
        }
    }

    /** A new pod has no usage before it was measured; then the Deployment's sum has one more. */
    @Test
    fun aScaleShowsInTheUsageOnceThePodsRun() = runTest {
        val kit = DemoKit(this)
        val rig = DemoUsageRig(kit, backgroundScope)
        val api = assertIs<ObjectState.Ready>(kit.session().resources.observe(API).first()).detail
        val target = checkNotNull(UsageCapacities.targetOf(api))
        assertEquals(2, rig.of(target).pods)
        kit.openWindow()
        kit.act(API, StandardAction.SCALE, ActionInput.Replicas(3))
        assertEquals(2, rig.of(target).pods)
        val old = kit.session().table(GroupKind.POD, SHOP).rows
        val fresh = old.map { it.ref }.single { ref -> ref.name.startsWith("api-") && ref != HEALTHY_API_POD && ref != CRASHING_POD }
        assertEquals(emptyMap(), rig.of(UsageTarget.Pod("shop", fresh.name)).usage, "not measured yet, and not zero")
        testScheduler.advanceTimeBy(20.seconds)
        assertEquals(3, rig.of(target).pods)
        assertEquals(1, rig.of(UsageTarget.Pod("shop", fresh.name)).usage.size)
    }

    @Test
    fun theNumbersMoveWithTheTime() = runTest {
        val kit = DemoKit(this)
        val rig = DemoUsageRig(kit, backgroundScope)
        val first = rig.of(UsageTarget.Pods("shop")).usage
        assertEquals(first, rig.of(UsageTarget.Pods("shop")).usage)
        testScheduler.advanceTimeBy(1.minutes)
        val second = rig.of(UsageTarget.Pods("shop")).usage
        assertEquals(first.keys, second.keys)
        assertNotEquals(first, second)
    }

    /** The lists of the metrics API's own kinds, which no server watches: read again by themselves, and when somebody asks. */
    @Test
    fun aListOfMeasurementsIsReadAgain() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        val type = typeOf(MetricsLimits.POD_METRICS)
        val seen = mutableListOf<ListState.Ready>()
        val watching = launch { session.resources.watchTable(type, SHOP).collect { seen += assertIs<ListState.Ready>(it) } }
        runCurrent()
        assertEquals(30.seconds, seen.single().refreshEvery)
        assertEquals(listOf("Name", "Cpu", "Memory", "Window"), seen.single().table.columns.map { it.name })
        testScheduler.advanceTimeBy(16.seconds)
        session.resources.refresh(type, SHOP)
        runCurrent()
        assertEquals(2, seen.size)
        testScheduler.advanceTimeBy(15.seconds)
        assertEquals(3, seen.size)
        assertEquals(3, seen.map { state -> state.table.rows.map { it.cells } }.toSet().size)
        watching.cancel()
    }

    @Test
    fun whatIsNotMeasuredIsNotFoundAndAClosedSessionSaysSo() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        assertIs<KubeFailure.NotFound>(session.metrics.nodes("demo-node-9").failureOrNull())
        assertIs<KubeFailure.NotFound>(session.metrics.pods("shop", "gone").failureOrNull())
        assertIs<KubeFailure.Unexpected>(session.metrics.pods("shop", selector = "app in").failureOrNull())
        assertIs<KubeFailure.Forbidden>(session.metrics.apiService().failureOrNull())
        session.close()
        assertEquals(KubeFailure.SessionClosed, session.metrics.nodes().failureOrNull())
        assertEquals(KubeFailure.SessionClosed, session.prometheus.services("app=prometheus").failureOrNull())
    }

    /** No charts, and the app's own word for it, which goes away for good when somebody puts it away. */
    @Test
    fun thereIsNoPrometheusAndTheWarningCanBeDismissed() = runTest {
        val kit = DemoKit(this)
        val settings = FakeClusterSettingsStore()
        val decoder = PrometheusDecoders.json()
        val detections = PrometheusDetections(kit.sessions, settings, kit.clusters, decoder, kit.clock, backgroundScope)
        val observe = ObservePrometheus(kit.sessions, settings, detections, decoder, kit.clock)
        val states = mutableListOf<PrometheusState>()
        backgroundScope.launch { observe(ClusterId.DEMO, UsageTarget.Pod("shop", HEALTHY_API_POD.name)).collect { states += it } }
        runCurrent()
        val warning = assertIs<PrometheusState.Warning>(states.last())
        assertIs<PrometheusDetection.NotInstalled>(warning.detection)
        assertTrue(warning.dismissible)
        DismissPrometheusWarning(settings, detections)(ClusterId.DEMO, warning.detection.warning).value()
        runCurrent()
        assertEquals(PrometheusState.Hidden, states.last())
        testScheduler.advanceTimeBy(30.minutes)
        assertEquals(PrometheusState.Hidden, states.last())
    }

    @Test
    fun nobodyAnswersForAPrometheusSomebodyTypesIn() = runTest {
        val kit = DemoKit(this)
        val port = kit.factory.create(kit.row).prometheus
        val endpoint = PrometheusEndpoint("shop", "web", "80")
        assertIs<PrometheusAnswer.NotReached>(port.probe(endpoint, 0))
        assertIs<PrometheusAnswer.NotReached>(port.query(endpoint, "/api/v1/query", emptyList()))
        assertTrue(kit.session().table(GroupKind.SERVICE, NamespaceScope.All).rows.none { "prometheus" in it.ref.name })
    }
}
