package io.github.johnnycube.pock8s.feature.terminal

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.navigation.Navigator

/** The use cases of the terminal, from the app's graph. */
class TerminalUseCases(
    val planWrite: PlanWrite,
    val requestWriteWindow: RequestWriteWindow,
    val openExecSession: OpenExecSession,
    val observeClusters: ObserveClusters,
) {
    fun viewModel(args: TerminalArgs, navigator: Navigator, savedState: SavedStateHandle = SavedStateHandle()): TerminalViewModel =
        TerminalViewModel(
            args,
            planWrite,
            requestWriteWindow,
            openExecSession,
            navigator,
            savedState,
            clusterCode = observeClusters.code(args.cluster, args.clusterLabel),
        )
}
