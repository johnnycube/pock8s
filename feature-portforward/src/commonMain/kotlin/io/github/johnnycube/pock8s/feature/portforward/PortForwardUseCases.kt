package io.github.johnnycube.pock8s.feature.portforward

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.portforward.CheckForwardNotifications
import io.github.johnnycube.pock8s.domain.usecase.portforward.DismissPortForward
import io.github.johnnycube.pock8s.domain.usecase.portforward.ObservePortForwards
import io.github.johnnycube.pock8s.domain.usecase.portforward.RequestForwardNotifications
import io.github.johnnycube.pock8s.domain.usecase.portforward.ResolvePortForwardChoices
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import io.github.johnnycube.pock8s.domain.usecase.portforward.StopPortForward
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route

/** The use cases of the start screen and the activity tray, from the app's graph. */
class PortForwardUseCases(
    val resolve: ResolvePortForwardChoices,
    val planWrite: PlanWrite,
    val requestWriteWindow: RequestWriteWindow,
    val start: StartPortForward,
    val observe: ObservePortForwards,
    val stop: StopPortForward,
    val dismiss: DismissPortForward,
    val checkAccess: CheckAccess,
    val observeClusters: ObserveClusters,
    val checkNotifications: CheckForwardNotifications,
    val requestNotifications: RequestForwardNotifications,
) {
    fun viewModel(route: Route.PortForward, navigator: Navigator, savedState: SavedStateHandle = SavedStateHandle()): PortForwardViewModel =
        PortForwardViewModel(route, this, navigator, savedState)

    fun activityViewModel(): ActivityViewModel = ActivityViewModel(this)
}
