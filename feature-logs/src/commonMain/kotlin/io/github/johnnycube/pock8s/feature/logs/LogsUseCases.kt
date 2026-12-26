package io.github.johnnycube.pock8s.feature.logs

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.LogLimits
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.logs.FollowLogs
import io.github.johnnycube.pock8s.navigation.Navigator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The use cases of the log viewer, provided by the app graph like the other features'; arguments per screen. */
class LogsUseCases(
    val followLogs: FollowLogs,
    val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    val observeClusters: ObserveClusters,
) {
    fun viewModel(
        args: LogsArgs,
        navigator: Navigator,
        savedState: SavedStateHandle = SavedStateHandle(),
        limits: LogLimits = LogLimits(),
        computation: CoroutineDispatcher = Dispatchers.Default,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): LogsViewModel = LogsViewModel(
        args, followLogs, requestLocalNetworkAccess, navigator, savedState, limits, computation, scope,
        observeClusters.code(args.cluster, args.clusterLabel),
    )
}
