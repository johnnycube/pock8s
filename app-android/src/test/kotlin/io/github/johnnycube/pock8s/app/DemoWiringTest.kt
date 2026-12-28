package io.github.johnnycube.pock8s.app

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.data.demo.DemoActionLog
import io.github.johnnycube.pock8s.data.demo.DemoClusterRow
import io.github.johnnycube.pock8s.data.demo.DemoSessionFactory
import io.github.johnnycube.pock8s.data.demo.SystemLoopbackListeners
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * The demo cluster as the app's real graph wires it, the same in every build: in front of the graph's one gateway, on the graph's
 * one guard and one reveal authority, and left out of the action log. `DemoLeavesNothingBehindTest` (data-demo) uses the demo and
 * removes it again on the app's database, which does not open here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class DemoWiringTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val graph = createGraphFactory<AppGraph.Factory>().create(application)
    private val row = DemoClusterRow().addedAt(Clock.System.now())

    @Test
    fun `the demo stands in front of the graph's gateway, on its one guard and its one reveal authority`() {
        val factory = assertIs<DemoSessionFactory>(graph.clusterSessionFactory)
        // One for the app: it holds what was changed in the demo, and Home and the screens must see the same.
        assertSame(factory, graph.clusterSessionFactory)
        val sessions = assertIs<DefaultClusterSessions>(graph.clusterSessions)
        assertTrue(sessions.createsThrough(factory), "every session of the app is made by it")
        assertFalse(sessions.createsThrough(graph.kubeGateway.sessionFactory))
        assertTrue(factory.standsBefore(graph.kubeGateway.sessionFactory), "every other cluster goes to the graph's gateway")
        assertTrue(factory.takesOnlyTicketsOf(graph.actionGuard), "the demo changes only on the graph's guard's tickets")
        assertTrue(factory.takesOnlyGrantsOf(graph.secretReveals), "and shows Helm values only on the graph's grants")
        assertTrue(factory.listensThrough(SystemLoopbackListeners), "a port-forward listens on the system's loopback address")
        val second = TestWriteAuthority()
        assertFalse(factory.standsBefore(FakeClusterSessionFactory()))
        assertFalse(factory.takesOnlyTicketsOf(second.guard))
        assertFalse(factory.takesOnlyGrantsOf(second.secretReveals))
    }

    /** The id decides alone: a cluster with the demo's name and server is a real one. */
    @Test
    fun `a cluster that only looks like the demo is the gateway's`(): Unit = runBlocking {
        val twin = row.copy(profile = row.profile.copy(id = ClusterId("twin")))
        val demo = graph.clusterSessionFactory.create(row)
        val real = graph.clusterSessionFactory.create(twin)
        try {
            assertNotEquals(demo::class, real::class)
            assertEquals(graph.kubeGateway.sessionFactory.create(twin).also { it.close() }::class, real::class)
        } finally {
            demo.close()
            real.close()
        }
    }

    /** The ticket is refused before anything listens. */
    @Test
    fun `the demo forwards no port on a ticket of a second authority`(): Unit = runBlocking {
        val pod = demo { session -> session.table(GroupKind.POD).rows.first().ref }
        val second = TestWriteAuthority(clusters = FakeClusterRepository(listOf(row)))
        val forged = second.ticket(ClusterId.DEMO, PortForwardRequests.request(PortForwardTarget(pod, 8080)))
        assertEquals(PortForwardOpening.TicketRefused, demo { it.portForward.open(forged, this) })
    }

    /** The database does not open in this test, so an entry that reaches the store fails, and one that is dropped does not. */
    @Test
    fun `the graph's action log leaves the demo out and keeps every other cluster`(): Unit = runBlocking {
        val log = assertIs<DemoActionLog>(graph.actionLog)
        assertSame(log, graph.actionLog, "the write gate, the dry run and the export share it")
        log.append(Fixtures.actionLogEntry().copy(cluster = ClusterId.DEMO))
        assertFails { log.append(Fixtures.actionLogEntry()) }
    }

    /** The vault, the database, its key, the preferences and the caches all live under the app's data folder. */
    @Test
    fun `reading the demo writes no file`(): Unit = runBlocking {
        graph.clusterSessionFactory
        val before = files()
        demo { session ->
            session.discovery.refresh()
            for (kind in listOf(GroupKind.NODE, GroupKind.POD, GroupKind.DEPLOYMENT)) assertTrue(session.table(kind).rows.isNotEmpty())
            val pod = session.table(GroupKind.POD).rows.first { it.ref.namespace == "shop" }.ref
            session.resources.observe(pod).first()
            session.logs.stream(LogSource("shop", pod.name, "api"), LogRequest(follow = false)).toList()
        }
        assertEquals(before, files())
        File(application.filesDir, "control").apply { parentFile?.mkdirs() }.writeText("x")
        assertNotEquals(before, files(), "a file would have been seen")
    }

    private suspend fun <T> demo(use: suspend (ManagedClusterSession) -> T): T {
        val session = graph.clusterSessionFactory.create(row)
        return try {
            use(session)
        } finally {
            session.close()
        }
    }

    private suspend fun ClusterSession.table(kind: GroupKind): ResourceTable {
        val type = checkNotNull(assertIs<DiscoveryState.Ready>(discovery.catalog().first()).catalog.find(kind))
        return assertIs<ListState.Ready>(resources.watchTable(type, NamespaceScope.All, Selectors.None).first()).table
    }

    private fun files(): Map<String, String> = application.dataDir.walk().filter { it.isFile }
        .associate { it.relativeTo(application.dataDir).path to "${it.lastModified()} ${it.readBytes().contentHashCode()}" }
}
