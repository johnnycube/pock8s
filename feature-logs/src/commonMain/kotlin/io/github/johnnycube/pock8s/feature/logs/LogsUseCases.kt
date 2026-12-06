package io.github.johnnycube.pock8s.feature.logs

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.LogLimits
import io.github.johnnycube.pock8s.domain.usecase.logs.FollowLogs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The use case of the log viewer, provided by the app graph like the other features'; arguments per screen. */
class LogsUseCases(val followLogs: FollowLogs) {
    fun viewModel(
        args: LogsArgs,
        savedState: SavedStateHandle = SavedStateHandle(),
        limits: LogLimits = LogLimits(),
        computation: CoroutineDispatcher = Dispatchers.Default,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): LogsViewModel = LogsViewModel(args, followLogs, savedState, limits, computation, scope)
}
