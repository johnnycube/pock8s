package io.github.johnnycube.pock8s.feature.access

import io.github.johnnycube.pock8s.domain.usecase.access.InvalidateAccess
import io.github.johnnycube.pock8s.domain.usecase.access.ObserveAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.navigation.Navigator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The use cases of My Access, provided by the app graph like the shell's; arguments and navigator per call. */
class AccessUseCases(
    val observeAccess: ObserveAccess,
    val invalidateAccess: InvalidateAccess,
    val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    val observeClusters: ObserveClusters,
) {
    fun viewModel(
        args: AccessArgs,
        navigator: Navigator,
        computation: CoroutineDispatcher = Dispatchers.Default,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): AccessViewModel = AccessViewModel(
        args,
        observeAccess,
        invalidateAccess,
        requestLocalNetworkAccess,
        navigator,
        computation,
        scope,
        observeClusters.code(args.cluster, args.clusterLabel),
    )
}
