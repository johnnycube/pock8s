package io.github.johnnycube.pock8s.feature.helm

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.helm.DiffHelmRevisions
import io.github.johnnycube.pock8s.domain.usecase.helm.ListHelmReleases
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmHistory
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmRelease
import io.github.johnnycube.pock8s.domain.usecase.helm.RevealHelmValues
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSecretReveal
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.ui.time.ageTicker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The use cases of the Helm screens, provided by the app graph like the others; arguments, navigator and saved state
 * per call. All of them read: the screens send nothing to a cluster but reads, and no rollback.
 */
class HelmUseCases(
    val listHelmReleases: ListHelmReleases,
    val readHelmHistory: ReadHelmHistory,
    val readHelmRelease: ReadHelmRelease,
    val diffHelmRevisions: DiffHelmRevisions,
    /** The values behind a Secret's reveal: the verification for the storage Secret, then the read and the log line. */
    val requestSecretReveal: RequestSecretReveal,
    val revealHelmValues: RevealHelmValues,
    val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    val observeClusters: ObserveClusters,
) {
    fun listViewModel(
        args: HelmListArgs,
        navigator: Navigator,
        clock: Clock = Clock.System,
        ages: Flow<Instant> = ageTicker(clock),
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): HelmListViewModel = HelmListViewModel(
        args,
        listHelmReleases,
        readHelmRelease,
        requestLocalNetworkAccess,
        navigator,
        clock,
        ages,
        scope,
        observeClusters.code(args.cluster, args.clusterLabel),
    )

    fun releaseViewModel(
        args: HelmReleaseArgs,
        navigator: Navigator,
        savedState: SavedStateHandle = SavedStateHandle(),
        clock: Clock = Clock.System,
        ages: Flow<Instant> = ageTicker(clock),
        computation: CoroutineDispatcher = Dispatchers.Default,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        revealTicks: Flow<Unit> = HelmRevealSession.everySecond(),
    ): HelmReleaseViewModel = HelmReleaseViewModel(
        args,
        this,
        navigator,
        savedState,
        clock,
        ages,
        computation,
        scope,
        revealTicks,
    )
}
