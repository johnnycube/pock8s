package io.github.johnnycube.pock8s.data.kube

import app.cash.turbine.test
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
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
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KeptFields
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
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

    /** 0.5 design, section 3: a row keeps what a descriptor reads, with the object's identity and resourceVersion. */
    @Test
    fun aRowKeepsOnlyTheSubtreesItIsAskedForAndItsResourceVersion() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1")
        val keep = setOf(ObjectPath.of("status", "conditions"), ObjectPath.of("metadata", "labels"))
        rig.resources.watchTable(PODS, named, Selectors.None, keep).test {
            awaitItem()
            val row = assertIs<ListState.Ready>(awaitItem()).table.rows.single()
            assertEquals("1", row.resourceVersion)
            val kept = assertNotNull(row.kept)
            assertEquals(listOf("apiVersion", "kind", "metadata", "status"), kept.entries.map { it.name })
            assertEquals(listOf("labels"), (kept["metadata"] as FieldNode.Fields).entries.map { it.name })
            assertEquals(listOf("conditions"), (kept["status"] as FieldNode.Fields).entries.map { it.name })
            assertEquals(false, row.keptTooLarge)
            cancelAndIgnoreRemainingEvents()
        }
        // The informer is still shared, so this watch may start from its last Ready at once.
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            val ready = awaitItem().let { if (it is ListState.Syncing) awaitItem() else it }
            assertNull(assertIs<ListState.Ready>(ready).table.rows.single().kept)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A2 review L2: the JSON reduction and the domain's are one plan, so they keep the same for every path shape. */
    @Test
    fun theJsonReductionKeepsWhatTheDomainsKeeps() {
        val raw = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"a","labels":{"x":"1"}},"spec":{"size":3,"big":{"y":[1,2]}},""" +
                """"status":{"phase":"Running","conditions":[{"type":"Ready"}]}}""",
        ) as kotlinx.serialization.json.JsonObject
        val shapes = listOf(
            emptySet(),
            setOf(ObjectPath.of("status", "phase")),
            setOf(ObjectPath.of("status"), ObjectPath.of("status", "phase")),
            setOf(ObjectPath.of("spec", "size", "deeper")),
            setOf(ObjectPath(listOf(ObjectPath.Step.Index(0), ObjectPath.Step.Key("status")))),
            setOf(ObjectPath(listOf(ObjectPath.Step.Key("status"), ObjectPath.Step.Key("conditions"), ObjectPath.Step.Index(0)))),
            setOf(ObjectPath.of("missing", "field"), ObjectPath.of("metadata", "labels")),
        )
        for (keep in shapes) {
            assertEquals(KeptFields.of(Objects.fields(raw), keep), Objects.fields(Kept.of(raw, keep)), "keep $keep")
        }
    }

    /** A2 re-review, item 2: the gateway counts the kept JSON before it converts it, by the domain's count and cap. */
    @Test
    fun theKeptJsonCountsAsTheFieldsItWouldBecome() {
        val raw = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"a"},"spec":{"n":null,"on":true,"items":[1,[2,{"x":"y"}],{}]}}""",
        )
        assertEquals(KeptFields.nodes(Objects.node(raw), 1_000), Kept.nodes(raw, 1_000))
        for (limit in 0..12) assertEquals(KeptFields.nodes(Objects.node(raw), limit), Kept.nodes(raw, limit), "limit $limit")
        val wide = kotlinx.serialization.json.JsonArray(List(10_000) { kotlinx.serialization.json.JsonPrimitive(it) })
        assertEquals(KeptFields.MAX_NODES + 1, Kept.nodes(wide))
    }

    @Test
    fun aRowWhoseKeptPartIsTooLargeIsMarkedAndKeepsNothing() = runTest {
        val rig = Rig(this)
        val labels = (1..KeptFields.MAX_NODES).associate { "l$it" to "v" }
        rig.client.setTable(KubeResourcePort.collection(PODS, named), KubeTable(POD_COLUMNS, listOf(podRow(pod("web-1", labels = labels)))))
        rig.resources.watchTable(PODS, named, Selectors.None, setOf(ObjectPath.of("metadata", "labels"))).test {
            awaitItem()
            val row = assertIs<ListState.Ready>(awaitItem()).table.rows.single()
            assertNull(row.kept)
            assertTrue(row.keptTooLarge)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** 0.5 design, section 6: a Secret's row keeps nothing, whatever a descriptor asks to keep. */
    @Test
    fun aSecretRowKeepsNothingWhateverIsAsked() = runTest {
        val rig = Rig(this)
        rig.client.setTable(
            KubeResourcePort.collection(SECRETS, named),
            KubeTable(
                listOf(io.github.johnnycube.kubekmp.core.TableColumn("Name", "string")),
                listOf(
                    io.github.johnnycube.kubekmp.core.TableRow(
                        listOf(kotlinx.serialization.json.JsonPrimitive("db")),
                        KubeFixtures.secret("db"),
                    ),
                ),
            ),
        )
        rig.resources.watchTable(SECRETS, named, Selectors.None, setOf(ObjectPath.of("data"), ObjectPath.of("metadata"))).test {
            awaitItem()
            val row = assertIs<ListState.Ready>(awaitItem()).table.rows.single()
            assertNull(row.kept)
            assertEquals(false, row.keptTooLarge)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** 0.5 design, section 3: only a changed object's row is built again; the others are the very rows of before. */
    @Test
    fun anUnchangedRowIsNotBuiltAgainOnTheNextSnapshot() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1", "web-2")
        rig.resources.watchTable(PODS, named, Selectors.None, setOf(ObjectPath.of("status"))).test {
            awaitItem()
            val before = assertIs<ListState.Ready>(awaitItem()).table
            rig.client.awaitTableWatch().send(
                TableWatchEvent(POD_COLUMNS, WatchEvent.Modified(podRow(pod("web-1", restarts = 2, resourceVersion = "11")))),
            )
            val after = assertIs<ListState.Ready>(awaitItem()).table
            val unchanged = after.rows.single { it.ref.name == "web-2" }
            assertSame(before.rows.single { it.ref.name == "web-2" }, unchanged)
            assertEquals("11", after.rows.single { it.ref.name == "web-1" }.resourceVersion)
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

    /** The server refuses the watch of a list on screen: it is listed again at once and then at the interval, and stays readable. */
    @Test
    fun aKindThatCannotBeWatchedIsShownAndListedAgain() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1")
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            awaitItem()
            val shown = assertIs<ListState.Ready>(awaitItem())
            assertNull(shown.refreshEvery)
            rig.seedPods("web-1", "web-2")
            rig.client.awaitTableWatch().fail(KubeFixtures.apiError(405, "MethodNotAllowed"))
            assertEquals(ListState.Syncing(shown.table), awaitItem())
            val later = assertIs<ListState.Ready>(awaitItem())
            assertEquals(listOf("web-1", "web-2"), later.table.rows.map { it.ref.name })
            assertEquals(30.seconds, later.refreshEvery)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anAnswerPastTheLimitsKeepsTheLastTableAsStale() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1")
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            awaitItem()
            val table = assertIs<ListState.Ready>(awaitItem()).table
            rig.client.awaitTableWatch().fail(KubeException.Decode("too many values", overLimit = true))
            val stale = assertIs<ListState.Unreachable>(awaitItem())
            assertEquals(table, stale.stale)
            assertEquals(KubeFailures.OVER_LIMIT, stale.cause)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Without rows there is nothing stale to show, and "unreachable" would blame the connection. */
    @Test
    fun aFirstAnswerPastTheLimitsIsAFailure() = runTest {
        val rig = Rig(this)
        rig.client.failNext(Verb.LIST_TABLE, KubeException.Decode("too many values", overLimit = true))
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            assertEquals(ListState.Syncing(null), awaitItem())
            assertEquals(ListState.Failed(KubeFailures.OVER_LIMIT), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** kube-kmp's informer ends without an error when its client closes: the rows must not stay on screen as current. */
    @Test
    fun aClientThatClosesEndsTheListAsAClosedSession() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1")
        rig.resources.watchTable(PODS, named, Selectors.None).test {
            awaitItem()
            assertIs<ListState.Ready>(awaitItem())
            rig.client.awaitTableWatch().fail(KubeClientClosedException(maybeSent = true))
            assertEquals(ListState.Failed(KubeFailure.SessionClosed), awaitItem())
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

    /**
     * A2 review M2: the palette's preview keeps nothing while the list of the same kind keeps a descriptor's paths. Both
     * read one informer, one LIST and one WATCH, each with its own rows.
     */
    @Test
    fun watchesThatKeepDifferentPathsShareOneInformer() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1")
        val keep = setOf(ObjectPath.of("status", "phase"))
        val list = async { rig.resources.watchTable(PODS, named, Selectors.None, keep).first { it is ListState.Ready } }
        val preview = async { rig.resources.watchTable(PODS, named, Selectors.None).first { it is ListState.Ready } }
        val kept = assertIs<ListState.Ready>(list.await()).table.rows.single()
        val bare = assertIs<ListState.Ready>(preview.await()).table.rows.single()
        assertNotNull(kept.kept)
        assertNull(bare.kept, "a watch that keeps nothing gets no kept part from the other's builder")
        assertEquals(1, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
        assertEquals(1, rig.client.calls.count { it.verb == Verb.WATCH_TABLE })
    }

    /** A list opened before the catalog loads asks again with the descriptor's paths: no second LIST of the kind. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aListWhoseKeepChangesDoesNotListAgain() = runTest {
        val rig = Rig(this)
        rig.seedPods("web-1", "web-2")
        val keep = MutableStateFlow(emptySet<ObjectPath>())
        keep.flatMapLatest { rig.resources.watchTable(PODS, named, Selectors.None, it) }.test {
            assertIs<ListState.Ready>(awaitItem().let { if (it is ListState.Syncing) awaitItem() else it })
            keep.value = setOf(ObjectPath.of("status", "phase"))
            val again = assertIs<ListState.Ready>(awaitItem())
            assertTrue(again.table.rows.all { it.kept != null })
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(1, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
        assertEquals(1, rig.client.calls.count { it.verb == Verb.WATCH_TABLE })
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
            assertEquals(null, row.health.shown, "a Secret has no health")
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
