package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogEvent
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSince
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.usecase.logs.FollowLogs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class DemoLogsTest {
    private val healthy = LogSource("shop", HEALTHY_API_POD.name, "api")
    private val crashing = LogSource("shop", CRASHING_POD.name, "api")

    private suspend fun ManagedClusterSession.log(source: LogSource, request: LogRequest) = logs.stream(source, request).toList()

    private fun List<LogEvent>.lines() = filterIsInstance<LogEvent.Line>().map { it.line }

    @Test
    fun everyContainerThatRunsHasALog() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        for (item in DemoWorld(kit.clock).now().objects.filterIsInstance<DemoPod>()) {
            for (container in item.containers) {
                val source = LogSource(checkNotNull(item.meta.namespace), item.meta.name, container.name)
                val events = session.log(source, LogRequest(follow = false, tailLines = 5))
                assertEquals(LogEvent.Opened, events.first(), source.label)
                assertEquals(5, events.lines().size, source.label)
                assertTrue(events.lines().all { it.source == source && checkNotNull(it.timestamp) <= kit.clock.now() })
            }
        }
    }

    /** A line belongs to its time, so a reader who comes back gets on where they were. */
    @Test
    fun aFollowGoesOnAndAReconnectContinuesIt() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        val first = session.logs.stream(healthy, LogRequest(follow = true, tailLines = 3)).take(6).toList().lines()
        assertEquals(5, first.size)
        assertTrue(testScheduler.currentTime > 0, "new lines come when they are due")
        val again = session.log(healthy, LogRequest(follow = false, since = LogSince.At(checkNotNull(first[2].timestamp)))).lines()
        assertEquals(first.drop(2), again)
        val recent = session.log(healthy, LogRequest(follow = false, since = LogSince.Ago(1.minutes))).lines()
        assertTrue(recent.size in 14..16, "${recent.size} lines, one every four seconds")
        assertTrue(session.log(healthy, LogRequest(follow = false)).size <= 2_001, "a whole log is bounded")
    }

    @Test
    fun aContainerInBackOffHasItsLastTwoRunsAndWaits() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        val last = session.log(crashing, LogRequest(follow = true)).lines()
        val previous = session.log(crashing, LogRequest(follow = false, previous = true)).lines()
        for (run in listOf(last, previous)) assertEquals("FATAL product cache unusable, exiting", run.last().text)
        assertTrue(checkNotNull(previous.last().timestamp) < checkNotNull(last.first().timestamp))
        val back = session.log(crashing, LogRequest(follow = true, since = LogSince.At(kit.clock.now()))).single()
        assertIs<LogFailure.WaitingToStart>(assertIs<LogEvent.Failed>(back).failure)
        val beside = session.log(crashing.copy(container = "proxy"), LogRequest(follow = false, tailLines = 1))
        assertEquals(1, beside.lines().size, "the container beside it runs")
    }

    /** As a real server: whoever restarted has the log of the run before, and whoever never did has none. */
    @Test
    fun aContainerHasAPreviousLogExactlyWhenItRestarted() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        val restarted = mutableSetOf<String>()
        for (pod in session.table(GroupKind.POD).rows.map { it.ref }) {
            val detail = assertIs<ObjectState.Ready>(session.resources.observe(pod).first()).detail
            for (status in assertIs<FieldNode.Items>(detail.content.at("status", "containerStatuses")).values.map {
                it as FieldNode.Fields
            }) {
                val name = (status["name"] as FieldNode.Text).value
                val restarts = (status["restartCount"] as FieldNode.Numeric).literal.toInt()
                val source = LogSource(checkNotNull(pod.namespace), pod.name, name)
                val events = session.log(source, LogRequest(follow = false, previous = true))
                assertEquals(restarts > 0, status["lastState"] != null, source.label)
                if (restarts == 0) {
                    assertEquals(listOf<LogEvent>(LogEvent.Failed(LogFailure.NoPreviousContainer)), events, source.label)
                } else {
                    restarted += source.label
                    assertTrue(events.first() == LogEvent.Opened && events.lines().size > 3, source.label)
                }
            }
        }
        assertEquals(setOf(crashing.label), restarted)
    }

    /**
     * One pod's own cache is damaged, and nothing the api's pods share: its sibling works with the same database, and a pod that takes
     * its place is well.
     */
    @Test
    fun theReasonOfTheCrashIsThatPodsAlone() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        val crash = session.log(crashing, LogRequest(follow = false)).lines().map { it.text }
        assertTrue(crash.any { "connected to database" in it } && crash.any { "/var/cache/api" in it }, "$crash")
        val well = session.log(healthy, LogRequest(follow = false, tailLines = 12)).lines().map { it.text }
        assertTrue(well.any { "order created" in it } && well.none { "unreachable" in it || "damaged" in it }, "$well")
        val yaml = session.resources.yaml(CRASHING_POD, SecretMasking.policyFor(GroupKind.POD)).value()
        assertTrue("- mountPath: /var/cache/api\n      name: cache\n" in yaml && "- emptyDir: {}\n    name: cache\n" in yaml, yaml)
        val config = session.resources.yaml(
            ObjectRef(GroupKind.CONFIG_MAP, "shop", "api-config"),
            SecretMasking.policyFor(GroupKind.CONFIG_MAP),
        )
        assertTrue("path: /var/cache/api" in config.value() && "host: db.demo.pock8s.invalid" in config.value(), config.value())
    }

    /** Whoever calls the web front comes from outside: no pod, now or later, has that address. */
    @Test
    fun noClientInALogHasTheAddressOfAPod() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        val pod = session.table(GroupKind.POD, SHOP, Selectors(labels = "app=web")).rows.first().ref
        val lines = session.log(LogSource("shop", pod.name, "web"), LogRequest(follow = false, tailLines = 50)).lines()
        val clients = lines.map { it.text.substringBefore(" - - ") }.toSet()
        assertEquals((251..254).map { "198.51.100.$it" }.toSet(), clients)
    }

    @Test
    fun whatHasNoLogSaysWhy() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        val previous = session.log(healthy, LogRequest(follow = false, previous = true))
        assertEquals(listOf<LogEvent>(LogEvent.Failed(LogFailure.NoPreviousContainer)), previous)
        for (source in listOf(healthy.copy(pod = "gone"), healthy.copy(container = "gone"))) {
            assertEquals(listOf<LogEvent>(LogEvent.Failed(LogFailure.NotFound)), session.log(source, LogRequest(follow = true)))
        }
    }

    @Test
    fun aClosedSessionEndsTheFollow() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        val events = mutableListOf<LogEvent>()
        val following = launch { session.logs.stream(healthy, LogRequest(follow = true, tailLines = 0)).collect { events += it } }
        testScheduler.advanceTimeBy(10_000)
        session.close()
        following.join()
        assertEquals(LogEvent.Failed(LogFailure.ConnectionLost(KubeFailure.SessionClosed)), events.last())
        assertTrue(events.lines().size in 2..3)
    }

    /** The app's own follow over a workload: it finds both pods with both containers. */
    @Test
    fun theFollowOfAWorkloadReadsAllItsPods() = runTest {
        val kit = DemoKit(this)
        val follow = FollowLogs(kit.sessions, kit.clock)
        val state = follow(kit.row.id, LogTarget.Workload(API)).first { it.sources.size == 4 && it.entries.size > 100 }
        assertEquals(setOf(HEALTHY_API_POD.name, CRASHING_POD.name), state.sources.map { it.source.pod }.toSet())
    }
}
