package io.github.johnnycube.pock8s.domain.usecase.logs

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KeptFields
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLimits
import io.github.johnnycube.pock8s.domain.model.LogLine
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

    /** A pod's row with what the last watch asked to keep of the pod, as data-kube reduces it. */
    private fun podRow(name: String, phase: String) = Fixtures.podRow(name)
        .copy(kept = KeptFields.of(LogFixtures.pod(name, phase = phase).content, session.resources.watchKeeps.last()))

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

    /** A tab becomes four spaces when a line is cleaned, after the adapter cut it: the cut has to hold for the result. */
    @Test
    fun aLineOfTabsIsCutAgainAfterCleaning() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"))
        port.latest(source("api-a")).line("\t".repeat(LogLine.MAX_LENGTH))
        settle()

        val line = logs.latest.entries.filterIsInstance<LogEntry.Line>().single().line
        assertEquals(LogLine.MAX_LENGTH, line.text.length)
        assertTrue(line.truncated, "the line sheet says that a part is missing")
    }

    @Test
    fun longLinesAreBoundedByTheirCharactersAlsoAcrossAResume() = runTest {
        val limits = LogLimits(bufferChars = 100_000)
        val first = follow(LogTarget.Container(podA, "api"), limits = limits)
        repeat(50) { port.latest(source("api-a")).line("$it ".padEnd(10_000, 'x'), at(it)) }
        settle()

        assertEquals((40..49).map { "$it" }, first.lines(source("api-a")).map { it.substringBefore(' ') })
        assertEquals(40, first.latest.dropped)
        first.job?.cancel()
        settle()

        val resumed = follow(
            LogTarget.Container(podA, "api"),
            resume = LogResume(first.latest, LogMarker.Resumed),
            limits = LogLimits(bufferChars = 50_000),
        )
        assertEquals((45..49).map { "$it" }, resumed.lines(source("api-a")).map { it.substringBefore(' ') })
        assertEquals(45, resumed.latest.dropped)
    }

    @Test
    fun aFinishedPodOfAWorkloadIsReadToItsEndOnce() = runTest {
        val job = ObjectRef(GroupKind.JOB, "shop", "api")
        session.discovery.ready(Fixtures.catalog)
        session.resources.obj(job).value = ObjectState.Ready(LogFixtures.workload("api", kind = GroupKind.JOB))
        val logs = follow(LogTarget.Workload(job))
        podTable().value = ListState.Ready(
            Fixtures.podTable(podRow("api-a", "Succeeded"), podRow("api-b", "Failed"), podRow("api-c", "Running")),
        )
        settle()
        listOf("api-a", "api-b", "api-c").forEach { pod ->
            port.latest(source(pod)).apply {
                open()
                line("bye", at(1))
                end()
            }
        }
        advanceTimeBy(1.minutes)

        assertEquals(LogSourceState.Complete, logs.status(source("api-a")).state)
        assertEquals(LogSourceState.Complete, logs.status(source("api-b")).state)
        assertEquals(listOf(1, 1), listOf("api-a", "api-b").map { port.connections(source(it)).size }, "a finished pod is not polled")
        assertEquals(listOf<LogMarker>(LogMarker.StreamEnded), logs.markers(), "only the running pod's stream was interrupted")
        assertTrue(port.connections(source("api-c")).size > 1)
    }

    /** Evicted, or past its deadline, before the container started: the server says "waiting to start" for ever. */
    @Test
    fun aContainerOfAFinishedPodThatNeverStartedIsNotWaitedFor() = runTest {
        val pod = session.resources.obj(podA)
        pod.value = ObjectState.Ready(LogFixtures.pod("api-a", phase = "Pending"))
        val logs = follow(LogTarget.Pod(podA))
        val waiting = LogFailure.WaitingToStart("ContainerCreating")
        port.latest(source("api-a")).fail(waiting)
        settle()
        assertEquals(LogSourceState.Retrying(waiting), logs.status(source("api-a")).state)

        pod.value = ObjectState.Ready(LogFixtures.pod("api-a", phase = "Failed"))
        advanceTimeBy(1.seconds)
        port.latest(source("api-a")).fail(waiting)
        advanceTimeBy(5.minutes)
        assertEquals(LogSourceState.Complete, logs.status(source("api-a")).state)
        assertEquals(2, port.connections(source("api-a")).size)
    }

    /** The port reports a request as opened after two seconds without an answer, so an open stream alone proves nothing. */
    @Test
    fun aRequestThatHangsAndThenFailsIsALossEachTime() = runTest {
        val limits = LogLimits(maxReconnects = 2)
        val logs = follow(LogTarget.Container(podA, "api"), limits = limits)
        val lost = LogFailure.ConnectionLost(KubeFailure.Unreachable("reset"))
        port.latest(source("api-a")).apply {
            open()
            advanceTimeBy(limits.maxRetry + 10.seconds)
            fail(lost)
        }
        advanceTimeBy(2.seconds)

        // The check before each further stream fails over the same path, so none of them opens.
        repeat(2) {
            assertTrue(port.latest(source("api-a")).request.checkFirst, "a lost connection has to prove itself")
            advanceTimeBy(limits.maxRetry + 10.seconds)
            port.latest(source("api-a")).fail(lost)
            advanceTimeBy(5.seconds)
        }
        assertEquals(LogSourceState.Failed(lost), logs.status(source("api-a")).state)
        assertEquals(3, port.connections(source("api-a")).size)
    }

    @Test
    fun anOpenStreamWithoutAnAnswerDoesNotEndARowOfLosses() = runTest {
        val limits = LogLimits(maxReconnects = 1)
        val logs = follow(LogTarget.Container(podA, "api"), limits = limits)
        port.latest(source("api-a")).fail(LogFailure.NotRetrievable)
        advanceTimeBy(1.seconds + 100.milliseconds)
        val second = port.latest(source("api-a"))
        assertEquals(false, second.request.checkFirst)
        second.open()
        advanceTimeBy(limits.maxRetry + 10.seconds)
        val lost = LogFailure.ConnectionLost(KubeFailure.Unreachable("reset"))
        second.fail(lost)
        settle()

        assertEquals(LogSourceState.Failed(lost), logs.status(source("api-a")).state, "the second loss in a row")
    }

    /** A quiet container has no line that could show the connection works, so the time it stayed open does. */
    @Test
    fun lossesOfAQuietContainerCountOnlyInARow() = runTest {
        val limits = LogLimits(maxReconnects = 2)
        val logs = follow(LogTarget.Container(podA, "api"), limits = limits)
        val lost = LogFailure.ConnectionLost(KubeFailure.Unreachable("reset"))
        repeat(8) { round ->
            port.latest(source("api-a")).open()
            advanceTimeBy(limits.maxRetry + 1.seconds)
            port.latest(source("api-a")).fail(lost)
            runCurrent()
            advanceTimeBy(limits.firstRetry + 100.milliseconds)
            assertEquals(round + 2, port.connections(source("api-a")).size, "the pause is the first one again")
        }

        // Opened and gone at once is no good connection: those losses are in a row, and the follow stops.
        repeat(3) {
            port.latest(source("api-a")).open()
            port.latest(source("api-a")).fail(lost)
            runCurrent()
            advanceTimeBy(5.seconds)
        }
        assertEquals(LogSourceState.Failed(lost), logs.status(source("api-a")).state)
    }

    /** A container that has nothing to say: asked again every five minutes, and nothing on the screen tells of it. */
    @Test
    fun aQuietHealthyContainerIsAskedAgainWithoutAWord() = runTest {
        val limits = LogLimits()
        val logs = follow(LogTarget.Container(podA, "api"), limits = limits)
        val first = port.latest(source("api-a"))
        first.open()
        advanceTimeBy(2.minutes)
        first.line("one", at(1))
        settle()
        val states = logs.states.size
        // The server rounds sinceTime down, so the last line comes again each time.
        port.script = {
            it.open()
            it.line("one", at(1))
        }
        advanceTimeBy(limits.quietAfter - 1.seconds)
        assertEquals(1, port.connections(source("api-a")).size, "a line starts the time again")
        advanceTimeBy(1.minutes)

        val second = port.latest(source("api-a"))
        assertEquals(2, port.connections(source("api-a")).size)
        assertTrue(first.closed, "never two streams of one source")
        assertEquals(LogRequest(follow = true, tailLines = 5_000, since = LogSince.At(at(1)), checkFirst = true), second.request)

        advanceTimeBy(30.minutes)
        assertTrue(port.connections(source("api-a")).size in 6..8, "${port.connections(source("api-a")).size} streams in half an hour")
        assertEquals(listOf("one"), logs.lines(source("api-a")), "nothing twice")
        assertTrue(logs.markers().isEmpty(), "${logs.markers()}")
        assertTrue(logs.states.drop(states).all { it.sources.single().state == LogSourceState.Streaming }, "the source does not blink")
    }

    /** No ping finds it: HTTP/1.1, or a hop behind the proxy that is dead while the proxy answers. */
    @Test
    fun aDeadStreamThatStaysOpenBringsTheMissedLinesWhenItIsAskedAgain() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"))
        port.latest(source("api-a")).open()
        port.latest(source("api-a")).line("one", at(1))
        advanceTimeBy(6.minutes)

        val second = port.latest(source("api-a"))
        assertEquals(LogSince.At(at(1)), second.request.since)
        second.open()
        second.line("one", at(1))
        second.line("two", at(60))
        second.line("three", at(120))
        settle()
        assertEquals(listOf("one", "two", "three"), logs.lines(source("api-a")))
        assertTrue(logs.markers().isEmpty(), "${logs.markers()}")
        assertEquals(LogSourceState.Streaming, logs.status(source("api-a")).state)
    }

    /** The check of the new stream finds no server: from there on it is a lost connection like any other. */
    @Test
    fun aQuietStreamWhoseServerDoesNotAnswerTheCheckIsLost() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"))
        port.latest(source("api-a")).open()
        advanceTimeBy(6.minutes)
        val lost = LogFailure.ConnectionLost(KubeFailure.Timeout)
        port.latest(source("api-a")).fail(lost)
        settle()

        assertEquals(LogSourceState.Retrying(lost), logs.status(source("api-a")).state)
        assertEquals(listOf<LogMarker>(LogMarker.ConnectionLost), logs.markers())
        advanceTimeBy(1.seconds)
        assertEquals(3, port.connections(source("api-a")).size)
        assertTrue(port.latest(source("api-a")).request.checkFirst)
    }

    /** The stream before may have been good, so a server that is busy just when it is asked again does not end the follow. */
    @Test
    fun aBusyServerDoesNotEndAQuietStreamThatIsAskedAgain() = runTest {
        val limits = LogLimits(maxReconnects = 2)
        val logs = follow(LogTarget.Container(podA, "api"), limits = limits)
        port.latest(source("api-a")).open()
        advanceTimeBy(6.minutes)
        port.latest(source("api-a")).fail(LogFailure.Other(KubeFailure.TooManyRequests(null)))
        advanceTimeBy(2.seconds)
        port.latest(source("api-a")).line("one", at(1))
        settle()
        assertEquals(LogSourceState.Streaming, logs.status(source("api-a")).state)
        assertEquals(listOf("one"), logs.lines(source("api-a")))
        assertTrue(logs.markers().isEmpty(), "${logs.markers()}")

        // Without end it is a failure, as is one that comes without such a request.
        advanceTimeBy(6.minutes)
        val broken = LogFailure.Other(KubeFailure.Server(503, null))
        repeat(3) {
            port.latest(source("api-a")).fail(broken)
            advanceTimeBy(5.seconds)
        }
        assertEquals(LogSourceState.Failed(broken), logs.status(source("api-a")).state)
        val other = follow(LogTarget.Container(podA, "proxy"))
        port.latest(source("api-a", "proxy")).fail(broken)
        settle()
        assertEquals(LogSourceState.Failed(broken), other.status(source("api-a", "proxy")).state)
    }

    /** What has an end of its own, what cannot go on from a line, and a pod that went away. */
    @Test
    fun aSilentStreamThatCannotGoOnIsNotAskedAgain() = runTest {
        follow(LogTarget.Container(podA, "previous"), options = LogOptions(previous = true))
        follow(LogTarget.Container(podA, "unstamped"))
        port.latest(source("api-a", "previous")).open()
        port.latest(source("api-a", "unstamped")).line("no timestamp")
        workloadWithPods("api-b")
        val logs = follow(LogTarget.Workload(deployment))
        port.latest(source("api-b")).open()
        podTable().value = ListState.Ready(Fixtures.podTable())
        advanceTimeBy(20.minutes)

        for (source in listOf(source("api-a", "previous"), source("api-a", "unstamped"), source("api-b"))) {
            assertEquals(1, port.connections(source).size, source.label)
        }
        assertTrue(port.latest(source("api-b")).closed, "the last lines had their time")
        assertEquals(LogSourceState.Removed, logs.status(source("api-b")).state)
    }

    /** Review finding K1: the connection of a quiet log died, which its ping tells. The follow goes on from the last line. */
    @Test
    fun aQuietStreamWhoseConnectionDiedGoesOnFromItsLastLine() = runTest {
        val logs = follow(LogTarget.Container(podA, "api"))
        port.latest(source("api-a")).apply {
            open()
            line("one", at(1))
            advanceTimeBy(4.minutes)
            fail(LogFailure.ConnectionLost(KubeFailure.Unreachable("connection lost")))
        }
        advanceTimeBy(2.seconds)
        val second = port.latest(source("api-a"))
        assertEquals(LogRequest(follow = true, tailLines = 5_000, since = LogSince.At(at(1)), checkFirst = true), second.request)
        second.open()
        second.line("one", at(1))
        second.line("two", at(300))
        settle()
        assertEquals(listOf("one", "two"), logs.lines(source("api-a")), "nothing twice, nothing lost")
        assertEquals(listOf<LogMarker>(LogMarker.ConnectionLost), logs.markers())

        // It opened, so the connection is good: a stream that then ends cleanly needs no check.
        second.end()
        advanceTimeBy(5.seconds)
        assertEquals(false, port.latest(source("api-a")).request.checkFirst)
    }

    /** Every line of a log that was empty is new: the user's tail would leave out the older ones without a word. */
    @Test
    fun aLogThatWasEmptyIsAskedForWithoutTheUsersTail() = runTest {
        fun tail() = port.latest(source("api-a")).request.tailLines
        follow(LogTarget.Container(podA, "api"), options = LogOptions(tailLines = 100))
        assertEquals(100, tail())
        val lost = LogFailure.ConnectionLost(KubeFailure.Unreachable("reset"))
        port.latest(source("api-a")).fail(lost)
        advanceTimeBy(2.seconds)
        assertEquals(100, tail(), "nothing is known of the log yet, so the tail still holds")

        port.latest(source("api-a")).open()
        advanceTimeBy(4.minutes)
        port.latest(source("api-a")).fail(lost)
        advanceTimeBy(2.seconds)
        assertEquals(5_000, tail())
        port.latest(source("api-a")).fail(lost)
        advanceTimeBy(3.seconds)
        assertEquals(5_000, tail(), "it is still the log that was empty")

        port.latest(source("api-a")).line("no timestamp")
        port.latest(source("api-a")).end()
        advanceTimeBy(2.seconds)
        assertEquals(100, tail(), "without a timestamp to go on from, everything would come twice")
    }

    @Test
    fun aContainerThatStartsWhileTheFollowWaitsKeepsItsFirstLines() = runTest {
        follow(LogTarget.Container(podA, "api"), options = LogOptions(tailLines = 100))
        port.latest(source("api-a")).fail(LogFailure.WaitingToStart("ContainerCreating"))
        advanceTimeBy(2.seconds)

        assertEquals(5_000, port.latest(source("api-a")).request.tailLines)
    }

    /** "The last minute" of a request four minutes later would leave out what came in between. */
    @Test
    fun aSourceWithoutALineKeepsTheStartTheUserAskedFor() = runTest {
        follow(LogTarget.Container(podA, "api"), options = LogOptions(since = 1.minutes))
        port.latest(source("api-a")).open()
        time.advanceBy(4.minutes)
        advanceTimeBy(4.minutes)
        port.latest(source("api-a")).fail(LogFailure.ConnectionLost(KubeFailure.Unreachable("reset")))
        advanceTimeBy(2.seconds)

        assertEquals(LogSince.Ago(5.minutes), port.latest(source("api-a")).request.since)
    }
}
