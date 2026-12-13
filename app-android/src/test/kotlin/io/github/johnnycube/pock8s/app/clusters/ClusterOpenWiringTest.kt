package io.github.johnnycube.pock8s.app.clusters

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Through the real graph: the app keeps one holder of another app's request, and the app lock drops it. A plain
 * `Application`, so no Keystore is needed (the unlock itself is `AppLockClusterOpenTest`'s, on fakes).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class ClusterOpenWiringTest {
    private val graph: AppGraph = createGraphFactory<AppGraph.Factory>().create(ApplicationProvider.getApplicationContext<Application>())
    private val request = OpenClusterRequest.of(listOf("https://k8s.example:6443"))

    @Test
    fun `one holder for the app`() {
        assertSame(graph.clusterOpenRequests, graph.clusterOpenRequests)
    }

    @Test
    fun `the app lock drops a request that came before it`() {
        val requests = graph.clusterOpenRequests
        requests.offer(request, inFront = false)
        requests.unlocked()
        assertNotNull(requests.current())
        graph.appLock.lockNow()
        requests.unlocked()
        assertNull(requests.current())
    }

    /** Review N1 of S5 through the graph: the app lock tells the holder of every trip to the background. */
    @Test
    fun `the app lock tells the holder that the app went to the background`() {
        val requests = graph.clusterOpenRequests
        requests.offer(request, inFront = false)
        graph.appLock.onBackground()
        requests.unlocked()
        assertTrue(assertNotNull(requests.current()).askFirst, "the trip to the background did not reach the request")
    }
}
