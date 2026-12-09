package io.github.johnnycube.pock8s.domain.usecase.portforward

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.forward.PortForwardEntry
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.port.NotificationAccess
import kotlinx.coroutines.flow.StateFlow

/** Every forward of the app, running or ended and not dismissed: the activity tray and the dock's badge. */
@Inject
class ObservePortForwards(private val forwards: PortForwards) {
    operator fun invoke(): StateFlow<List<PortForwardEntry>> = forwards.entries
}

/** Stop in the tray. The notification's Stop calls the registry the same way. */
@Inject
class StopPortForward(private val forwards: PortForwards) {
    operator fun invoke(id: String) {
        forwards.stop(id, PortForwardStopReason.USER)
    }
}

/** Removes an ended forward from the tray. */
@Inject
class DismissPortForward(private val forwards: PortForwards) {
    operator fun invoke(id: String) {
        forwards.dismiss(id)
    }
}

/** Whether the notification of the forwards can show, so the tray can say when it cannot. */
@Inject
class CheckForwardNotifications(private val access: NotificationAccess) {
    operator fun invoke(): NotificationPermission = access.permission()
}

/**
 * Asks for notifications: the system dialog while Android still shows it, the app's settings after the final denial or
 * when the user turned them off there. Returns the permission afterwards.
 */
@Inject
class RequestForwardNotifications(private val access: NotificationAccess) {
    suspend operator fun invoke(): NotificationPermission = when (access.permission()) {
        NotificationPermission.GRANTED -> NotificationPermission.GRANTED
        NotificationPermission.NOT_ASKED, NotificationPermission.DENIED -> access.request()
        NotificationPermission.DENIED_PERMANENTLY, NotificationPermission.BLOCKED -> access.openSettings()
    }
}
