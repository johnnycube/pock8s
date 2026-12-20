package io.github.johnnycube.pock8s.domain.usecase.logs

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLimits
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogPhase
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogResume
import io.github.johnnycube.pock8s.domain.model.LogSince
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogSourceChoice
import io.github.johnnycube.pock8s.domain.model.LogSourceState
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.LogsState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.LogFixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class FollowLogsTest {
    private val cluster = ClusterId("lab")
    private val time = TestTime()
    private val sessions = FakeClusterSessions()
    private val session = sessions.session(cluster)
    private val port = session.logs
    private val followLogs = FollowLogs(sessions, time)

    private val deployment = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
    private val podA = ObjectRef(GroupKind.POD, "shop", "api-a")

    private fun source(pod: String, container: String = "api") = LogSource("shop", pod, container)

    /** Collects the follow in the background; [latest] is the last state the screen would draw. */
    private class Collector(val states: MutableList<LogsState> = mutableListOf(), var job: Job? = null) {
        val latest: LogsState get() = states.last()

        fun lines(source: LogSource): List<String> =
            latest.entries.filterIsInstance<LogEntry.Line>().filter { it.source == source }.map { it.line.text }

        fun markers(): List<LogMarker> = latest.entries.filterIsInstance<LogEntry.Marker>().map { it.marker }

        fun status(source: LogSource) = latest.sources.first { it.source == source }
    }

    private fun TestScope.follow(
        target: LogTarget,
        options: LogOptions = LogOptions(),
        choice: Flow<LogSourceChoice> = flowOf(LogSourceChoice()),
        resume: LogResume? = null,
        limits: LogLimits = LogLimits(),
    ): Collector {
        val collector = Collector()
        collector.job =
            backgroundScope.launch { followLogs(cluster, target, options, choice, resume, limits).collect { collector.states += it } }
        settle()
        return collector
    }

    private fun workloadWithPods(vararg names: String) {
        session.discovery.ready(Fixtures.catalog)
        session.resources.obj(deployment).value = ObjectState.Ready(LogFixtures.workload("api"))
        podTable().value = ListState.Ready(Fixtures.podTable(*names.map { Fixtures.podRow(it) }.toTypedArray()))
    }

    private fun podTable(): MutableStateFlow<ListState> =
        session.resources.table(GroupKind.POD, NamespaceScope.Named("shop"), Selectors(labels = "app=api"))

    private fun at(seconds: Int): Instant = Fixtures.Now + seconds.seconds

    /**
     * Runs what is due within one batch window, the background collector included (`advanceUntilIdle` leaves background
     * work alone). Reconnect pauses, a second and longer, do not elapse.
     */
    private fun TestScope.settle() {
        advanceTimeBy(150.milliseconds)
        runCurrent()
    }

    @Test
    fun mergedFollowOfThreePodsKeepsOrderPerPod() = runTest {
        workloadWithPods("api-a", "api-b", "api-c")
        val logs = follow(LogTarget.Workload(deployment))
        val pods = listOf("api-a", "api-b", "api-c")
        pods.forEach { port.latest(source(it)).open() }

        // Arrival interleaves the pods in a different pattern each round, as three independent HTTP streams do.
        val sent = pods.associateWith { 0 }.toMutableMap()
        repeat(60) { round ->
            val order = if (round % 2 == 0) pods else pods.reversed()
            order.forEachIndexed { position, pod ->
                repeat((round + position) % 4 + 1) {
                    val next = sent.getValue(pod) + 1
                    sent[pod] = next
                    port.latest(source(pod)).line("$pod #$next", at(next))
                }
                if ((round + position) % 3 == 0) runCurrent()
            }
            advanceTimeBy(30.milliseconds)
        }
        settle()

        pods.forEach { pod ->
            assertEquals((1..sent.getValue(pod)).map { "$pod #$it" }, logs.lines(source(pod)), "order of $pod")
        }
        val merged = logs.latest.entries.filterIsInstance<LogEntry.Line>().map { it.source.pod }
        assertTrue(merged.zipWithNext().any { (a, b) -> a != b }, "the pods are merged into one buffer, not appended one after another")
        assertEquals(merged.size.toLong() - 1, logs.latest.entries.last().seq - logs.latest.entries.first().seq)
    }

    @Test
    fun statesAreBatchedSoAChattyPodDoesNotRecomposePerLine() = runTest {
        session.resources.obj(podA).value = ObjectState.Ready(LogFixtures.pod("api-a"))
        val logs = follow(LogTarget.Pod(podA))
        val before = logs.states.size
        val connection = port.latest(source("api-a"))
        connection.open()
        repeat(1_000) { connection.line("line $it") }
        settle()

        assertEquals(1_000, logs.lines(source("api-a")).size)
        assertTrue(logs.states.size - before <= 2, "1,000 lines arrived in ${logs.states.size - before} states")
    }

    @Test
    fun theRingKeepsTheNewestLines() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"))
        val connection = port.latest(source("api-a"))
        repeat(6_000) { connection.line("line $it") }
        settle()

        val lines = logs.lines(source("api-a"))
        assertEquals(5_000, lines.size)
        assertEquals("line 1000", lines.first())
        assertEquals("line 5999", lines.last())
        assertEquals(1_000, logs.latest.dropped)
    }

    @Test
    fun aContainerTargetStreamsBeforeThePodIsRead() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"))

        assertEquals(LogPhase.Following, logs.latest.phase)
        assertEquals(
            LogRequest(follow = true, previous = false, tailLines = LogOptions.DEFAULT_TAIL_LINES),
            port.latest(source("api-a")).request,
        )
        port.latest(source("api-a")).open()
        settle()
        assertEquals(LogSourceState.Streaming, logs.status(source("api-a")).state)
    }

    @Test
    fun linesAreCleanedOfAnsiEscapesBeforeTheyAreBuffered() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"))
        port.latest(source("api-a")).line("\u001B[1;31mERROR\u001B[0m\tdisk full\r")
        settle()

        assertEquals(listOf("ERROR    disk full"), logs.lines(source("api-a")))
    }

    @Test
    fun sourcesOverTheCapAreCountedAndTheUserCanSwapThemIn() = runTest {
        session.resources.obj(podA).value =
            ObjectState.Ready(LogFixtures.pod("api-a", containers = listOf("api", "proxy", "log", "metrics")))
        val choice = MutableStateFlow(LogSourceChoice())
        val logs = follow(LogTarget.Pod(podA), choice = choice, limits = LogLimits(maxSources = 2))

        assertEquals(listOf(true, true, false, false), logs.latest.sources.map { it.followed })
        assertEquals(2, logs.latest.overCap)
        assertEquals(setOf(source("api-a", "api"), source("api-a", "proxy")), port.open)

        choice.value = LogSourceChoice(included = setOf(source("api-a", "metrics")))
        settle()

        assertEquals(setOf(source("api-a", "api"), source("api-a", "metrics")), port.open)
        assertEquals(listOf(true, false, false, true), logs.latest.sources.map { it.followed })
        assertEquals(LogSourceState.Idle, logs.status(source("api-a", "proxy")).state)
        assertEquals(2, logs.latest.overCap)
    }

    @Test
    fun aHiddenSourceStopsAndIsNotCountedAsOverTheCap() = runTest {
        session.resources.obj(podA).value = ObjectState.Ready(LogFixtures.pod("api-a", containers = listOf("api", "proxy")))
        val choice = MutableStateFlow(LogSourceChoice())
        val logs = follow(LogTarget.Pod(podA), choice = choice)

        choice.value = LogSourceChoice(excluded = setOf(source("api-a", "proxy")))
        settle()

        assertEquals(setOf(source("api-a", "api")), port.open)
        assertEquals(0, logs.latest.overCap)
        assertEquals(false, logs.status(source("api-a", "proxy")).followed)
    }

    @Test
    fun reconnectsAfterOneSecondThenTwoAndShowsNothingTwice() = runTest {
        session.resources.obj(podA).value = ObjectState.Ready(LogFixtures.pod("api-a"))
        val logs = follow(LogTarget.Pod(podA))
        port.latest(source("api-a")).apply {
            open()
            line("starting", at(1))
            line("ready", at(2))
            end()
        }
        runCurrent()
        advanceTimeBy(150.milliseconds)
        assertEquals(LogSourceState.Retrying(null), logs.status(source("api-a")).state)
        assertEquals(listOf<LogMarker>(LogMarker.StreamEnded), logs.markers())
        advanceTimeBy(750.milliseconds)
        assertEquals(1, port.connections(source("api-a")).size, "no reconnect before the pause")
        advanceTimeBy(200.milliseconds)

        val second = port.latest(source("api-a"))
        assertEquals(LogRequest(follow = true, tailLines = 5_000, since = LogSince.At(at(2))), second.request)
        second.line("ready", at(2)) // the server rounds sinceTime down, so the last line comes again
        second.end() // the container is in a crash loop: the stream ends at once
        runCurrent()
        advanceTimeBy(1_900.milliseconds)
        assertEquals(2, port.connections(source("api-a")).size, "the second pause is two seconds")
        advanceTimeBy(200.milliseconds)

        port.latest(source("api-a")).line("starting again", at(40))
        settle()
        assertEquals(listOf("starting", "ready", "starting again"), logs.lines(source("api-a")))
        assertEquals(listOf<LogMarker>(LogMarker.StreamEnded), logs.markers(), "one marker per interruption")
        assertEquals(LogSourceState.Streaming, logs.status(source("api-a")).state)
    }

    @Test
    fun thePauseNeverGrowsBeyondTheCap() = runTest {
        session.resources.obj(podA).value = ObjectState.Ready(LogFixtures.pod("api-a"))
        follow(LogTarget.Pod(podA), limits = LogLimits(firstRetry = 1.seconds, maxRetry = 4.seconds))
        repeat(6) {
            port.latest(source("api-a")).end()
            runCurrent()
            advanceTimeBy(4_100.milliseconds)
        }
        // 1, 2, 4, 4, 4, 4 seconds: every end got its reconnect, none came faster than the first pause.
        assertEquals(7, port.connections(source("api-a")).size)
    }

    @Test
    fun aRestartOfTheContainerIsMarked() = runTest {
        val pod = session.resources.obj(podA)
        pod.value = ObjectState.Ready(LogFixtures.pod("api-a"))
        val logs = follow(LogTarget.Pod(podA))

        pod.value = ObjectState.Ready(LogFixtures.pod("api-a", restarts = mapOf("api" to 1)))
        settle()

        val marker = logs.latest.entries.filterIsInstance<LogEntry.Marker>().single()
        assertEquals(LogMarker.ContainerRestarted(1), marker.marker)
        assertEquals(source("api-a"), marker.source)
    }

    @Test
    fun newPodsOfAWorkloadJoinAndRemovedPodsAreMarked() = runTest {
        workloadWithPods("api-a", "api-b")
        val logs = follow(LogTarget.Workload(deployment))
        assertEquals(setOf(source("api-a"), source("api-b")), port.open)

        podTable().value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-b"), Fixtures.podRow("api-c")))
        settle()

        assertEquals(setOf(source("api-a"), source("api-b"), source("api-c")), port.open, "the stream of the leaving pod ends on its own")
        assertEquals(LogSourceState.Removed, logs.status(source("api-a")).state)
        port.latest(source("api-a")).end()
        advanceTimeBy(10.seconds)
        assertEquals(1, port.connections(source("api-a")).size, "a removed pod is not reconnected")
        val pods = logs.latest.entries.filterIsInstance<LogEntry.Marker>().map { it.marker to it.pod }
        assertEquals(listOf<Pair<LogMarker, String?>>(LogMarker.PodRemoved to "api-a", LogMarker.PodAdded to "api-c").toSet(), pods.toSet())
        assertEquals(listOf(0, 1, 2), logs.latest.sources.map { it.index }, "indices, and so colours, stay with their source")
    }

    @Test
    fun forbiddenStopsTheSourceAndShowsThePermission() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"))
        val invalidations = session.accessCache.invalidations.value
        val ada = AccessSubject("ada@example.com", listOf("platform", "system:authenticated"))
        session.access.subject = ada
        val forbidden = LogFailure.Forbidden(KubeFailure.Forbidden(LogFailure.LOG_ACCESS, "shop"))
        port.latest(source("api-a")).fail(forbidden)
        advanceTimeBy(1.minutes)

        // The port does not know who the credential is; the use case says whom the log was denied to.
        val identified = LogFailure.Forbidden(forbidden.failure.copy(subject = ada))
        assertEquals(LogSourceState.Failed(identified), logs.status(source("api-a")).state)
        assertEquals(1, port.connections(source("api-a")).size)
        assertEquals(invalidations + 1, session.accessCache.invalidations.value, "a denied log makes the next check ask the server")
        assertEquals(
            "kubectl auth can-i get pods --subresource=log -n shop --as=ada@example.com --as-group=platform",
            identified.failure.query.asKubectl("shop", identified.failure.subject),
        )
    }

    @Test
    fun aWaitingContainerIsRetriedUntilItStarts() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"))
        port.latest(source("api-a")).fail(LogFailure.WaitingToStart("ContainerCreating"))
        advanceTimeBy(150.milliseconds)
        assertEquals(LogSourceState.Retrying(LogFailure.WaitingToStart("ContainerCreating")), logs.status(source("api-a")).state)

        advanceTimeBy(1_000.milliseconds)
        port.latest(source("api-a")).line("hello")
        settle()
        assertEquals(listOf("hello"), logs.lines(source("api-a")))
        assertTrue(logs.markers().isEmpty(), "waiting is a state, not a gap in the log")
    }

    @Test
    fun aLostConnectionIsRetriedAFewTimesThenOffersRetry() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"), limits = LogLimits(maxReconnects = 2))
        val lost = LogFailure.ConnectionLost(KubeFailure.Unreachable("reset"))
        repeat(3) {
            port.latest(source("api-a")).fail(lost)
            runCurrent()
            advanceTimeBy(5.seconds)
        }

        assertEquals(LogSourceState.Failed(lost), logs.status(source("api-a")).state)
        assertEquals(3, port.connections(source("api-a")).size)
        assertEquals(listOf<LogMarker>(LogMarker.ConnectionLost), logs.markers())
    }

    @Test
    fun previousLogsAreReadOnceToTheirEnd() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"), options = LogOptions(previous = true, tailLines = null))
        val connection = port.latest(source("api-a"))
        assertEquals(LogRequest(follow = false, previous = true), connection.request)
        connection.line("panic: nil map")
        connection.end()
        advanceTimeBy(1.minutes)

        assertEquals(LogSourceState.Complete, logs.status(source("api-a")).state)
        assertEquals(1, port.connections(source("api-a")).size)
        assertTrue(logs.markers().isEmpty())
    }

    @Test
    fun noPreviousContainerIsAFailureOfTheSource() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"), options = LogOptions(previous = true))
        port.latest(source("api-a")).fail(LogFailure.NoPreviousContainer)
        advanceTimeBy(1.minutes)

        assertEquals(LogSourceState.Failed(LogFailure.NoPreviousContainer), logs.status(source("api-a")).state)
    }

    /** Right after a crash the previous log is not there for up to about 85 seconds; the follow asks again on its own. */
    @Test
    fun aPreviousLogThatIsNotAvailableYetIsAskedForAgainUntilItReads() = runTest {
        val limits = LogLimits()
        val logs = follow(LogTarget.Container(podA, "api"), options = LogOptions(previous = true, tailLines = null), limits = limits)
        port.latest(source("api-a")).fail(LogFailure.PreviousNotAvailableYet)
        settle()
        assertEquals(LogSourceState.Retrying(LogFailure.PreviousNotAvailableYet), logs.status(source("api-a")).state)

        advanceTimeBy(limits.notYetRetry - 200.milliseconds)
        assertEquals(1, port.connections(source("api-a")).size, "no attempt before the pause is over")
        settle()
        val second = port.latest(source("api-a"))
        assertEquals(2, port.connections(source("api-a")).size)
        assertEquals(LogRequest(follow = false, previous = true), second.request)
        assertEquals(
            LogSourceState.Retrying(LogFailure.PreviousNotAvailableYet),
            logs.status(source("api-a")).state,
            "the state holds while the next attempt is under way, so the screen does not blink",
        )

        second.line("panic: nil map")
        second.end()
        settle()
        assertEquals(listOf("panic: nil map"), logs.lines(source("api-a")))
        assertEquals(LogSourceState.Complete, logs.status(source("api-a")).state)
        assertTrue(logs.markers().isEmpty(), "not available yet is a state, not a gap in the log")
    }

    /**
     * On a slow link the port reports the answer as opened before the error arrives. While the previous log is not
     * available yet, that is no change: only a line or a clean end is, so the screen neither blinks nor speaks again.
     */
    @Test
    fun anAttemptThatOpensBeforeItFailsKeepsTheNotYetState() = runTest {
        val limits = LogLimits()
        val logs = follow(LogTarget.Container(podA, "api"), options = LogOptions(previous = true), limits = limits)
        port.latest(source("api-a")).fail(LogFailure.PreviousNotAvailableYet)
        settle()
        advanceTimeBy(limits.notYetRetry)
        settle()
        val states = logs.states.size

        val attempt = port.latest(source("api-a"))
        attempt.open()
        settle()
        assertEquals(LogSourceState.Retrying(LogFailure.PreviousNotAvailableYet), logs.status(source("api-a")).state)
        attempt.fail(LogFailure.PreviousNotAvailableYet)
        settle()
        assertTrue(
            logs.states.drop(states).all { it.sources.single().state == LogSourceState.Retrying(LogFailure.PreviousNotAvailableYet) },
            "no state in between says anything else",
        )

        advanceTimeBy(limits.notYetRetry)
        settle()
        port.latest(source("api-a")).apply {
            open()
            end()
        }
        settle()
        assertEquals(LogSourceState.Complete, logs.status(source("api-a")).state, "a clean end still ends the wait")
    }

    /** The attempts are bounded: past the back-off the log is not coming by itself, and the user decides. */
    @Test
    fun aPreviousLogThatStaysUnavailableStopsAfterTheBound() = runTest {
        val limits = LogLimits(notYetRetry = 5.seconds, notYetRetries = 3)
        val logs = follow(LogTarget.Container(podA, "api"), options = LogOptions(previous = true), limits = limits)
        repeat(limits.notYetRetries) {
            port.latest(source("api-a")).fail(LogFailure.PreviousNotAvailableYet)
            settle()
            assertEquals(LogSourceState.Retrying(LogFailure.PreviousNotAvailableYet), logs.status(source("api-a")).state)
            advanceTimeBy(limits.notYetRetry)
        }
        port.latest(source("api-a")).fail(LogFailure.PreviousNotAvailableYet)
        advanceTimeBy(10.minutes)

        assertEquals(LogSourceState.Failed(LogFailure.PreviousNotAvailableYet), logs.status(source("api-a")).state)
        assertEquals(1 + limits.notYetRetries, port.connections(source("api-a")).size)
    }

    /** The current log of a container the runtime lost: retried with growing pauses a few times, like a lost connection. */
    @Test
    fun aCurrentLogTheNodeCannotHandOutIsRetriedAFewTimesThenStops() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"), limits = LogLimits(maxReconnects = 2))
        repeat(3) {
            port.latest(source("api-a")).fail(LogFailure.NotRetrievable)
            settle()
            advanceTimeBy(5.seconds)
        }

        assertEquals(LogSourceState.Failed(LogFailure.NotRetrievable), logs.status(source("api-a")).state)
        assertEquals(3, port.connections(source("api-a")).size)
        assertTrue(logs.markers().isEmpty(), "no line was read, so there is no gap to mark")
    }

    @Test
    fun aResumeKeepsTheBufferAndAsksForAFreshTailAfterTheLastLine() = runTest {
        val first = follow(LogTarget.Container(podA, "api"), options = LogOptions(since = 10.minutes))
        assertEquals(LogSince.Ago(10.minutes), port.latest(source("api-a")).request.since)
        port.latest(source("api-a")).apply {
            line("one", at(1))
            line("two", at(2))
        }
        settle()
        first.job?.cancel()
        settle()

        val resumed = follow(LogTarget.Container(podA, "api"), resume = LogResume(first.latest, LogMarker.Resumed))
        val connection = port.latest(source("api-a"))
        assertEquals(LogRequest(follow = true, tailLines = LogOptions.DEFAULT_TAIL_LINES, since = LogSince.At(at(2))), connection.request)
        connection.line("two", at(2))
        connection.line("three", at(3))
        settle()

        assertEquals(listOf("one", "two", "three"), resumed.lines(source("api-a")))
        assertEquals(listOf<LogMarker>(LogMarker.Resumed), resumed.markers())
        val seqs = resumed.latest.entries.map { it.seq }
        assertEquals(seqs.sorted().distinct(), seqs, "sequence numbers continue across the resume")
    }

    @Test
    fun aTargetThatCannotBeReadIsThePhase() = runTest {
        val forbidden = KubeFailure.Forbidden(AccessQuery("get", "", "pods"), "shop")
        session.resources.obj(podA).value = ObjectState.Forbidden(forbidden)
        val pod = follow(LogTarget.Pod(podA))
        assertEquals(LogPhase.Failed(LogFailure.Forbidden(forbidden)), pod.latest.phase)

        session.resources.obj(deployment).value = ObjectState.Deleted(null)
        val workload = follow(LogTarget.Workload(deployment))
        assertEquals(LogPhase.Failed(LogFailure.NotFound), workload.latest.phase)

        sessions.failures[ClusterId("gone")] = KubeFailure.UnknownCluster(ClusterId("gone"))
        val states = mutableListOf<LogsState>()
        backgroundScope.launch { followLogs(ClusterId("gone"), LogTarget.Pod(podA)).collect { states += it } }
        settle()
        assertIs<LogPhase.Failed>(states.single().phase)
    }

    @Test
    fun aWorkloadWithoutPodsFollowsNothingAndSaysSo() = runTest {
        workloadWithPods()
        val logs = follow(LogTarget.Workload(deployment))

        assertEquals(LogPhase.Following, logs.latest.phase)
        assertTrue(logs.latest.sources.isEmpty())
        assertNull(port.connections.firstOrNull())
    }

    @Test
    fun initContainersAreFollowedOnlyWhenAskedAndEndForGood() = runTest {
        session.resources.obj(podA).value = ObjectState.Ready(LogFixtures.pod("api-a", init = listOf("migrate")))
        val without = follow(LogTarget.Pod(podA))
        assertEquals(listOf("api"), without.latest.sources.map { it.source.container })
        without.job?.cancel()

        val with = follow(LogTarget.Pod(podA, includeInit = true))
        assertEquals(listOf("migrate", "api"), with.latest.sources.map { it.source.container })
        port.latest(source("api-a", "migrate")).end()
        advanceTimeBy(1.minutes)
        assertEquals(LogSourceState.Complete, with.status(source("api-a", "migrate")).state)
    }
}
