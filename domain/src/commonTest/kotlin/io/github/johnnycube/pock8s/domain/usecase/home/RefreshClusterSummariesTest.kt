package io.github.johnnycube.pock8s.domain.usecase.home

import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SummaryGap
import io.github.johnnycube.pock8s.domain.model.SummaryPolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSummaryStore
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeSummaryPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Observed
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.actAs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Backlog M7-1: what Home learns about a cluster, what that costs, and that one cluster never waits for another. */
@OptIn(ExperimentalCoroutinesApi::class)
class RefreshClusterSummariesTest {
    private val time = TestTime()
    private val a = Fixtures.cluster(id = "a", name = "a", code = "AAA")
    private val b = Fixtures.cluster(id = "b", name = "b", code = "BBB")
    private val c = Fixtures.cluster(id = "c", name = "c", code = "CCC")
    private val clusters = FakeClusterRepository(listOf(a, b, c))
    private val navigation = FakeNavigationStateStore()
    private val sessions = FakeClusterSessions()
    private val store = FakeClusterSummaryStore()
    private val policy =
        SummaryPolicy(reachTimeout = 4.seconds, readTimeout = 8.seconds, pageLimit = 500, maxAttention = 50, parallelReads = 2)
    private val refresh = RefreshClusterSummaries(sessions, clusters, navigation, store, time, time, policy)

    private fun port(id: ClusterId = a.id): FakeSummaryPort = sessions.session(id).summary

    private suspend fun summaryOf(id: ClusterId = a.id): ClusterSummary = (one(id) as Outcome.Success).value

    private suspend fun one(id: ClusterId = a.id): Outcome<ClusterSummary> = refresh(listOf(id)).toList().single().outcome

    private fun ClusterSummary.rows(): List<String> = attention.map { "${it.verdict.state} ${it.ref.label} ${it.verdict.reason}" }

    @Test
    fun aHealthyClusterCostsOneVersionRequestAndOneBoundedListPerKind() = runTest {
        port().objects[GroupKind.NODE] = listOf(Observed.node("n1"), Observed.node("n2"), Observed.node("n3"))
        port().objects[GroupKind.POD] = listOf(Observed.pod("api-1"), Observed.pod("api-2"))
        port().objects[GroupKind.DEPLOYMENT] = listOf(Observed.workload("api"))
        port().versionDelay = 31.milliseconds
        port().onAnswer = { time.advanceBy(31.milliseconds) }

        val summary = summaryOf()

        assertEquals("v1.34.2", summary.serverVersion)
        assertEquals(31.milliseconds, summary.latency)
        assertEquals(time.now(), summary.checkedAt)
        assertEquals(NodeCount(ready = 3, total = 3), summary.nodes)
        assertEquals(emptyList(), summary.attention)
        assertEquals(listOf(0, 0), listOf(summary.failed, summary.warnings))
        assertEquals(emptyList(), summary.gaps)
        assertEquals(HealthState.HEALTHY, summary.state)
        assertEquals(1, port().versionRequests)
        assertEquals(
            setOf(GroupKind.NODE, GroupKind.POD, GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)
                .map { FakeSummaryPort.Request(it, null, 500, notRunningOnly = false) }.toSet(),
            port().requests.toSet(),
        )
        assertEquals(5, port().requests.size, "no second page, no request per namespace")
        assertEquals(listOf(a.id), sessions.glanced)
        assertTrue(sessions.opened.isEmpty(), "Home opens no session")
    }

    @Test
    fun podsCountAsTheListsFailingAndWarningChipsCountThem() = runTest {
        port().objects[GroupKind.POD] = listOf(
            Observed.pod("api-ok"),
            Observed.pod("migrate-done", phase = "Succeeded"),
            Observed.pod("api-crash", waiting = "CrashLoopBackOff", restarts = 12),
            Observed.pod("cache-evicted", phase = "Failed", reason = "Evicted"),
            Observed.pod("batch-failed", phase = "Failed"),
            Observed.pod("big-pending", phase = "Pending", unschedulable = true),
            Observed.pod("api-starting", phase = "Pending"),
            Observed.pod("api-flapping", ready = false, restarts = 3),
        )

        val summary = summaryOf()

        assertEquals(
            setOf(
                "FAILED pod/api-crash CrashLoopBackOff",
                "FAILED pod/cache-evicted Evicted",
                "FAILED pod/batch-failed Error",
                "WARNING pod/big-pending Unschedulable",
                "WARNING pod/api-flapping NotReady",
            ),
            summary.rows().toSet(),
            "a completed pod of a Job and a pod that is still starting need no attention",
        )
        assertEquals(listOf(3, 2), listOf(summary.failed, summary.warnings))
        assertEquals(HealthState.FAILED, summary.state)
    }

    @Test
    fun workloadsBelowDesiredShowTheVerdictOfTheirDetail() = runTest {
        port().objects[GroupKind.DEPLOYMENT] = listOf(
            Observed.workload("ok"),
            Observed.workload("short", desired = 3, ready = 1),
            Observed.workload(
                "down",
                desired = 2,
                ready = 0,
                conditions = listOf(ConditionView("Available", "False", "MinimumReplicasUnavailable")),
            ),
            Observed.workload(
                "stuck",
                desired = 2,
                ready = 1,
                conditions = listOf(ConditionView("Progressing", "False", "ProgressDeadlineExceeded")),
            ),
            Observed.workload("zero", desired = 0, ready = 0),
            Observed.workload("paused", desired = 2, ready = 1, paused = true),
            Observed.workload("going", desired = 2, ready = 0, deleting = true),
        )
        port().objects[GroupKind.STATEFUL_SET] = listOf(Observed.workload("db", kind = GroupKind.STATEFUL_SET, desired = 3, ready = 2))
        port().objects[GroupKind.DAEMON_SET] = listOf(Observed.workload("agent", kind = GroupKind.DAEMON_SET, desired = 5, ready = 5))

        val summary = summaryOf()

        assertEquals(
            setOf(
                "FAILED deployment/stuck ProgressDeadlineExceeded",
                "WARNING deployment/down MinimumReplicasUnavailable",
                "PROGRESSING deployment/short 1/3 ready",
                "PROGRESSING statefulset/db 2/3 ready",
            ),
            summary.rows().toSet(),
            "scaled to zero, paused and being deleted are not below desired",
        )
        assertEquals(listOf(1, 1), listOf(summary.failed, summary.warnings))
    }

    /** Only a faulty or hostile server repeats an object; it is one row and counts once. */
    @Test
    fun anObjectGivenTwiceCountsOnce() = runTest {
        val crash = Observed.pod("api-crash", waiting = "CrashLoopBackOff", restarts = 12)
        port().objects[GroupKind.POD] = listOf(crash, Observed.pod("api-ok"), crash)
        port().objects[GroupKind.NODE] = listOf(Observed.node("n1", ready = "False"), Observed.node("n1", ready = "False"))

        val summary = summaryOf()

        assertEquals(setOf("FAILED pod/api-crash CrashLoopBackOff", "FAILED node/n1 NotReady"), summary.rows().toSet())
        assertEquals(2, summary.attention.size)
        assertEquals(2, summary.failed)
        assertEquals(NodeCount(ready = 0, total = 1), summary.nodes)
    }

    @Test
    fun aCordonedNodeIsReadyAndANodeThatStoppedReportingIsNot() = runTest {
        port().objects[GroupKind.NODE] = listOf(
            Observed.node("n1"),
            Observed.node("n2-cordoned", cordoned = true),
            Observed.node("n3-down", ready = "False"),
            Observed.node("n4-silent", ready = "Unknown"),
            Observed.node("n5-disk", pressure = "DiskPressure"),
        )

        val summary = summaryOf()

        assertEquals(NodeCount(ready = 3, total = 5), summary.nodes)
        assertEquals(
            listOf("FAILED node/n3-down NotReady", "WARNING node/n5-disk DiskPressure", "UNKNOWN node/n4-silent NodeStatusUnknown"),
            summary.rows(),
        )
        assertEquals(listOf(1, 1), listOf(summary.failed, summary.warnings))
    }

    @Test
    fun theFeedIsSortedBySeverityThenRecencyAndCappedWhileTheCountsStayWhole() = runTest {
        val now = Fixtures.Now
        port().objects[GroupKind.POD] = listOf(
            Observed.pod("old-crash", waiting = "CrashLoopBackOff", since = now - 3.minutes * 60),
            Observed.pod("new-crash", waiting = "CrashLoopBackOff", since = now - 2.minutes),
            Observed.pod("undated-crash", waiting = "CrashLoopBackOff", since = null),
            Observed.pod("pending", phase = "Pending", unschedulable = true, since = now - 1.minutes),
        )
        port().objects[GroupKind.DEPLOYMENT] = listOf(Observed.workload("short", desired = 2, ready = 1, since = now))

        assertEquals(
            listOf("pod/new-crash", "pod/old-crash", "pod/undated-crash", "pod/pending", "deployment/short"),
            summaryOf().attention.map { it.ref.label },
        )

        port().objects[GroupKind.POD] = (1..80).map { Observed.pod("crash-$it", waiting = "CrashLoopBackOff") } +
            (1..30).map { Observed.pod("pending-$it", phase = "Pending", unschedulable = true) }
        val capped = summaryOf()
        assertEquals(50, capped.attention.size)
        assertTrue(capped.attention.all { it.verdict.state == HealthState.FAILED }, "the cap keeps the most urgent")
        assertEquals(listOf(80, 30), listOf(capped.failed, capped.warnings))
    }

    @Test
    fun aSummaryIsKeptAsNumbersAndATimeOnly() = runTest {
        port().objects[GroupKind.NODE] = listOf(Observed.node("n1"), Observed.node("n2", ready = "False"))
        port().objects[GroupKind.POD] = listOf(Observed.pod("api-crash", waiting = "CrashLoopBackOff"))

        val summary = summaryOf()

        val kept = store.summaries.value.getValue(a.id)
        assertEquals(summary.lastKnown(), kept)
        assertEquals(
            listOf<Any?>(time.now(), "v1.34.2", NodeCount(1, 2), 2, 0, false),
            kept.run { listOf(checkedAt, serverVersion, nodes, failed, warnings, partial) },
        )
    }

    @Test
    fun anUnreachableClusterFailsCalmlyAndKeepsWhatWasKnown() = runTest {
        summaryOf()
        val known = store.summaries.value.getValue(a.id)
        time.advanceBy(14.minutes)
        port().version = Outcome.Failure(KubeFailure.Unreachable())

        assertEquals(Outcome.Failure(KubeFailure.Unreachable()), one())
        assertEquals(known, store.summaries.value.getValue(a.id), "a failed refresh overwrites nothing")
        assertEquals(5, port().requests.size, "no list is sent to a cluster that did not answer")
    }

    @Test
    fun aClusterThatNeverAnswersIsGivenUpAfterTheReachTimeout() = runTest {
        port().silent = true
        assertEquals(Outcome.Failure(KubeFailure.Timeout), one())
        assertEquals(4_000, currentTime)
        assertTrue(port().requests.isEmpty())
    }

    @Test
    fun anUnreachableClusterDoesNotBlockTheOthers() = runTest {
        port(a.id).silent = true
        port(b.id).objects[GroupKind.NODE] = listOf(Observed.node("n1"))
        port(c.id).version = Outcome.Failure(KubeFailure.Unreachable())
        val arrived = mutableListOf<Pair<String, Long>>()

        val job = launch { refresh(listOf(a.id, b.id, c.id)).collect { arrived += it.cluster.value to currentTime } }
        runCurrent()

        assertEquals(setOf("b" to 0L, "c" to 0L), arrived.toSet(), "b and c are done before a has given up")
        job.join()
        assertEquals("a" to 4_000L, arrived.last())
    }

    @Test
    fun aSlowListCostsItsOwnKindOnly() = runTest {
        port().objects[GroupKind.NODE] = listOf(Observed.node("n1"))
        port().objects[GroupKind.POD] = listOf(Observed.pod("api-crash", waiting = "CrashLoopBackOff"))
        port().objects[GroupKind.DEPLOYMENT] = listOf(Observed.workload("short", desired = 2, ready = 1))
        port().delays[GroupKind.POD] = 1.minutes

        val summary = summaryOf()

        assertEquals(8_000, currentTime, "the lists run side by side and each has the read timeout")
        assertEquals(NodeCount(1, 1), summary.nodes)
        assertEquals(listOf("deployment/short"), summary.attention.map { it.ref.label })
        assertEquals(listOf<SummaryGap>(SummaryGap.Failed(GroupKind.POD, KubeFailure.Timeout)), summary.gaps)
        assertTrue(store.summaries.value.getValue(a.id).partial)
    }

    @Test
    fun manyClustersReadAFewAtATimeButReachAllAtOnce() = runTest {
        listOf(a, b, c).forEach { port(it.id).delays[GroupKind.POD] = 1.seconds }
        val arrived = mutableListOf<Pair<String, Long>>()

        refresh(listOf(a.id, b.id, c.id)).collect { arrived += it.cluster.value to currentTime }

        assertEquals(listOf(1, 1, 1), listOf(a, b, c).map { port(it.id).versionRequests })
        assertEquals(listOf(1_000L, 1_000L, 2_000L), arrived.map { it.second }, "two clusters read at a time, the third after them")
    }

    @Test
    fun nothingIsReadWhileTheAppIsLocked() = runTest {
        sessions.disposeAll()
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), one())
        assertEquals(0, port().versionRequests)
    }

    @Test
    fun aClusterThatNeedsALoginOrATrustDecisionSaysSoAndIsNotContacted() = runTest {
        val identity = IdentityId("i1")
        val pinned = CaFingerprint("aa".repeat(32))
        val presented = CaFingerprint("bb".repeat(32))
        for (failure in listOf(
            KubeFailure.LoginRequired(identity),
            KubeFailure.ConsentRequired(identity, a.endpoint.origin, 1),
            KubeFailure.CaChanged(pinned, presented),
        )) {
            sessions.failures[a.id] = failure
            assertEquals(Outcome.Failure(failure), one())
        }
        assertEquals(0, port().versionRequests)
        // Found by the request itself: an expired refresh token, a certificate that changed since the pin.
        sessions.failures.clear()
        port().version = Outcome.Failure(KubeFailure.LoginRequired(identity))
        assertEquals(Outcome.Failure(KubeFailure.LoginRequired(identity)), one())
        assertTrue(port().requests.isEmpty())
    }

    @Test
    fun aNamespaceBoundUserGetsThatNamespaceAndIsToldWhatIsMissing() = runTest {
        navigation.saveClusterState(a.id, ClusterNavState(namespace = NamespaceScope.Named("shop")))
        sessions.session(a.id).actAs(AccessRoles.namespaceViewer, "shop")
        port().objects[GroupKind.NODE] = listOf(Observed.node("n1"))
        port().objects[GroupKind.POD] = listOf(
            Observed.pod("cart-crash", namespace = "shop", waiting = "CrashLoopBackOff"),
            Observed.pod("pay-crash", namespace = "payments", waiting = "CrashLoopBackOff"),
        )

        val summary = summaryOf()

        assertNull(summary.nodes, "nodes are not 0 of 0: they could not be read")
        assertEquals(listOf("pod/cart-crash"), summary.attention.map { it.ref.label })
        assertEquals(1, summary.failed)
        fun forbidden(group: String, resource: String) = KubeFailure.Forbidden(AccessQuery("list", group, resource), null)
        assertEquals(
            setOf(
                SummaryGap.Forbidden(GroupKind.NODE, forbidden("", "nodes")),
                SummaryGap.NamespaceOnly(GroupKind.POD, "shop", forbidden("", "pods")),
                SummaryGap.NamespaceOnly(GroupKind.DEPLOYMENT, "shop", forbidden("apps", "deployments")),
                SummaryGap.NamespaceOnly(GroupKind.STATEFUL_SET, "shop", forbidden("apps", "statefulsets")),
                SummaryGap.NamespaceOnly(GroupKind.DAEMON_SET, "shop", forbidden("apps", "daemonsets")),
            ),
            summary.gaps.toSet(),
        )
        assertEquals(9, port().requests.size, "five refused cluster-wide, four asked again in the namespace")
        assertTrue(store.summaries.value.getValue(a.id).partial)
    }

    @Test
    fun aNarrowRoleSeesPodsAndDeploymentsOfItsNamespaceOnly() = runTest {
        navigation.saveClusterState(a.id, ClusterNavState(namespace = NamespaceScope.Named("shop")))
        sessions.session(a.id).actAs(AccessRoles.narrow, "shop")
        port().objects[GroupKind.DEPLOYMENT] = listOf(Observed.workload("cart", desired = 2, ready = 1))

        val summary = summaryOf()

        assertEquals(listOf("deployment/cart"), summary.attention.map { it.ref.label })
        assertEquals(
            mapOf(
                GroupKind.NODE to "Forbidden",
                GroupKind.POD to "NamespaceOnly",
                GroupKind.DEPLOYMENT to "NamespaceOnly",
                GroupKind.STATEFUL_SET to "Forbidden",
                GroupKind.DAEMON_SET to "Forbidden",
            ),
            summary.gaps.associate { it.kind to it::class.simpleName },
        )
    }

    @Test
    fun theFallbackNamespaceIsTheRememberedOneThenTheKubeconfigsThenDefault() = runTest {
        val withDefault = Fixtures.cluster(id = "d", name = "d", code = "DDD", defaultNamespace = "team-a")
        clusters.save(withDefault)
        for ((id, expected) in listOf(a.id to "default", withDefault.id to "team-a")) {
            port(id).decide = { namespace, _ -> namespace != null }
            summaryOf(id)
            assertEquals(setOf(null, expected), port(id).requests.filter { it.kind == GroupKind.POD }.map { it.namespace }.toSet())
        }
        // "All namespaces" remembered is no namespace to fall back to.
        navigation.saveClusterState(withDefault.id, ClusterNavState(namespace = NamespaceScope.All))
        port(withDefault.id).requests.clear()
        summaryOf(withDefault.id)
        assertEquals(setOf(null, "team-a"), port(withDefault.id).requests.map { it.namespace }.toSet())
    }

    @Test
    fun aLargeClusterIsSampledAndSaysSo() = runTest {
        port().objects[GroupKind.POD] = (1..20_000).map { Observed.pod("api-$it") } +
            Observed.pod("late-crash", waiting = "CrashLoopBackOff") +
            Observed.pod("late-evicted", phase = "Failed", reason = "Evicted") +
            Observed.pod("late-pending", phase = "Pending", unschedulable = true)
        port().objects[GroupKind.DEPLOYMENT] = listOf(Observed.workload("late", desired = 3, ready = 2))

        val summary = summaryOf()

        assertEquals(
            listOf(
                FakeSummaryPort.Request(GroupKind.POD, null, 500, notRunningOnly = false),
                FakeSummaryPort.Request(GroupKind.POD, null, 500, notRunningOnly = true),
            ),
            port().requests.filter { it.kind == GroupKind.POD },
            "one page, then one page of the pods that are not running: never the whole cluster",
        )
        assertEquals(
            setOf("pod/late-evicted", "pod/late-pending", "deployment/late"),
            summary.attention.map { it.ref.label }.toSet(),
            "a crash loop beyond the page is a running pod; its workload below desired still shows",
        )
        assertEquals(
            listOf<SummaryGap>(SummaryGap.Truncated(GroupKind.POD, checked = 500, total = 20_003, notRunning = 2)),
            summary.gaps,
            "the page says how far it got, the not-running pods are counted on their own",
        )
    }

    @Test
    fun nodesBeyondOnePageHaveNoCount() = runTest {
        port().objects[GroupKind.NODE] = (1..600).map { Observed.node("node-$it") } + Observed.node("late", ready = "False")

        val summary = summaryOf()

        assertNull(summary.nodes, "500 of 601 would pass for the whole cluster")
        assertEquals(listOf<SummaryGap>(SummaryGap.Truncated(GroupKind.NODE, checked = 500, total = 601)), summary.gaps)
    }

    /** A lock or a renewal closed the session half way: the lists that were cut off are no answer, and none is kept. */
    @Test
    fun aSummaryCutShortByAClosedSessionIsNoAnswerAndOverwritesNothing() = runTest {
        val before = LastKnownSummary(Fixtures.Now, "v1.33.0", NodeCount(3, 3), failed = 2, warnings = 1)
        store.summaries.value = mapOf(a.id to before)
        port().failures[GroupKind.POD] = KubeFailure.SessionClosed

        assertEquals(Outcome.Failure(KubeFailure.SessionClosed), one())
        assertEquals(before, store.summaries.value[a.id], "the real counts stay")
    }

    @Test
    fun aClusterThatMayListNothingSaysSoAndIsNotKeptAsHealthy() = runTest {
        port().decide = { _, _ -> false }

        val summary = summaryOf()

        assertTrue(summary.readNothing)
        assertEquals(AttentionRules.kinds.toSet(), summary.gaps.map { it.kind }.toSet())
        assertNull(store.summaries.value[a.id], "no failures counted in nothing read is not a healthy cluster")
        port(b.id).decide = { namespace, _ -> namespace != null }
        assertFalse(summaryOf(b.id).readNothing, "one namespace read is something")
    }

    @Test
    fun anAnswerThatCannotBeKeptIsStillAnAnswerAndTheOthersGoOn() = runTest {
        store.failing += a.id

        val results = refresh(listOf(a.id, b.id)).toList().associate { it.cluster to it.outcome }

        assertIs<Outcome.Success<ClusterSummary>>(results[a.id])
        assertIs<Outcome.Success<ClusterSummary>>(results[b.id])
        assertEquals(setOf(b.id), store.summaries.value.keys)
    }

    @Test
    fun anUnknownClusterIsAFailureOfItsOwn() = runTest {
        assertIs<Outcome.Failure>(one(ClusterId("gone"))).let { assertEquals(KubeFailure.UnknownCluster(ClusterId("gone")), it.failure) }
    }
}
