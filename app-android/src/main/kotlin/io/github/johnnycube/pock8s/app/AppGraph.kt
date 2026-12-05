package io.github.johnnycube.pock8s.app

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.GraphExtension
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.di.ClusterScope
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveBrowseContext
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveHistory
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.browse.RecordPaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolvePaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.SetFavourite
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchCluster
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchKind
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import io.github.johnnycube.pock8s.feature.palette.PaletteUseCases
import io.github.johnnycube.pock8s.feature.shell.ShellUseCases
import java.security.MessageDigest
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * Singletons of the app: clock, write windows, guard, and the use cases of the shell and the palette. Database, vault,
 * cluster registry and descriptor registry join as their adapters are built; until then [AppEnvironment] supplies the
 * ports, per build type.
 */
@DependencyGraph(AppScope::class)
interface AppGraph {
    val actionGuard: ActionGuard
    val writeWindow: WriteWindow
    val shellUseCases: ShellUseCases
    val paletteUseCases: PaletteUseCases
    val unlockApp: UnlockApp
    val credentialVault: CredentialVault

    @Provides
    @SingleIn(AppScope::class)
    fun provideEnvironment(): AppEnvironment = Environments.create()

    @Provides
    fun provideClusterRepository(environment: AppEnvironment): ClusterRepository = environment.clusters

    @Provides
    fun provideNavigationStateStore(environment: AppEnvironment): NavigationStateStore = environment.navigation

    @Provides
    fun provideClusterSessions(environment: AppEnvironment): ClusterSessions = environment.sessions

    @Provides
    fun provideCredentialVault(environment: AppEnvironment): CredentialVault = environment.vault

    @Provides
    fun provideShellUseCases(
        observeBrowseContext: ObserveBrowseContext,
        observeClusters: ObserveClusters,
        observeNamespaces: ObserveNamespaces,
        observeKinds: ObserveKinds,
        observeHistory: ObserveHistory,
        switchCluster: SwitchCluster,
        switchNamespace: SwitchNamespace,
        switchKind: SwitchKind,
        setFavourite: SetFavourite,
    ): ShellUseCases = ShellUseCases(
        observeBrowseContext, observeClusters, observeNamespaces, observeKinds, observeHistory,
        switchCluster, switchNamespace, switchKind, setFavourite,
    )

    @Provides
    fun providePaletteUseCases(
        resolve: ResolvePaletteCommand,
        observeBrowseContext: ObserveBrowseContext,
        observeClusters: ObserveClusters,
        observeKinds: ObserveKinds,
        observeResourceList: ObserveResourceList,
        observeHistory: ObserveHistory,
        recordCommand: RecordPaletteCommand,
        setFavourite: SetFavourite,
        switchCluster: SwitchCluster,
        switchNamespace: SwitchNamespace,
        switchKind: SwitchKind,
    ): PaletteUseCases = PaletteUseCases(
        resolve, observeBrowseContext, observeClusters, observeKinds, observeResourceList, observeHistory,
        recordCommand, setFavourite, switchCluster, switchNamespace, switchKind,
    )

    @Provides
    @SingleIn(AppScope::class)
    fun provideClock(): Clock = Clock.System

    /** Monotonic time for idle timeouts and TTLs, which must not move when the user changes the device clock. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideTimeSource(): TimeSource.WithComparableMarks = TimeSource.Monotonic

    @Provides
    @SingleIn(AppScope::class)
    fun provideWriteWindow(): WriteWindow = WriteWindow()

    @Provides
    fun provideSha256(): Sha256 = Sha256 { input -> MessageDigest.getInstance("SHA-256").digest(input) }

    @Provides
    @SingleIn(AppScope::class)
    fun provideActionGuard(writeWindow: WriteWindow, sha256: Sha256): ActionGuard = ActionGuard(writeWindow, sha256)
}

/**
 * Created per active cluster. It will own the API client, watch caches, permission cache
 * and streaming sessions. Locking the app or removing the cluster disposes it and cancels
 * its coroutine scope.
 */
@GraphExtension(ClusterScope::class)
interface ClusterGraph {
    val clusterId: ClusterId

    @ContributesTo(AppScope::class)
    @GraphExtension.Factory
    interface Factory {
        fun createClusterGraph(@Provides clusterId: ClusterId): ClusterGraph
    }
}
