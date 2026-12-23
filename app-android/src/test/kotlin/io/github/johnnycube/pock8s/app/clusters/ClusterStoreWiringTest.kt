package io.github.johnnycube.pock8s.app.clusters

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The import, the removal and the sweep after an unlock share one store, so one lock. With a store each, a sweep between an import's parts
 * would delete the credential of a cluster whose row comes a moment later.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class ClusterStoreWiringTest {
    private val graph: AppGraph = createGraphFactory<AppGraph.Factory>().create(ApplicationProvider.getApplicationContext<Application>())

    @Test
    fun `the import, the removal and the sweep share one store on the graph's vault and repositories`() {
        val store = graph.clusterStore
        assertSame(store, graph.clusterStore)
        assertTrue(graph.importKubeconfig.storesThrough(store), "the import stores through it")
        assertTrue(graph.removeCluster.removesThrough(store), "the removal goes through it")
        assertTrue(graph.appLock.runsAfterUnlock(graph.sweepAfterUnlock::invoke), "the lock sweeps after the unlock")
        assertTrue(graph.sweepAfterUnlock.sweepsThrough(store), "through it")
        assertTrue(store.keeps(graph.clusterRepository, graph.identityRepository, graph.credentialVault))

        // The checks tell another store apart.
        val other = ClusterStore(graph.clusterRepository, graph.identityRepository, graph.identityConsentStore, graph.credentialVault)
        assertFalse(graph.importKubeconfig.storesThrough(other))
        assertFalse(graph.removeCluster.removesThrough(other))
        assertFalse(graph.sweepAfterUnlock.sweepsThrough(other))
        assertFalse(graph.appLock.runsAfterUnlock(store::removeLeftBehind), "never the sweep alone: it must ask the database first")
    }
}
