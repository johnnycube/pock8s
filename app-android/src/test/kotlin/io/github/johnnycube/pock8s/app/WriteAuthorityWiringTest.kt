package io.github.johnnycube.pock8s.app

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The app has one write authority, and the real graph wires it so (review of 9 December 2026): one guard, which reads
 * cluster profiles from the graph's own repository, and whose tickets are the only ones the gateway's write and exec
 * ports send. A second guard or a gate on another repository would then get nothing past the ports or the guard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class WriteAuthorityWiringTest {
    private val graph = createGraphFactory<AppGraph.Factory>().create(ApplicationProvider.getApplicationContext<Application>())

    @Test
    fun `the graph has one guard, on its own repository and window, and the gateway's ports claim with it`() {
        val guard = graph.actionGuard
        assertSame(guard, graph.actionGuard)
        assertTrue(guard.readsProfilesFrom(graph.clusterRepository), "the guard reads the graph's repository")
        assertTrue(guard.checksWindow(graph.writeWindow), "the guard checks the graph's one window")
        assertTrue(graph.kubeGateway.claimsTicketsWith(guard), "the gateway's ports claim tickets with the graph's guard")
    }
}
