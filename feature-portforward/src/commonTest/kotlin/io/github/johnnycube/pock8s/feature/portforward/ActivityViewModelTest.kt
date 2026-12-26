package io.github.johnnycube.pock8s.feature.portforward

import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.PortForwardConnectionFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.last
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
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The activity tray on the real registry. Its clock ticks every second while anything runs: never run until idle. */
@OptIn(ExperimentalCoroutinesApi::class)
class ActivityViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.vmScope(): CoroutineScope =
        CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))

    private fun TestScope.harness() = PortForwardHarness(testScheduler.timeSource, backgroundScope.coroutineContext)

    private fun TestScope.tray(h: PortForwardHarness) = ActivityViewModel(h.useCases, scope = vmScope())

    private suspend fun PortForwardHarness.forward(target: PortForwardTarget = PortForwardTarget(PortForwardHarness.pod, 8080)): String =
        assertIs<PortForwardStart.Active>(useCases.start(lab, target, Confirmation.Implicit()).last()).id

    @Test
    fun aRunningForwardShowsWhereItGoesHowLongItRunsAndItsConnections() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val tray = tray(h)
        runCurrent()
        assertTrue(tray.state.value.rows.isEmpty())

        val id = h.forward()
        runCurrent()
        val row = tray.state.value.rows.single()
        assertEquals(id, row.id)
        assertEquals("LAB", row.clusterCode)
        assertEquals(Environment.LAB, row.environment)
        assertEquals("shop", row.namespace)
        assertEquals("api-1", row.pod)
        assertEquals(8080, row.podPort)
        assertEquals("http://127.0.0.1:41000", row.url)
        assertEquals(30.minutes, row.remaining)

        val forward = h.port().opened.single()
        forward.connect()
        forward.connect()
        forward.disconnect(PortForwardConnectionFailure.PORT_NOT_LISTENING)
        advanceTimeBy(65.seconds)
        runCurrent()
        val later = tray.state.value.rows.single()
        assertEquals(65.seconds, later.elapsed)
        assertEquals(30.minutes - 65.seconds, later.remaining)
        assertEquals(
            PortForwardState.Active(
                41000,
                PortForwardTraffic(active = 1, accepted = 2, failed = 1, PortForwardConnectionFailure.PORT_NOT_LISTENING),
            ),
            later.state,
        )
    }

    @Test
    fun stopEndsTheForwardAndDismissRemovesIt() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val tray = tray(h)
        val id = h.forward()
        runCurrent()
        tray.onIntent(ActivityIntent.Stop(id))
        runCurrent()
        val row = tray.state.value.rows.single()
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.USER, 41000), row.state)
        assertFalse(row.running)
        assertFalse(h.port().opened.single().isOpen, "nothing listens any more")

        tray.onIntent(ActivityIntent.Dismiss(id))
        runCurrent()
        assertTrue(tray.state.value.rows.isEmpty())
    }

    @Test
    fun aForwardThatFailedSaysWhyNewestFirst() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val tray = tray(h)
        val first = h.forward()
        val second = h.forward(PortForwardTarget(PortForwardHarness.pod, 9090))
        h.port().opened.first().fail(PortForwardFailure.PodNotRunning)
        runCurrent()
        assertEquals(listOf(second, first), tray.state.value.rows.map { it.id })
        assertEquals(PortForwardState.Failed(PortForwardFailure.PodNotRunning), tray.state.value.rows.last().state)
    }

    @Test
    fun withNotificationsOffTheTrayOffersToAllowThemOrTheSettings() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        h.notifications.state = NotificationPermission.NOT_ASKED
        h.notifications.answer = NotificationPermission.DENIED
        val tray = tray(h)
        assertFalse(tray.state.value.showNotificationNotice, "nothing to say while nothing is listed")
        h.forward()
        runCurrent()
        assertTrue(tray.state.value.showNotificationNotice)
        assertTrue(tray.state.value.notificationsAskable)

        tray.onIntent(ActivityIntent.AllowNotifications)
        runCurrent()
        assertEquals(1, h.notifications.requests)
        assertEquals(NotificationPermission.DENIED, tray.state.value.notifications)

        // The user turned them on in the system's settings and came back.
        h.notifications.state = NotificationPermission.DENIED_PERMANENTLY
        tray.onIntent(ActivityIntent.Refresh)
        assertFalse(tray.state.value.notificationsAskable)
        tray.onIntent(ActivityIntent.AllowNotifications)
        runCurrent()
        assertEquals(1, h.notifications.settingsOpened)
        h.notifications.state = NotificationPermission.GRANTED
        tray.onIntent(ActivityIntent.Refresh)
        assertFalse(tray.state.value.showNotificationNotice)
    }

    /** Before the clusters are read, and once the cluster was removed. */
    @Test
    fun aForwardOfAClusterThatIsNotKnownNamesNoneAndNeverItsId() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val tray = tray(h)
        h.forward()
        val saved = h.clusters.clusters.value
        h.clusters.clusters.value = emptyMap()
        runCurrent()
        assertEquals(null, tray.state.value.rows.single().clusterCode)
        h.clusters.clusters.value = saved
        runCurrent()
        assertEquals("LAB", tray.state.value.rows.single().clusterCode)
    }
}
