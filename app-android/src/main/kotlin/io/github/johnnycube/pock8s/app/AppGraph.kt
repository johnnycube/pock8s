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
import java.security.MessageDigest
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * Singletons of the app: clock, write windows, guard. Database, vault, cluster registry
 * and descriptor registry join as their adapters are built.
 */
@DependencyGraph(AppScope::class)
interface AppGraph {
    val actionGuard: ActionGuard
    val writeWindow: WriteWindow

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
