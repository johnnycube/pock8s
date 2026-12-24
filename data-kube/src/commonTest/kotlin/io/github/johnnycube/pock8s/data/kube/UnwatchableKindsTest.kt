package io.github.johnnycube.pock8s.data.kube

import app.cash.turbine.test
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeTable
import io.github.johnnycube.kubekmp.core.SizeLimit
import io.github.johnnycube.kubekmp.core.TableColumn
import io.github.johnnycube.kubekmp.core.TableRow
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.PODS
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.POD_COLUMNS
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.pod
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.podRow
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.MAX_SERVER_TEXT
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Kinds that the server lists but does not watch (owner's report, 23 December 2026: PodMetrics on a phone in a train
 * said "Reconnecting" and "Unreachable" for ever). metrics-server's discovery offers `get` and `list` only, and it answers
 * a watch with 405 MethodNotAllowed. The list must be listed at an interval, never watched, never shown as a lost
 * connection, and a 405 must be told as what it is.
 */
class UnwatchableKindsTest {
    private val pods = ObjectRef(GroupKind("metrics.k8s.io", "PodMetrics"), "team-a", "web-1")

    private class Rig(scope: TestScope, catalog: KindCatalog = CATALOG) {
        val client = FakeKubeClient()
        val time = TestTime()
        val discovery = FakeDiscoveryPort(DiscoveryState.Ready(catalog))
        val resources = KubeResourcePort(ClientHolder { client }, discovery, time, AuthContext.None, scope.backgroundScope)
    }

    private fun Rig.seedMetrics(vararg names: String) {
        client.setTable(
            KubeResourcePort.collection(POD_METRICS, NamespaceScope.Named("team-a")),
            KubeTable(METRICS_COLUMNS, names.map { metricsRow(it) }),
        )
    }

    @Test
    fun aKindWithoutWatchIsListedAtTheIntervalAndNeverWatched() = runTest {
        val rig = Rig(this)
        rig.seedMetrics("web-1", "web-2")
        val states = mutableListOf<ListState>()
        val job = launch { rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None).toList(states) }
        runCurrent()
        assertEquals(ListState.Syncing(null), states.first())
        val ready = assertIs<ListState.Ready>(states.last())
        assertEquals(listOf("web-1", "web-2"), ready.table.rows.map { it.ref.name })
        assertEquals(listOf("Name", "CPU", "Memory", "Window"), ready.table.columns.map { it.name })
        assertEquals(30.seconds, ready.refreshEvery)
        assertEquals(1, rig.client.calls.count { it.verb == Verb.LIST_TABLE })

        // A new number arrives with the next list, 30 s later, and nothing shows that the list ran.
        rig.seedMetrics("web-1", "web-2", "web-3")
        advanceTimeBy(30.seconds)
        runCurrent()
        assertEquals(2, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
        assertEquals(3, assertIs<ListState.Ready>(states.last()).table.rows.size)

        // Ten minutes on screen: one list per 30 s, and not one watch, relist storm or unreachable state.
        advanceTimeBy(10.minutes)
        runCurrent()
        job.cancel()
        assertEquals(22, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
        assertEquals(0, rig.client.calls.count { it.verb == Verb.WATCH_TABLE || it.verb == Verb.WATCH })
        assertTrue(states.none { it is ListState.Unreachable || it is ListState.Failed }, "$states")
        assertEquals(1, states.count { it is ListState.Syncing }, "a list at the interval is quiet: $states")
    }

    @Test
    fun aRefreshListsAtOnceAndShowsThatItRuns() = runTest {
        val rig = Rig(this)
        rig.seedMetrics("web-1")
        rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None).test {
            assertEquals(ListState.Syncing(null), awaitItem())
            val first = assertIs<ListState.Ready>(awaitItem())
            advanceTimeBy(5.seconds)
            rig.seedMetrics("web-1", "web-2")
            rig.resources.refresh(POD_METRICS, NAMED, Selectors.None)
            assertEquals(ListState.Syncing(first.table), awaitItem())
            assertEquals(2, assertIs<ListState.Ready>(awaitItem()).table.rows.size)
            assertEquals(2, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
            // Another kind's refresh lists nothing here.
            rig.resources.refresh(PODS, NAMED, Selectors.None)
            runCurrent()
            assertEquals(2, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * Between lists the connection fails: unreachable with the last rows, and the next list at the interval is the retry.
     * A denial is asked again at the interval too; a 405 waits for the user's refresh.
     */
    @Test
    fun aFailedListIsAskedAgainAtTheIntervalUnlessNoListCuresIt() = runTest {
        val rig = Rig(this)
        rig.seedMetrics("web-1")
        rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None).test {
            assertEquals(ListState.Syncing(null), awaitItem())
            val table = assertIs<ListState.Ready>(awaitItem()).table
            rig.client.failNext(Verb.LIST_TABLE, KubeFixtures.unreachable())
            advanceTimeBy(30.seconds)
            val lost = assertIs<ListState.Unreachable>(awaitItem())
            assertEquals(table, lost.stale)
            advanceTimeBy(30.seconds)
            assertIs<ListState.Ready>(awaitItem())

            rig.client.failNext(Verb.LIST_TABLE, KubeFailureException(KubeFailure.KeystoreUnavailable))
            advanceTimeBy(30.seconds)
            val silent = assertIs<ListState.Unreachable>(awaitItem())
            assertEquals(KubeFailure.KeystoreUnavailable, silent.cause)
            assertEquals(table, silent.stale)
            advanceTimeBy(30.seconds)
            assertIs<ListState.Ready>(awaitItem())

            rig.client.failNext(Verb.LIST_TABLE, KubeFixtures.apiError(403, "Forbidden"))
            advanceTimeBy(30.seconds)
            assertIs<ListState.Forbidden>(awaitItem())
            advanceTimeBy(30.seconds)
            assertIs<ListState.Ready>(awaitItem())

            rig.client.failNext(Verb.LIST_TABLE, METHOD_NOT_ALLOWED)
            advanceTimeBy(30.seconds)
            assertEquals(ListState.Failed(KubeFailure.NotAllowed("list", "PodMetrics", MESSAGE)), awaitItem())
            val lists = rig.client.calls.count { it.verb == Verb.LIST_TABLE }
            advanceTimeBy(5.minutes)
            expectNoEvents()
            assertEquals(lists, rig.client.calls.count { it.verb == Verb.LIST_TABLE }, "a 405 is not asked again by itself")
            rig.resources.refresh(POD_METRICS, NAMED, Selectors.None)
            assertIs<ListState.Syncing>(awaitItem())
            assertIs<ListState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * A failure no list cures waits for the user (review F1). Retry collects the list again while its shared flow still
     * runs (it stops five seconds after the last screen left): that must list again, not replay the failure it cached.
     */
    @Test
    fun aListThatFailedListsAgainWhenTheScreenCollectsItAgain() = runTest {
        val rig = Rig(this)
        rig.seedMetrics("web-1")
        rig.client.failNext(Verb.LIST_TABLE, KubeFixtures.apiError(400, "BadRequest", "bad"))
        rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None).test {
            assertIs<ListState.Syncing>(awaitItem())
            assertIs<ListState.Failed>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        advanceTimeBy(1.seconds)
        rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None).test {
            assertIs<ListState.Syncing>(awaitItem())
            assertEquals(listOf("web-1"), assertIs<ListState.Ready>(awaitItem()).table.rows.map { it.ref.name })
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(2, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
    }

    /**
     * An answer past the app's limits is no lost connection. With rows it leaves them as stale and is asked again at the
     * interval, since the collection may shrink; without any it says so and waits for the user.
     */
    @Test
    fun aListPastTheLimitsKeepsItsRowsOrSaysSo() = runTest {
        val tooMany = KubeException.Decode("too many values", overLimit = true)
        val rig = Rig(this)
        rig.seedMetrics("web-1")
        rig.client.failNext(Verb.LIST_TABLE, tooMany)
        rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None).test {
            assertEquals(ListState.Syncing(null), awaitItem())
            assertEquals(ListState.Failed(KubeFailures.OVER_LIMIT), awaitItem())
            advanceTimeBy(5.minutes)
            expectNoEvents()
            rig.resources.refresh(POD_METRICS, NAMED, Selectors.None)
            assertIs<ListState.Syncing>(awaitItem())
            val table = assertIs<ListState.Ready>(awaitItem()).table

            val tooLarge = KubeException.Transport(TransportFailure.ResponseTooLarge(SizeLimit.BODY, 1))
            for ((error, cause) in listOf(tooMany to KubeFailures.OVER_LIMIT, tooLarge to KubeFailures.TOO_LARGE)) {
                rig.client.failNext(Verb.LIST_TABLE, error)
                advanceTimeBy(30.seconds)
                val stale = assertIs<ListState.Unreachable>(awaitItem())
                assertEquals(table, stale.stale)
                assertEquals(cause, stale.cause)
                advanceTimeBy(30.seconds)
                assertIs<ListState.Ready>(awaitItem())
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The same for a detail (review F2): its Retry collects the object again, which must list again. */
    @Test
    fun aDetailThatFailedListsAgainWhenTheScreenCollectsItAgain() = runTest {
        val rig = Rig(this)
        rig.client.put(GroupVersionResource("metrics.k8s.io", "v1beta1", "pods"), metricsObject("web-1"))
        rig.client.failNext(Verb.LIST, KubeFixtures.apiError(404, "NotFound", "the server could not find the requested resource"))
        rig.resources.observe(pods).test {
            assertIs<ObjectState.Loading>(awaitItem())
            assertIs<ObjectState.Failed>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        advanceTimeBy(1.seconds)
        rig.resources.observe(pods).test {
            assertIs<ObjectState.Loading>(awaitItem())
            assertEquals("web-1", assertIs<ObjectState.Ready>(awaitItem()).detail.ref.name)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * A Retry lists again for every screen that shows the list, not only for the one that collected it again (review
     * N2): a second screen on the same list, and a table of another descriptor version that shares the same listing,
     * leave the failure too instead of keeping it until they are left.
     */
    @Test
    fun aRetryListsAgainForEveryScreenOnTheSameListing() = runTest {
        val rig = Rig(this)
        rig.seedMetrics("web-1")
        rig.client.failNext(Verb.LIST_TABLE, KubeFixtures.apiError(400, "BadRequest", "bad"))
        val kept = setOf(ObjectPath(listOf(ObjectPath.Step.Key("usage"))))
        val other = mutableListOf<ListState>()
        val otherVersion = mutableListOf<ListState>()
        launch { rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None).toList(other) }
        launch { rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None, kept).toList(otherVersion) }
        runCurrent()
        assertIs<ListState.Failed>(other.last())
        assertIs<ListState.Failed>(otherVersion.last())

        // The Retry of a third screen collects the list again.
        val retried = mutableListOf<ListState>()
        launch { rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None).toList(retried) }
        runCurrent()
        assertEquals(listOf("web-1"), assertIs<ListState.Ready>(retried.last()).table.rows.map { it.ref.name })
        assertEquals(listOf("web-1"), assertIs<ListState.Ready>(other.last()).table.rows.map { it.ref.name })
        assertEquals(listOf("web-1"), assertIs<ListState.Ready>(otherVersion.last()).table.rows.map { it.ref.name })
        assertEquals(2, rig.client.calls.count { it.verb == Verb.LIST_TABLE }, "one list for the failure, one for the Retry")
        coroutineContext.cancelChildren()
    }

    /** A server that does not render Tables answers with a plain list; kube-kmp makes a name-and-age table of it. */
    @Test
    fun aPlainListInsteadOfATableStillGivesRows() = runTest {
        val rig = Rig(this)
        rig.client.put(GroupVersionResource("metrics.k8s.io", "v1beta1", "pods"), metricsObject("web-1"))
        rig.resources.watchTable(POD_METRICS, NAMED, Selectors.None).test {
            awaitItem()
            val ready = assertIs<ListState.Ready>(awaitItem())
            assertEquals(listOf("web-1"), ready.table.rows.map { it.ref.name })
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * Discovery offers `watch`, the server refuses it with 405 after a list that worked. kube-kmp's informer would list
     * every minute by itself from there; it is ended, and the list goes on at the app's interval with the rows it had, at
     * once. Its lists would show as more than one per 30 s here.
     */
    @Test
    fun aWatchTheServerRefusesFallsBackToTheIntervalInsteadOfReconnecting() = runTest {
        val claimsWatch = POD_METRICS.copy(verbs = setOf("get", "list", "watch"))
        val rig = Rig(this, KindCatalog(listOf(claimsWatch)))
        rig.seedMetrics("web-1")
        rig.client.failNext(Verb.WATCH_TABLE, METHOD_NOT_ALLOWED)
        val states = mutableListOf<ListState>()
        val job = launch { rig.resources.watchTable(claimsWatch, NAMED, Selectors.None).toList(states) }
        runCurrent()
        advanceTimeBy(5.minutes)
        runCurrent()
        job.cancel()
        assertTrue(states.none { it is ListState.Unreachable || it is ListState.Failed }, "$states")
        assertEquals(30.seconds, assertIs<ListState.Ready>(states.last()).refreshEvery)
        assertEquals(1, rig.client.calls.count { it.verb == Verb.WATCH_TABLE }, "the refused watch is not asked again")
        // The informer's list, the fallback's first list at once, then one per 30 s.
        assertEquals(12, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
    }

    /** A kind without `list` (TokenReview, Binding): said so, and nothing is asked. */
    @Test
    fun aKindWithoutListIsNotAskedAndSaysSo() = runTest {
        val rig = Rig(this)
        rig.resources.watchTable(TOKEN_REVIEWS, NamespaceScope.ClusterWide, Selectors.None).test {
            assertEquals(ListState.Failed(KubeFailure.NotAllowed("list", "TokenReview")), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(emptyList(), rig.client.calls.map { it.verb })
    }

    /** The detail of such a kind is listed by name at the interval too, never watched. */
    @Test
    fun theDetailOfAKindWithoutWatchIsNotWatched() = runTest {
        val rig = Rig(this)
        rig.client.put(GroupVersionResource("metrics.k8s.io", "v1beta1", "pods"), metricsObject("web-1"))
        val states = mutableListOf<ObjectState>()
        val job = launch { rig.resources.observe(pods).toList(states) }
        runCurrent()
        advanceTimeBy(2.minutes)
        runCurrent()
        job.cancel()
        assertEquals("web-1", assertIs<ObjectState.Ready>(states.last()).detail.ref.name)
        assertTrue(states.none { it is ObjectState.Unreachable || it is ObjectState.Failed }, "$states")
        assertEquals(0, rig.client.calls.count { it.verb == Verb.WATCH || it.verb == Verb.WATCH_TABLE })
        assertEquals(5, rig.client.calls.count { it.verb == Verb.LIST })
    }

    /**
     * A 405 on the list of a watched collection (a server whose discovery offers more than it serves) is no lost
     * connection: the list stops asking and says what the server refused, instead of "Unreachable" with a reconnect for
     * ever.
     */
    @Test
    fun aRefusedListIsToldAsNotAllowedAndNotAskedAgain() = runTest {
        val rig = Rig(this, KubeFixtures.CATALOG)
        rig.client.failNext(Verb.LIST_TABLE, METHOD_NOT_ALLOWED)
        val states = mutableListOf<ListState>()
        val job = launch { rig.resources.watchTable(PODS, NAMED, Selectors.None).toList(states) }
        runCurrent()
        advanceTimeBy(5.minutes)
        runCurrent()
        job.cancel()
        assertEquals(ListState.Failed(KubeFailure.NotAllowed("list", "Pod", MESSAGE)), states.last())
        assertTrue(states.none { it is ListState.Unreachable }, "$states")
        assertEquals(1, rig.client.calls.count { it.verb == Verb.LIST_TABLE })
    }

    /** Any request answered with 405: its own failure, naming verb and resource, never a connection's. */
    @Test
    fun a405IsNotAllowedWithTheVerbAndTheResource() = runTest {
        val watch = RequestSubject("watch", "metrics.k8s.io", "pods", "team-a")
        val failure = KubeFailures.of(METHOD_NOT_ALLOWED, watch)
        assertEquals(KubeFailure.NotAllowed("watch", "pods.metrics.k8s.io", MESSAGE), failure)
        assertEquals(false, failure.isConnectivity)
        assertEquals(null, failure.resolution)
        assertEquals(
            KubeFailure.NotAllowed("list", "componentstatuses", MESSAGE),
            KubeFailures.of(METHOD_NOT_ALLOWED, RequestSubject("list", "", "componentstatuses", null)),
        )
        // The server's words are cut like those of every other answer.
        val long = assertIs<KubeFailure.NotAllowed>(KubeFailures.of(KubeFixtures.apiError(405, message = "x".repeat(5000)), watch))
        assertEquals(MAX_SERVER_TEXT, long.message?.length)
        // Without a subject, or for a write, a 405 keeps the server's own words and audit code (review F7).
        assertEquals(KubeFailure.Server(405, MESSAGE), KubeFailures.of(METHOD_NOT_ALLOWED))
        assertEquals(KubeFailure.Server(405, MESSAGE), KubeFailures.of(METHOD_NOT_ALLOWED, RequestSubject("create", "", "pods", "team-a")))
        // The screens name the kind.
        val list = KubeFailures.of(METHOD_NOT_ALLOWED, RequestSubject("list", "metrics.k8s.io", "pods", "team-a"))
        assertEquals(KubeFailure.NotAllowed("list", "PodMetrics", MESSAGE), Phases.named(list, "PodMetrics"))
        assertEquals(KubeFailure.NotAllowed("list", "pods.metrics.k8s.io", MESSAGE), Phases.named(list, null))
        // Other answers keep their own mapping.
        assertEquals(KubeFailure.Server(400, "denied"), KubeFailures.of(KubeFixtures.apiError(400), watch))
        assertEquals(KubeFailure.Unreachable(), Phases.named(KubeFailure.Unreachable(), "PodMetrics"))
    }

    @Test
    fun aWatchedKindStillWatches() = runTest {
        val rig = Rig(this, KubeFixtures.CATALOG)
        rig.client.setTable(
            KubeResourcePort.collection(PODS, NAMED),
            KubeTable(POD_COLUMNS, listOf(podRow(pod("web-1"))), resourceVersion = "3"),
        )
        rig.resources.watchTable(PODS, NAMED, Selectors.None).test {
            awaitItem()
            assertEquals(null, assertIs<ListState.Ready>(awaitItem()).refreshEvery)
            rig.client.awaitTableWatch()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private companion object {
        val NAMED = NamespaceScope.Named("team-a")
        const val MESSAGE = "watch is not supported on resources of kind pods.metrics.k8s.io"
        val METHOD_NOT_ALLOWED = KubeFixtures.apiError(405, "MethodNotAllowed", MESSAGE)

        /** As metrics-server's discovery says it: `get` and `list`, no `watch`. */
        val POD_METRICS = ResourceType(
            GroupVersionKind(GroupKind("metrics.k8s.io", "PodMetrics"), "v1beta1"),
            "pods",
            namespaced = true,
            verbs = setOf("get", "list"),
        )
        val TOKEN_REVIEWS = ResourceType(
            GroupVersionKind(GroupKind("authentication.k8s.io", "TokenReview"), "v1"),
            "tokenreviews",
            namespaced = false,
            verbs = setOf("create"),
        )
        val CATALOG = KindCatalog(listOf(PODS, POD_METRICS, TOKEN_REVIEWS))

        val METRICS_COLUMNS = listOf(
            TableColumn("Name", "string", "name"),
            TableColumn("CPU", "string"),
            TableColumn("Memory", "string"),
            TableColumn("Window", "string"),
        )

        fun metricsObject(name: String): KubeObject = KubeObject(
            buildJsonObject {
                put("apiVersion", "metrics.k8s.io/v1beta1")
                put("kind", "PodMetrics")
                putJsonObject("metadata") {
                    put("name", name)
                    put("namespace", "team-a")
                    put("creationTimestamp", "2026-12-23T08:00:00Z")
                }
                put("timestamp", "2026-12-23T08:00:00Z")
                put("window", "15s")
            },
        )

        fun metricsRow(name: String): TableRow = TableRow(
            listOf(JsonPrimitive(name), JsonPrimitive("2m"), JsonPrimitive("14Mi"), JsonPrimitive("15s")),
            metricsObject(name),
        )
    }
}
