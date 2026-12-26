package io.github.johnnycube.pock8s.feature.events

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveEvents
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.ui.time.ageTicker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlin.time.Clock
import kotlin.time.Instant

/** The use cases of the event stream, provided by the app graph like the shell's; arguments and navigator per call. */
class EventsUseCases(
    val observeEvents: ObserveEvents,
    val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    val observeClusters: ObserveClusters,
) {
    fun viewModel(
        args: EventsArgs,
        navigator: Navigator,
        savedState: SavedStateHandle = SavedStateHandle(),
        clock: Clock = Clock.System,
        ages: Flow<Instant> = ageTicker(clock),
        computation: CoroutineDispatcher = Dispatchers.Default,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): EventsViewModel = EventsViewModel(
        args, observeEvents, requestLocalNetworkAccess, navigator, savedState, clock, ages, computation, scope,
        observeClusters.code(args.cluster, args.clusterLabel),
    )
}
