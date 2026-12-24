package io.github.johnnycube.pock8s.feature.portforward

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortChoice
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import kotlin.time.Duration.Companion.seconds

/**
 * The start screen on the real guard, gate, registry and use cases. The registry's forwards check their deadline every
 * 30 seconds for as long as they run, so the scheduler is never run until idle.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PortForwardViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.vmScope(): CoroutineScope =
        CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))

    private fun TestScope.harness() = PortForwardHarness(testScheduler.timeSource, backgroundScope.coroutineContext)

    private fun TestScope.open(
        h: PortForwardHarness,
        route: Route.PortForward = h.route(),
        savedState: SavedStateHandle = SavedStateHandle(),
    ): PortForwardViewModel = PortForwardViewModel(route, h.useCases, h.navigator, savedState, vmScope())

    @Test
    fun aPodListsItsPortsAndForwardsTheFirstTcpOneOnALabClusterWithoutASheet() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        h.notifications.state = NotificationPermission.NOT_ASKED
        val vm = open(h)
        runCurrent()
        val ready = assertIs<ChoicesState.Ready>(vm.state.value.choices)
        assertEquals(listOf(PortChoice(8080, "http", "api", "TCP"), PortChoice(53, "dns", "api", "UDP")), ready.ports)
        assertEquals(0, vm.state.value.selected, "the first port that can be forwarded")
        assertEquals(AccessState.Unknown, vm.state.value.access)
        assertTrue(vm.state.value.canStart)

        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        val started = assertIs<StartStep.Started>(vm.state.value.step)
        assertEquals("http://127.0.0.1:41000", started.url)
        assertIs<PortForwardState.Active>(started.state)
        assertEquals(PortForwardTarget(PortForwardHarness.pod, 8080), h.port().opened.single().target)
        assertEquals(1, h.notifications.requests, "asked once, after the first forward that listens")

        // Stopped from the tray, or here: the screen follows the registry.
        vm.onIntent(PortForwardIntent.Stop)
        runCurrent()
        assertEquals(PortForwardState.Stopped(PortForwardStopReason.USER, 41000), (vm.state.value.step as StartStep.Started).state)
        assertTrue(vm.state.value.step.idle, "a forward that ended lets the user start another")
    }

    @Test
    fun theForwardOutlivesTheScreen() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val scope = vmScope()
        val vm = PortForwardViewModel(h.route(), h.useCases, h.navigator, SavedStateHandle(), scope)
        runCurrent()
        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        assertIs<StartStep.Started>(vm.state.value.step)
        scope.coroutineContext[Job]!!.cancel()
        runCurrent()
        assertTrue(h.forwards.entries.value.single().running, "leaving the screen keeps the forward")
        assertTrue(h.port().opened.single().isOpen)
    }

    @Test
    fun notificationsAreAskedOnlyWhileAndroidStillShowsItsDialog() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        h.notifications.state = NotificationPermission.DENIED_PERMANENTLY
        val vm = open(h)
        runCurrent()
        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        assertIs<StartStep.Started>(vm.state.value.step)
        assertEquals(0, h.notifications.requests)
        assertEquals(0, h.notifications.settingsOpened, "the tray offers the settings; the start does not open them unasked")
    }

    /** On production the window opens first, then the port in the pod is typed. */
    @Test
    fun onProductionTheWindowOpensFirstAndThenThePortIsTyped() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h, h.route(h.prod))
        runCurrent()
        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        val notice = assertIs<StartStep.NeedsWindow>(vm.state.value.step)
        assertEquals("PRD", notice.target.clusterCode)
        assertTrue(h.port(h.prod).tickets.isEmpty())

        vm.onIntent(PortForwardIntent.OpenWriteWindow)
        runCurrent()
        val confirm = assertIs<StartStep.Confirm>(vm.state.value.step)
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.PORT, "8080", true), confirm.friction)

        vm.onIntent(PortForwardIntent.Confirm(Confirmation.Typed("api-1")))
        runCurrent()
        assertIs<StartStep.Failed>(vm.state.value.step)
        assertTrue(h.port(h.prod).sent.isEmpty(), "the pod's name is not what production asks for")

        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        vm.onIntent(PortForwardIntent.Confirm(Confirmation.Typed("8080")))
        runCurrent()
        assertIs<StartStep.Started>(vm.state.value.step)
        assertEquals(1, h.port(h.prod).opened.size)
    }

    @Test
    fun aMissingPermissionDisablesStartAndSaysWhich() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        h.deny()
        val vm = open(h)
        runCurrent()
        val missing = assertIs<AccessState.Missing>(vm.state.value.access)
        assertTrue(missing.missing.query in ActionPermissions.forwarding(PortForwardHarness.pod), missing.toString())
        assertFalse(vm.state.value.canStart)
        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        assertEquals(StartStep.Editing, vm.state.value.step)
        assertTrue(h.port().tickets.isEmpty())
    }

    @Test
    fun aServiceForwardsToItsReadyPodAndKeepsTheServiceAndTheScheme() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h, h.route(ref = PortForwardHarness.service))
        runCurrent()
        val ready = assertIs<ChoicesState.Ready>(vm.state.value.choices)
        assertEquals(PortForwardHarness.pod, ready.pod)
        assertEquals(PortForwardHarness.service, ready.via)
        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        val started = assertIs<StartStep.Started>(vm.state.value.step)
        assertEquals("https://127.0.0.1:41000", started.url, "the service names its port https")
        val entry = h.forwards.entries.value.single()
        assertEquals(PortForwardHarness.service, entry.via)
        assertEquals(PortForwardTarget(PortForwardHarness.pod, 8443), entry.target)
    }

    @Test
    fun portsOutsideTheirRangesStartNothing() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        runCurrent()
        vm.onIntent(PortForwardIntent.CustomPort("70000"))
        assertEquals(null, vm.state.value.selected)
        assertTrue(vm.state.value.customPortInvalid)
        assertFalse(vm.state.value.canStart)
        vm.onIntent(PortForwardIntent.CustomPort("9090"))
        vm.onIntent(PortForwardIntent.LocalPort("80"))
        assertTrue(vm.state.value.localPortInvalid, "Android lets an app bind nothing below 1024")
        assertFalse(vm.state.value.canStart)
        vm.onIntent(PortForwardIntent.LocalPort("x18080"))
        assertEquals("18080", vm.state.value.localPort, "digits only")
        vm.onIntent(PortForwardIntent.SelectPort(1))
        assertFalse(vm.state.value.canStart, "UDP cannot be forwarded")
        vm.onIntent(PortForwardIntent.CustomPort("9090"))
        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        assertIs<StartStep.Started>(vm.state.value.step)
        assertEquals(PortForwardTarget(PortForwardHarness.pod, 9090, 18080), h.port().opened.single().target)
    }

    @Test
    fun aLocalPortInUseSaysSoAndLetsTheUserPickAnother() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        h.port().refusal = { target -> if (target.localPort == 18080) PortForwardFailure.LocalPortInUse(18080) else null }
        val vm = open(h)
        runCurrent()
        vm.onIntent(PortForwardIntent.LocalPort("18080"))
        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        assertEquals(StartStep.Failed(StartFailure.Forward(PortForwardFailure.LocalPortInUse(18080))), vm.state.value.step)
        assertTrue(h.forwards.entries.value.none { it.running })

        vm.onIntent(PortForwardIntent.LocalPort(""))
        vm.onIntent(PortForwardIntent.Start)
        runCurrent()
        assertIs<StartStep.Started>(vm.state.value.step)
    }

    /** A route restored after the process died starts nothing by itself; the inputs come back. */
    @Test
    fun aRestoredScreenKeepsItsInputsAndStartsNothing() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val saved = SavedStateHandle()
        val first = open(h, savedState = saved)
        runCurrent()
        first.onIntent(PortForwardIntent.CustomPort("9000"))
        first.onIntent(PortForwardIntent.LocalPort("19000"))

        val second = open(h, savedState = saved)
        runCurrent()
        assertEquals(null, second.state.value.selected)
        assertEquals("9000", second.state.value.customPort)
        assertEquals("19000", second.state.value.localPort)
        assertEquals(StartStep.Editing, second.state.value.step)
        assertTrue(h.port().tickets.isEmpty())
    }

    @Test
    fun aPodThatIsGoneSaysSoAndRetries() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val gone = PortForwardHarness.pod.copy(name = "gone")
        h.sessions.session(h.lab).resources.obj(gone).value = ObjectState.Deleted(null)
        val vm = open(h, h.route(h.lab, gone))
        runCurrent()
        assertIs<ChoicesState.Failed>(vm.state.value.choices)
        h.sessions.session(h.lab).resources.obj(gone).value = ObjectState.Ready(PortForwardHarness.podDetail.copy(ref = gone))
        vm.onIntent(PortForwardIntent.Retry)
        runCurrent()
        assertIs<ChoicesState.Ready>(vm.state.value.choices)
        vm.onIntent(PortForwardIntent.Back)
        assertEquals(Route.Detail(h.lab, PortForwardHarness.pod), h.navigator.stack.value.top)
    }

    /** Regression: the text alone was a dead end; the button beside it opens the phone's prompt. */
    @Test
    fun aClientKeyThatNeedsThePromptHasItsButton() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val failure = KubeFailure.ClientKeyNeedsAuthentication
        val pod = PortForwardHarness.pod.copy(name = "far")
        h.sessions.session(h.lab).resources.obj(pod).value = ObjectState.Failed(failure)
        val vm = open(h, h.route(h.lab, pod))
        runCurrent()
        val reason = assertIs<ChoicesState.Failed>(vm.state.value.choices).reason
        assertEquals(failure, toResolve(reason))
        vm.onIntent(PortForwardIntent.Resolve(failure))
        assertEquals(Route.ConfirmIdentity(h.lab), h.navigator.stack.value.top)
    }
}
