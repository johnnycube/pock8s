package io.github.johnnycube.pock8s.data.kube

import app.cash.turbine.test
import io.github.johnnycube.kubekmp.core.KubeTable
import io.github.johnnycube.kubekmp.core.TableWatchEvent
import io.github.johnnycube.kubekmp.core.WatchEvent
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.PODS
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.POD_COLUMNS
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.SECRETS
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.pod
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.podRow
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

class ResourcePortTest {
    private val named = NamespaceScope.Named("team-a")

    private class Rig(scope: TestScope) {
        val client = FakeKubeClient()
        val time = TestTime()
        val discovery = FakeDiscoveryPort(DiscoveryState.Ready(KubeFixtures.CATALOG))
        val resources = KubeResourcePort(ClientHolder { client }, discovery, time, AuthContext.None, scope.backgroundScope)
    }

    private fun Rig.seedPods(vararg names: String) {
        client.setTable(
            KubeResourcePort.collection(PODS, NamespaceScope.Named("team-a")),
            KubeTable(POD_COLUMNS, names.map { podRow(pod(it)) }, resourceVersion = "10"),
        )
    }

    @Test
    fun aTableWatchBecomesRowsWithTypedCellsHealthAndOwners() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1", "web-2")
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            assertEquals(ListState.Syncing(null), awaitItem())
            val table = assertIs<ListState.Ready>(awaitItem()).table
            assertEquals(listOf("Name", "Ready", "Status", "Restarts", "Age"), table.columns.map { it.name })
            val row = table.rows.first()
            assertEquals(ObjectRef(GroupKind("", "Pod"), "team-a", "web-1"), row.ref)
            assertEquals("uid-web-1", row.key.value)
            assertEquals(CellValue.Integer(0), table.cell(row, "Restarts"))
            assertEquals(CellValue.Text("Running"), table.cell(row, "Status"))
            assertEquals(HealthState.HEALTHY, row.health.state)
            assertEquals(mapOf("app" to "web"), row.labels)
            assertEquals(Instant.parse("2026-12-01T08:00:00Z"), row.createdAt)
            assertEquals(
                listOf(OwnerRef(ObjectRef(GroupKind("apps", "ReplicaSet"), "team-a", "web-7d9f"), "uid-web-7d9f", controller = true)),
                row.owners,
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aChangeIsVisibleWithinOneSecond() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1")
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            awaitItem()
            assertIs<ListState.Ready>(awaitItem())
            val watch = rig.client.awaitTableWatch()
            val virtualStart = testScheduler.currentTime
            val wallStart = TimeSource.Monotonic.markNow()
            val restarted = pod("web-1", ready = false, restarts = 3, resourceVersion = "11")
            watch.send(TableWatchEvent(POD_COLUMNS, WatchEvent.Modified(podRow(restarted))))
            val changed = assertIs<ListState.Ready>(awaitItem()).table
            assertTrue(testScheduler.currentTime - virtualStart < 1_000, "no delay between event and state")
            assertTrue(wallStart.elapsedNow() < 1.seconds, "state within one second")
            assertEquals(CellValue.Integer(3), changed.cell(changed.rows.single(), "Restarts"))
            assertEquals(HealthState.WARNING, changed.rows.single().health.state)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aForbiddenListNamesTheMissingPermissionAndRecoversWhenGranted() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1")
        rig.client.failNext(Verb.LIST_TABLE, KubeFixtures.apiError(403, "Forbidden"))
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            assertEquals(ListState.Syncing(null), awaitItem())
            assertEquals(ListState.Forbidden(KubeFailure.Forbidden(AccessQuery("list", "", "pods"), "team-a")), awaitItem())
            // The informer retries after its parked delay; a granted permission shows the list without a reload.
            assertIs<ListState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aDisconnectKeepsTheLastTableAsStaleWithTheTimeItWasLost() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1", "web-2")
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            awaitItem()
            val table = assertIs<ListState.Ready>(awaitItem()).table
            val lostAt = rig.time.now()
            rig.client.awaitTableWatch().fail(KubeFixtures.unreachable())
            val unreachable = assertIs<ListState.Unreachable>(awaitItem())
            assertEquals(table, unreachable.stale)
            assertEquals(lostAt, unreachable.since)
            assertEquals(KubeFailure.Unreachable(), unreachable.cause)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aChangedCaReplacesTheListInsteadOfShowingItStale() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1")
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            awaitItem()
            awaitItem()
            val presented = listOf(KubeFixtures.sha(2), KubeFixtures.sha(3))
            rig.client.awaitTableWatch().fail(KubeFixtures.caChanged(presented))
            assertIs<ListState.Failed>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun collectorsOfTheSameListShareOneInformer() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1")
        val first = launch { rig.resources.watchTable(PODS, named, Selectors.None).first { it is ListState.Ready } }
        val second = launch { rig.resources.watchTable(PODS, named, Selectors.None).first { it is ListState.Ready } }
        first.join()
        second.join()
        assertEquals(1, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
    }

    @Test
    fun secretsAreListedFromMetadataOnly() = runTest {
        val rig = Rig(this)
        val metadataOnly = KubeFixtures.secret("db").let { secret ->
            io.github.johnnycube.kubekmp.core.KubeObject(
                kotlinx.serialization.json.JsonObject(mapOf("metadata" to secret.raw.getValue("metadata"))),
            )
        }
        rig.client.setTable(
            KubeResourcePort.collection(SECRETS, named),
            KubeTable(
                listOf(io.github.johnnycube.kubekmp.core.TableColumn("Name", "string")),
                listOf(io.github.johnnycube.kubekmp.core.TableRow(listOf(kotlinx.serialization.json.JsonPrimitive("db")), metadataOnly)),
            ),
        )
        rig.resources.watchTable(SECRETS, named, Selectors.None).test {
            awaitItem()
            val row = assertIs<ListState.Ready>(awaitItem()).table.rows.single()
            assertEquals(HealthState.UNKNOWN, row.health.state)
            cancelAndIgnoreRemainingEvents()
        }
        val list = rig.client.calls.first { it.verb == Verb.LIST_TABLE }
        assertTrue("includeObject=Metadata" in list.path, list.path)
    }

    @Test
    fun aSessionWithoutAClientReportsWhyInsteadOfFailingTheFlow() = runTest {
        val resources = KubeResourcePort(
            ClientHolder { throw KubeFailureException(KubeFailure.VaultLocked) },
            FakeDiscoveryPort(DiscoveryState.Ready(KubeFixtures.CATALOG)),
            TestTime(),
            AuthContext.None,
            backgroundScope,
        )
        resources.watchTable(PODS, named, Selectors.None).test {
            assertEquals(ListState.Failed(KubeFailure.VaultLocked), awaitItem())
            runCurrent()
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
        assertNull(null)
    }
}
