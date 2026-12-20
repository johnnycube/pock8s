package io.github.johnnycube.pock8s.feature.portforward

import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardConnectionFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortChoice
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardChoices
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The start screen and the activity tray in each state, at compact, medium and expanded width, light and dark. */
class PortForwardScreenshotTest {
    private val pod = ObjectRef(GroupKind.POD, "shop", "api-7d9f8c6b5-x2kqp")
    private val service = ObjectRef(GroupKind.SERVICE, "shop", "api")
    private val ports = listOf(
        PortChoice(8080, "http", "api", "TCP"),
        PortChoice(9090, "metrics", "api", "TCP"),
        PortChoice(53, "dns", "dns-cache", "UDP"),
    )
    private val ready =
        PortForwardScreenState(ref = pod, choices = ChoicesState.Ready(pod, null, ports), selected = 0, access = AccessState.Unknown)

    private fun start(name: String, state: PortForwardScreenState, height: Int? = null) =
        ScreenshotMatrix.capture(name, height = height) { PortForwardScreen(state, onIntent = {}) }

    @Test
    fun choose() = start("portforward-choose", ready)

    @Test
    fun throughAService() = start(
        "portforward-service",
        PortForwardScreenState(
            ref = service,
            choices = ChoicesState.Ready(
                pod,
                service,
                listOf(PortChoice(8443, "https", null, "TCP", 443), PortChoice(null, "grpc", null, "TCP", 9000)),
            ),
            selected = 0,
            access = AccessState.Unknown,
        ),
    )

    @Test
    fun customPortInvalid() = start("portforward-invalid", ready.copy(selected = null, customPort = "70000", localPort = "80"))

    @Test
    fun missingPermission() = start(
        "portforward-denied",
        ready.copy(access = AccessState.Missing(MissingPermission(AccessQuery("create", "", "pods", "portforward", pod.name), "shop"))),
    )

    @Test
    fun confirmOnProduction() = start(
        "portforward-confirm",
        ready.copy(
            step = StartStep.Confirm(
                WriteTarget("PRD", "prod-eu", Environment.PRODUCTION, "shop", "Pod", listOf(pod.name)),
                Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.PORT, "8080", true),
                PortForwardTarget(pod, 8080),
            ),
        ),
    )

    @Test
    fun needsWindow() = start(
        "portforward-needs-window",
        ready.copy(step = StartStep.NeedsWindow(WriteTarget("PRD", "prod-eu", Environment.PRODUCTION, "shop", "Pod", listOf(pod.name)))),
    )

    @Test
    fun active() = start(
        "portforward-active",
        ready.copy(
            step = StartStep.Started("pf-1", 8080, "http://127.0.0.1:41873", PortForwardState.Active(41873, PortForwardTraffic(2, 5))),
        ),
    )

    @Test
    fun localPortInUse() = start(
        "portforward-failed",
        ready.copy(localPort = "8080", step = StartStep.Failed(StartFailure.Forward(PortForwardFailure.LocalPortInUse(8080)))),
    )

    @Test
    fun noReadyPod() = start(
        "portforward-no-ready-pod",
        PortForwardScreenState(ref = service, choices = ChoicesState.Failed(PortForwardChoices.Reason.NoReadyPod)),
    )

    @Test
    fun chooseLargeFont() = ScreenshotMatrix.captureLargeFont("portforward-choose") { PortForwardScreen(ready, onIntent = {}) }

    private fun row(
        id: String,
        state: PortForwardState,
        code: String = "LAB",
        environment: Environment = Environment.LAB,
        via: String? = null,
        podPort: Int = 8080,
    ) = ForwardRow(
        id = id,
        clusterCode = code,
        environment = environment,
        namespace = "shop",
        pod = pod.name,
        via = via,
        podPort = podPort,
        requestedLocalPort = 0,
        url = (state as? PortForwardState.Active)?.let { "http://127.0.0.1:${it.localPort}" },
        state = state,
        elapsed = if (state is PortForwardState.Active || state is PortForwardState.Connecting) 4.minutes + 12.seconds else 0.seconds,
        remaining = if (state is PortForwardState.Active || state is PortForwardState.Connecting) 25.minutes + 48.seconds else 0.seconds,
    )

    private val trayRows = listOf(
        row(
            "pf-3",
            PortForwardState.Active(41873, PortForwardTraffic(1, 4, 2, PortForwardConnectionFailure.PORT_NOT_LISTENING)),
            via = "api",
        ),
        row("pf-2", PortForwardState.Connecting, code = "PRD", environment = Environment.PRODUCTION, podPort = 5432),
        row("pf-1", PortForwardState.Stopped(PortForwardStopReason.LOCKED, 40211), code = "PRD", environment = Environment.PRODUCTION),
        row("pf-0", PortForwardState.Failed(PortForwardFailure.PodNotRunning), podPort = 9090),
    )

    private fun tray(name: String, state: ActivityScreenState, height: Int? = null) =
        ScreenshotMatrix.capture(name, height = height) { ActivityScreen(state, onIntent = {}) }

    @Test
    fun trayEmpty() = tray("activity-empty", ActivityScreenState())

    @Test
    fun trayForwards() = tray("activity-forwards", ActivityScreenState(trayRows), height = 1400)

    @Test
    fun trayNotificationsOff() = tray(
        "activity-notifications-off",
        ActivityScreenState(trayRows.take(1), NotificationPermission.DENIED_PERMANENTLY),
    )

    @Test
    fun trayLargeFont() = ScreenshotMatrix.captureLargeFont("activity-forwards") {
        ActivityScreen(ActivityScreenState(trayRows.take(2)), onIntent = {})
    }
}
