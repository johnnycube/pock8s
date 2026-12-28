package io.github.johnnycube.pock8s.feature.logs

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KeptFields
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLimits
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogSince
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.LogFixtures
import io.github.johnnycube.pock8s.feature.logs.LogsHarness.Companion.at
import io.github.johnnycube.pock8s.feature.logs.LogsHarness.Companion.source
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class LogsViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = LogsHarness()
    private val port get() = harness.port

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** The screen collecting the state, as `collectAsStateWithLifecycle` does while the screen is started. */
    private fun TestScope.show(viewModel: LogsViewModel): Job {
        val job = backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        settle()
        return job
    }

    private fun TestScope.logs(
        target: LogTarget = LogsHarness.container,
        options: LogOptions = LogOptions(),
        savedState: SavedStateHandle = SavedStateHandle(),
        limits: LogLimits = LogLimits(),
    ): LogsViewModel = harness.viewModel(dispatcher, target, options, savedState, limits).also { show(it) }

    /** One batch window: the follow sends at most one state per 100 ms. Reconnect pauses (a second and more) do not pass. */
    private fun TestScope.settle() {
        advanceTimeBy(150.milliseconds)
        runCurrent()
    }

    private fun LogsViewModel.texts(): List<String> = state.value.rows.filterIsInstance<LogRow.Line>().map { it.line.text }

    private fun LogsViewModel.item(pod: String) = state.value.sources.first { it.source.pod == pod }

    @Test
    fun aContainerStreamsItsLinesWithoutTags() = runTest(dispatcher) {
        val viewModel = logs()
        assertEquals(LogsContent.LOADING, viewModel.state.value.content)

        port.latest(source()).open()
        settle()
        assertEquals(LogsContent.NO_LINES, viewModel.state.value.content)

        port.latest(source()).lines("listening on :8080", "GET /healthz 200")
        settle()

        val state = viewModel.state.value
        assertEquals(LogsContent.LINES, state.content)
        assertEquals(listOf("listening on :8080", "GET /healthz 200"), viewModel.texts())
        assertFalse(state.multiSource, "one source needs no tags")
        assertEquals("LAB", state.cluster)
    }

    /** Three pods merged on the screen, each in its order, each with its own tag and colour. */
    @Test
    fun aWorkloadMergesItsPodsWithATagAndColourEach() = runTest(dispatcher) {
        harness.workloadWithPods("api-a", "api-b", "api-c")
        val viewModel = logs(LogsHarness.workload)
        listOf("api-a", "api-b", "api-c").forEach { port.latest(source(it)).open() }

        repeat(5) { round ->
            listOf("api-c", "api-a", "api-b").forEach { pod -> port.latest(source(pod)).line("$pod $round", at(round)) }
        }
        settle()

        val state = viewModel.state.value
        assertEquals(listOf("A1", "B1", "C1"), state.sources.map { it.style.tag })
        assertEquals(listOf(0, 1, 2), state.sources.map { it.style.colour })
        assertEquals(listOf("a", "b", "c"), state.sources.map { it.label }, "one container per pod: the pod's own part names it")
        listOf("api-a", "api-b", "api-c").forEach { pod ->
            val lines = state.rows.filterIsInstance<LogRow.Line>().filter { it.line.source.pod == pod }
            assertEquals((0 until 5).map { "$pod $it" }, lines.map { it.line.text })
            assertEquals(viewModel.item(pod).style, lines.first().style)
        }
        assertTrue(state.multiSource)
    }

    @Test
    fun theFilterKeepsMatchingLinesWithoutReopeningTheStream() = runTest(dispatcher) {
        val viewModel = logs()
        port.latest(source()).apply {
            open()
            lines("GET /orders 200", "POST /orders 500", "GET /healthz 200")
        }
        settle()

        viewModel.onIntent(LogsIntent.FilterChanged("orders"))
        settle()
        assertEquals(listOf("GET /orders 200", "POST /orders 500"), viewModel.texts())

        viewModel.onIntent(LogsIntent.FilterChanged("PAYMENT"))
        settle()
        assertEquals(LogsContent.FILTERED_EMPTY, viewModel.state.value.content)
        assertEquals(3, viewModel.state.value.shownLines)
        assertEquals(1, port.connections.size)
    }

    @Test
    fun hidingASourceStopsItAndHidesItsLinesUntilItIsShownAgain() = runTest(dispatcher) {
        harness.workloadWithPods("api-a", "api-b")
        val viewModel = logs(LogsHarness.workload)
        port.latest(source("api-a")).apply {
            open()
            line("a1", at(1))
        }
        port.latest(source("api-b")).apply {
            open()
            line("b1", at(1))
        }
        settle()

        viewModel.onIntent(LogsIntent.ToggleSource(source("api-b")))
        settle()
        assertEquals(listOf("a1"), viewModel.texts())
        assertEquals(SourceCondition.HIDDEN, viewModel.item("api-b").condition)
        assertFalse(source("api-b") in port.open, "a hidden source does not stream")

        viewModel.onIntent(LogsIntent.ToggleSource(source("api-b")))
        settle()
        assertEquals(listOf("a1", "b1"), viewModel.texts(), "its lines were kept, only hidden")
        assertTrue(source("api-b") in port.open)
    }

    @Test
    fun sourcesOverTheCapAreCountedAndCanBeSwappedIn() = runTest(dispatcher) {
        harness.workloadWithPods("api-a", "api-b", "api-c")
        val viewModel = logs(LogsHarness.workload, limits = LogLimits(maxSources = 2))
        assertEquals(1, viewModel.state.value.overCap)
        assertEquals(SourceCondition.OVER_CAP, viewModel.item("api-c").condition)

        viewModel.onIntent(LogsIntent.ToggleSource(source("api-c")))
        settle()
        assertTrue(viewModel.item("api-c").followed, "the pick comes first")
        assertEquals(SourceCondition.OVER_CAP, viewModel.item("api-b").condition, "the last automatic source makes room")

        viewModel.onIntent(LogsIntent.ToggleSource(source("api-b")))
        settle()
        assertEquals(SourceCondition.OVER_CAP, viewModel.item("api-a").condition)

        viewModel.onIntent(LogsIntent.ToggleSource(source("api-a")))
        settle()
        assertEquals(LogsNotice.CapReached, viewModel.state.value.notice, "two picks fill the cap: the screen says so")
        assertEquals(SourceCondition.OVER_CAP, viewModel.item("api-a").condition)
        assertEquals(setOf(source("api-b"), source("api-c")), port.open)
    }

    @Test
    fun scrollingAwayPausesAndCountsNewLinesUntilFollowResumes() = runTest(dispatcher) {
        val viewModel = logs()
        port.latest(source()).apply {
            open()
            lines("one", "two")
        }
        settle()

        viewModel.onIntent(LogsIntent.Pause)
        port.latest(source()).lines("three", "four", "five")
        settle()
        assertFalse(viewModel.state.value.following)
        assertEquals(3, viewModel.state.value.newLines)

        viewModel.onIntent(LogsIntent.Follow)
        settle()
        assertTrue(viewModel.state.value.following)
        assertEquals(0, viewModel.state.value.newLines)
    }

    @Test
    fun timestampsAreDisplayOnly() = runTest(dispatcher) {
        val viewModel = logs()
        port.latest(source()).apply {
            open()
            line("one", at(1))
        }
        settle()

        viewModel.onIntent(LogsIntent.ToggleTimestamps)
        settle()

        assertTrue(viewModel.state.value.timestamps)
        assertEquals(1, port.connections.size, "the stream stays open")
        assertEquals(at(1), (viewModel.state.value.rows.single() as LogRow.Line).line.timestamp)
    }

    @Test
    fun previousReadsTheTerminatedContainerFromAnEmptyBuffer() = runTest(dispatcher) {
        val viewModel = logs()
        port.latest(source()).apply {
            open()
            line("current", at(5))
        }
        settle()

        viewModel.onIntent(LogsIntent.TogglePrevious)
        settle()
        val request = port.latest(source()).request
        assertTrue(request.previous)
        assertFalse(request.follow, "a terminated container's log is complete")
        assertTrue(viewModel.state.value.rows.isEmpty(), "the current log's lines do not mix with the previous one")

        port.latest(source()).fail(LogFailure.NoPreviousContainer)
        settle()
        assertEquals(LogsContent.NO_PREVIOUS, viewModel.state.value.content)
        assertEquals(SourceCondition.NO_PREVIOUS, viewModel.state.value.sources.single().condition)
    }

    /** An expired login stops the stream; the screen opens the login once and offers it again after Back. */
    @Test
    fun aLoginThatExpiredOpensTheLoginOnceAndTheScreenOffersIt() = runTest(dispatcher) {
        val viewModel = harness.viewModel(dispatcher)
        show(viewModel)
        val expired = KubeFailure.LoginRequired(IdentityId("ada"))
        port.latest(source()).fail(LogFailure.Other(expired))
        settle()

        assertEquals(expired, viewModel.state.value.resolvable)
        val login = Route.ClusterLogin(harness.cluster)
        assertEquals(listOf<Route>(login), harness.navigator.drilled)

        harness.navigator.back()
        settle()
        assertEquals(listOf<Route>(login), harness.navigator.drilled, "Back from the login does not bounce into it")
        viewModel.onIntent(LogsIntent.Resolve)
        assertEquals(listOf<Route>(login, login), harness.navigator.drilled)
    }

    /** A blocked local network is explained on the log; the action asks for access in place and opens no screen. */
    @Test
    fun aBlockedLocalNetworkIsAskedForInPlace() = runTest(dispatcher) {
        harness.localNetwork.permission = LocalNetworkPermission.NOT_ASKED
        val viewModel = harness.viewModel(dispatcher)
        show(viewModel)
        val lan = ServerOrigin(ServerScheme.HTTPS, "192.168.10.100", 6443)
        val blocked = KubeFailure.LocalNetworkDenied(lan, LocalNetworkPermission.NOT_ASKED)
        port.latest(source()).fail(LogFailure.Other(blocked))
        settle()

        assertEquals(blocked, viewModel.state.value.resolvable)
        assertTrue(harness.navigator.drilled.isEmpty(), "nothing opens by itself")
        assertEquals(0, harness.localNetwork.requests, "the system dialog follows the user's tap only")

        viewModel.onIntent(LogsIntent.Resolve)
        settle()
        assertEquals(1, harness.localNetwork.requests)
        assertEquals(listOf(harness.cluster), harness.sessions.renewed, "the live session opens again")
        assertTrue(harness.navigator.drilled.isEmpty())
    }

    /** The streams stop in the background and come back with the buffer, a marker and a fresh tail after the last line. */
    @Test
    fun theBackgroundStopsTheStreamsAndTheReturnResumesThem() = runTest(dispatcher) {
        val viewModel = harness.viewModel(dispatcher)
        val screen = show(viewModel)
        port.latest(source()).apply {
            open()
            line("before", at(1))
        }
        settle()

        screen.cancel()
        advanceTimeBy(6.seconds)
        runCurrent()
        assertTrue(port.open.isEmpty(), "nothing streams while the screen is stopped")

        show(viewModel)
        val connection = port.latest(source())
        assertEquals(LogSince.At(at(1)), connection.request.since)
        assertEquals(LogOptions.DEFAULT_TAIL_LINES, connection.request.tailLines)
        connection.apply {
            open()
            line("before", at(1))
            line("after", at(7))
        }
        settle()

        assertEquals(listOf("before", "after"), viewModel.texts())
        val markers = viewModel.state.value.rows.filterIsInstance<LogRow.Marker>().map { it.marker }
        assertEquals(listOf<LogMarker>(LogMarker.Resumed), markers)
    }

    @Test
    fun aRotationWithinTheTimeoutKeepsTheStreams() = runTest(dispatcher) {
        val viewModel = harness.viewModel(dispatcher)
        val screen = show(viewModel)
        port.latest(source()).open()
        screen.cancel()
        advanceTimeBy(1.seconds)
        show(viewModel)

        assertEquals(1, port.connections.size)
    }

    @Test
    fun forbiddenShowsThePermissionAndRetryReconnects() = runTest(dispatcher) {
        harness.session.access.subject = Fixtures.ada
        val viewModel = logs()
        val denied = KubeFailure.Forbidden(LogFailure.LOG_ACCESS, "shop")
        port.latest(source()).fail(LogFailure.Forbidden(denied))
        settle()
        assertEquals(LogsContent.FORBIDDEN, viewModel.state.value.content)
        // The port does not know who the credential is; the state names the subject for the admin's command.
        val identified = denied.copy(subject = Fixtures.ada)
        assertEquals(LogFailure.Forbidden(identified), viewModel.state.value.failure)
        assertEquals(
            "kubectl auth can-i get pods --subresource=log -n shop --as=ada@example.com --as-group=platform",
            identified.query.asKubectl(identified.namespace, identified.subject),
        )

        viewModel.onIntent(LogsIntent.Retry)
        settle()
        assertEquals(2, port.connections.size)
        assertEquals(LogsContent.LOADING, viewModel.state.value.content)
        port.latest(source()).apply {
            open()
            line("granted")
        }
        settle()
        assertEquals(listOf("granted"), viewModel.texts())
        assertTrue(viewModel.state.value.rows.any { it is LogRow.Marker && it.marker == LogMarker.Reconnected })
    }

    @Test
    fun aContainerThatHasNotStartedIsWaitingNotFailed() = runTest(dispatcher) {
        val viewModel = logs()
        port.latest(source()).fail(LogFailure.WaitingToStart("ContainerCreating"))
        settle()

        assertEquals(LogsContent.WAITING, viewModel.state.value.content)
        assertEquals(SourceCondition.WAITING, viewModel.item("api-1").condition)
        assertEquals(LogFailure.WaitingToStart("ContainerCreating"), viewModel.item("api-1").failure)
    }

    /** A pod that was evicted before its container started stays beside its replacement, whose image cannot be pulled. */
    @Test
    fun aFinishedPodDoesNotHideWhyItsReplacementWaits() = runTest(dispatcher) {
        harness.workloadWithPods("api-a", "api-b")
        val viewModel = logs(LogsHarness.workload)
        val keep = harness.session.resources.watchKeeps.last()
        val rows = listOf("api-a" to "Failed", "api-b" to "Pending").map { (name, phase) ->
            Fixtures.podRow(name).copy(kept = KeptFields.of(LogFixtures.pod(name, phase = phase).content, keep))
        }
        harness.session.resources.table(GroupKind.POD, NamespaceScope.Named("shop"), Selectors(labels = "app=api")).value =
            ListState.Ready(Fixtures.podTable(*rows.toTypedArray()))
        settle()
        port.latest(source("api-a")).fail(LogFailure.WaitingToStart("ContainerCreating"))
        port.latest(source("api-b")).fail(LogFailure.WaitingToStart("ImagePullBackOff"))
        settle()

        assertEquals(SourceCondition.COMPLETE, viewModel.item("api-a").condition)
        assertEquals(LogsContent.WAITING, viewModel.state.value.content)
        assertEquals(LogFailure.WaitingToStart("ImagePullBackOff"), viewModel.state.value.failure)
    }

    /** Right after a crash the previous log is not there yet: the screen says so and asks again on its own until it reads. */
    @Test
    fun aPreviousLogNotAvailableYetSaysSoAndReadsOnALaterAttempt() = runTest(dispatcher) {
        val limits = LogLimits()
        val viewModel = logs(options = LogOptions(previous = true), limits = limits)
        port.latest(source()).fail(LogFailure.PreviousNotAvailableYet)
        settle()

        val waiting = viewModel.state.value
        assertEquals(LogsContent.PREVIOUS_NOT_YET, waiting.content)
        assertTrue(waiting.retryingPrevious, "the screen says that it asks again")
        assertEquals(2, waiting.notYetMinutes, "five seconds times 24 attempts")
        assertEquals(SourceCondition.NOT_YET, viewModel.item("api-1").condition)
        assertNull(waiting.activity, "the words explain the wait, not the activity bar")

        advanceTimeBy(limits.notYetRetry)
        settle()
        assertEquals(2, port.connections.size)
        assertEquals(LogsContent.PREVIOUS_NOT_YET, viewModel.state.value.content, "no blink to loading during an attempt")
        port.latest(source()).apply {
            line("panic: nil map", at(1))
            end()
        }
        settle()

        assertEquals(LogsContent.LINES, viewModel.state.value.content)
        assertEquals(listOf("panic: nil map"), viewModel.texts())
        assertTrue(viewModel.state.value.rows.none { it is LogRow.Marker }, "automatic attempts leave no marker")
    }

    /** The automatic attempts end after their bound; Retry starts another round. */
    @Test
    fun theAutomaticAttemptsAreBoundedAndRetryAsksAgain() = runTest(dispatcher) {
        val limits = LogLimits(notYetRetry = 5.seconds, notYetRetries = 2)
        val viewModel = logs(options = LogOptions(previous = true), limits = limits)
        repeat(1 + limits.notYetRetries) {
            port.latest(source()).fail(LogFailure.PreviousNotAvailableYet)
            settle()
            advanceTimeBy(limits.notYetRetry)
        }
        advanceTimeBy(10.minutes)
        runCurrent()

        assertEquals(3, port.connections.size, "nothing more after the bound")
        val stopped = viewModel.state.value
        assertEquals(LogsContent.PREVIOUS_NOT_YET, stopped.content)
        assertFalse(stopped.retryingPrevious)
        assertEquals(SourceCondition.FAILED, viewModel.item("api-1").condition)

        viewModel.onIntent(LogsIntent.Retry)
        settle()
        assertEquals(4, port.connections.size)
        port.latest(source()).fail(LogFailure.PreviousNotAvailableYet)
        settle()
        assertTrue(viewModel.state.value.retryingPrevious, "Retry starts another bounded round")
    }

    /** The attempts run only while the screen is visible. */
    @Test
    fun theAutomaticAttemptsStopWithTheScreen() = runTest(dispatcher) {
        val viewModel = harness.viewModel(dispatcher, options = LogOptions(previous = true))
        val screen = show(viewModel)
        port.latest(source()).fail(LogFailure.PreviousNotAvailableYet)
        settle()

        // The streams outlive the screen by a few seconds, for a rotation; then the attempts stop with them.
        screen.cancel()
        advanceTimeBy(6.seconds)
        runCurrent()
        assertTrue(port.open.isEmpty())
        val stopped = port.connections.size
        advanceTimeBy(10.minutes)
        runCurrent()
        assertEquals(stopped, port.connections.size, "no attempt behind the user's back")
    }

    /** The current log of a container the runtime lost reads "cannot be read" once the few reconnects are spent. */
    @Test
    fun aCurrentLogTheNodeCannotHandOutFailsAfterAFewAttempts() = runTest(dispatcher) {
        val viewModel = logs(limits = LogLimits(maxReconnects = 1))
        port.latest(source()).fail(LogFailure.NotRetrievable)
        settle()
        assertEquals(SourceCondition.RECONNECTING, viewModel.item("api-1").condition)

        advanceTimeBy(5.seconds)
        port.latest(source()).fail(LogFailure.NotRetrievable)
        settle()
        assertEquals(LogsContent.FAILED, viewModel.state.value.content)
        assertEquals(LogFailure.NotRetrievable, viewModel.state.value.failure)
    }

    @Test
    fun theLineSheetKeepsItsLineWhenTheRingMovesOn() = runTest(dispatcher) {
        val viewModel = logs(limits = LogLimits(bufferLines = 3))
        port.latest(source()).apply {
            open()
            line("{\"msg\":\"first\"}", at(1))
        }
        settle()

        val line = viewModel.state.value.rows.single() as LogRow.Line
        viewModel.onIntent(LogsIntent.OpenLine(line))
        port.latest(source()).lines("b", "c", "d", "e")
        settle()

        assertEquals("{\"msg\":\"first\"}", viewModel.state.value.selected?.line?.text)
        assertFalse(viewModel.texts().contains("{\"msg\":\"first\"}"))
        viewModel.onIntent(LogsIntent.CloseLine)
        settle()
        assertNull(viewModel.state.value.selected)

        // A line that is being read is still on the screen then, and opens.
        viewModel.onIntent(LogsIntent.OpenLine(line))
        settle()
        assertEquals(line, viewModel.state.value.selected)
    }

    /** What the user chose survives process death through saved state; lines never enter it. */
    @Test
    fun savedStateKeepsTheChoicesAndNeverALine() = runTest(dispatcher) {
        harness.workloadWithPods("api-a", "api-b")
        val savedState = SavedStateHandle()
        val first = logs(LogsHarness.workload, savedState = savedState)
        port.latest(source("api-a")).apply {
            open()
            line("secret=hunter2", at(1))
        }
        settle()
        first.onIntent(LogsIntent.FilterChanged("hunter"))
        first.onIntent(LogsIntent.ToggleTimestamps)
        first.onIntent(LogsIntent.ToggleWrap(wrapping = true))
        first.onIntent(LogsIntent.Pause)
        first.onIntent(LogsIntent.ToggleSource(source("api-b")))
        settle()

        val saved = savedState.keys().associateWith { savedState.get<Any?>(it) }
        assertTrue(saved.values.none { it.toString().contains("hunter2") }, "saved state holds no line: $saved")

        val second = logs(LogsHarness.workload, savedState = savedState)
        val restored = second.state.value
        assertEquals("hunter", restored.filter)
        assertTrue(restored.timestamps)
        assertEquals(false, restored.wrap)
        assertFalse(restored.following)
        assertEquals(SourceCondition.HIDDEN, second.item("api-b").condition)
        assertNotNull(restored.sources.firstOrNull { it.source.pod == "api-a" && it.followed })
    }

    /** Restored after the process died: the route is there before the cluster list has loaded. */
    @Test
    fun theClusterIsNamedByItsCodeOnceTheListIsThereAndNeverByItsId() = runTest(dispatcher) {
        val saved = harness.clusters.clusters.value
        harness.clusters.clusters.value = emptyMap()
        val viewModel = harness.viewModel(dispatcher, label = null).also { show(it) }
        assertEquals(null, viewModel.state.value.cluster)
        harness.clusters.clusters.value = saved
        settle()
        assertEquals("LAB", viewModel.state.value.cluster)
    }
}
