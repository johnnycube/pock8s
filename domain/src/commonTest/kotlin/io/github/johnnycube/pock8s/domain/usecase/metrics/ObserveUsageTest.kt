package io.github.johnnycube.pock8s.domain.usecase.metrics

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeMetrics
import io.github.johnnycube.pock8s.domain.testing.FakeMetricsDecoder
import io.github.johnnycube.pock8s.domain.testing.FakeMetricsPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

private val cluster = Fixtures.cluster().id
private val start = Instant.parse("2026-12-23T10:00:00Z")
private const val CORE = 1_000_000_000L
private const val MI = 1024L * 1024

/**
 * metrics-server's "top" (M7-3): detection from discovery, reads only while collected, the states that are never zero,
 * the permission asked first, the stale values kept, the history and the lock.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveUsageTest {
    private val sessions = FakeClusterSessions()
    private val session = sessions.session(cluster)
    private val metrics: FakeMetricsPort = session.metrics

    private fun TestScope.observe(): Pair<ObserveUsage, MetricsHistory> {
        val clock = object : Clock {
            override fun now(): Instant = start + testScheduler.currentTime.milliseconds
        }
        val history = MetricsHistory(sessions, backgroundScope)
        return ObserveUsage(sessions, FakeMetricsDecoder(), history, clock) to history
    }

    private fun served() {
        session.discovery.ready(FakeMetrics.catalog)
        session.access.decide = { _, _ -> true }
    }

    @Test
    fun nodesAreReadAgainEveryIntervalWhileCollected() = runTest {
        served()
        metrics.nodes = Outcome.Success(FakeMetrics.payload(FakeMetrics.node("n1", CORE / 4, 512 * MI)))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            assertEquals(UsageState.Loading, awaitItem())
            val first = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(Usage(CORE / 4, 512 * MI), first.usage[UsageKey(GroupKind.NODE, null, "n1")])
            assertEquals(start, first.readAt)
            assertTrue(first.history.isEmpty(), "a list has no sparkline")
            metrics.nodes = Outcome.Success(FakeMetrics.payload(FakeMetrics.node("n1", CORE / 2, 600 * MI)))
            val second = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(start + MetricsLimits.POLL_INTERVAL, second.readAt)
            assertEquals(Usage(CORE / 2, 600 * MI), second.usage.values.single())
            cancelAndIgnoreRemainingEvents()
        }
        val reads = metrics.calls.count { it == "nodes" }
        testScheduler.advanceTimeBy(MetricsLimits.POLL_INTERVAL * 3)
        assertEquals(reads, metrics.calls.count { it == "nodes" }, "nothing is read once nobody collects")
    }

    @Test
    fun aClusterWithoutMetricsServerSaysSoAndReadsNoMetrics() = runTest {
        session.discovery.ready(Fixtures.catalog)
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pods("shop")).test {
            assertEquals(UsageState.Loading, awaitItem())
            assertEquals(UsageState.Unavailable(MetricsUnavailable.NOT_SERVED), awaitItem())
            expectNoEvents()
        }
        assertEquals(listOf("apiservice"), metrics.calls, "only the APIService, which is not there (404)")
    }

    @Test
    fun anApiServiceThatNeverAnsweredIsNotAvailableWithItsReasonNotNotInstalled() = runTest {
        // An API server may leave a group it never reached out of discovery: the APIService says why.
        session.discovery.ready(Fixtures.catalog)
        metrics.apiService =
            Outcome.Success(FakeMetrics.apiService(false, "FailedDiscoveryCheck", "failing or missing response from https://10.43.0.9"))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            assertEquals(UsageState.Loading, awaitItem())
            assertEquals(
                UsageState.Unavailable(
                    MetricsUnavailable.NOT_AVAILABLE,
                    "FailedDiscoveryCheck: failing or missing response from https://10.43.0.9",
                ),
                awaitItem(),
            )
            expectNoEvents()
        }
        assertEquals(listOf("apiservice"), metrics.calls)
    }

    @Test
    fun aStaleApiServiceIsUnavailableWithItsReasonNeverZero() = runTest {
        session.discovery.ready(FakeMetrics.catalog.copy(staleGroupVersions = setOf("metrics.k8s.io/v1beta1")))
        metrics.apiService = Outcome.Success(FakeMetrics.apiService(false, "FailedDiscoveryCheck", "no response from https://10.43.0.9"))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            assertEquals(UsageState.Loading, awaitItem())
            assertEquals(
                UsageState.Unavailable(MetricsUnavailable.STALE, "FailedDiscoveryCheck: no response from https://10.43.0.9"),
                awaitItem(),
            )
            expectNoEvents()
        }
        assertEquals(listOf("apiservice"), metrics.calls)
    }

    @Test
    fun aFailedDiscoveryOfTheGroupIsUnavailable() = runTest {
        session.discovery.ready(FakeMetrics.catalog.copy(failedGroups = setOf(MetricsLimits.GROUP)))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            awaitItem()
            assertEquals(UsageState.Unavailable(MetricsUnavailable.DISCOVERY_FAILED), awaitItem())
        }
    }

    @Test
    fun aMetricsApiThatAnswers503IsUnavailableAndTheApiServiceSaysWhy() = runTest {
        served()
        metrics.nodes = Outcome.Failure(KubeFailure.Server(503, "the server is currently unable to handle the request"))
        metrics.apiService =
            Outcome.Success(FakeMetrics.apiService(false, "MissingEndpoints", "endpoints for service/metrics-server have no addresses"))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            awaitItem()
            val shown = assertIs<UsageState.Unavailable>(awaitItem())
            assertEquals(MetricsUnavailable.NOT_AVAILABLE, shown.reason)
            assertEquals("MissingEndpoints: endpoints for service/metrics-server have no addresses", shown.detail)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aMetricsServerThatComesBackAfterA503ShowsValuesAgain() = runTest {
        served()
        metrics.nodes = Outcome.Failure(KubeFailure.Server(503, null))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            awaitItem()
            assertEquals(UsageState.Unavailable(MetricsUnavailable.NOT_ANSWERING), awaitItem())
            metrics.nodes = Outcome.Success(FakeMetrics.payload(FakeMetrics.node("n1", CORE / 4, 512 * MI)))
            val back = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(start + MetricsLimits.POLL_INTERVAL, back.readAt)
            assertEquals(Usage(CORE / 4, 512 * MI), back.usage.values.single())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aRestartOfMetricsServerKeepsTheValuesAsStaleAndTheNextGoodReadClearsIt() = runTest {
        served()
        metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 10, 64 * MI)))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pod("shop", "api")).test {
            awaitItem()
            val good = assertIs<UsageState.Ready>(awaitItem())
            val unavailable = KubeFailure.Server(503, "the server is currently unable to handle the request")
            metrics.pods = Outcome.Failure(unavailable)
            val stale = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(unavailable, stale.stale)
            assertEquals(good.usage, stale.usage)
            assertEquals(good.readAt, stale.readAt)
            metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 5, 70 * MI)))
            val again = assertIs<UsageState.Ready>(awaitItem())
            assertNull(again.stale)
            assertEquals(2, again.history.size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anUnreadableAnswerIsFollowedByTheNextRead() = runTest {
        served()
        metrics.nodes = Outcome.Success(FakeMetrics.refused)
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            awaitItem()
            assertEquals(UsageState.Unavailable(MetricsUnavailable.UNREADABLE), awaitItem())
            metrics.nodes = Outcome.Success(FakeMetrics.payload(FakeMetrics.node("n1", 1, 1)))
            assertIs<UsageState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anUnreadableAnswerAfterValuesKeepsThemAsStale() = runTest {
        served()
        metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 10, 64 * MI)))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pod("shop", "api")).test {
            awaitItem()
            val good = assertIs<UsageState.Ready>(awaitItem())
            metrics.pods = Outcome.Success(FakeMetrics.refused)
            val stale = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(UsageState.Ready.UNREADABLE, stale.stale)
            assertEquals(good.usage, stale.usage)
            assertEquals(good.readAt, stale.readAt)
            assertEquals(good.history, stale.history)
            metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 5, 70 * MI)))
            assertNull(assertIs<UsageState.Ready>(awaitItem()).stale)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun withoutTheApiServiceA503StillSaysTheApiDoesNotAnswer() = runTest {
        served()
        metrics.pods = Outcome.Failure(KubeFailure.Server(503, null))
        metrics.apiService = Outcome.Failure(KubeFailure.Forbidden(AccessQuery("get", "apiregistration.k8s.io", "apiservices"), null))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pods(null)).test {
            awaitItem()
            assertEquals(UsageState.Unavailable(MetricsUnavailable.NOT_ANSWERING), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aKnownDenialIsForbiddenBeforeAnyRead() = runTest {
        session.discovery.ready(FakeMetrics.catalog)
        session.access.decide = { _, query -> query.group != MetricsLimits.GROUP }
        session.access.subject = Fixtures.ada
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            awaitItem()
            val shown = assertIs<UsageState.Forbidden>(awaitItem())
            assertEquals("list", shown.failure.query.verb)
            assertEquals("nodes.metrics.k8s.io", shown.failure.query.target)
            assertEquals(Fixtures.ada, shown.failure.subject)
            expectNoEvents()
        }
        assertEquals(emptyList(), metrics.calls)
    }

    @Test
    fun a403AtTheReadIsForbiddenAndTheCacheForgetsTheNamespace() = runTest {
        served()
        val query = ObserveUsage.queryOf(UsageTarget.Pods("shop"))
        metrics.pods = Outcome.Failure(KubeFailure.Forbidden(query, "shop"))
        val (observe, _) = observe()
        val before = session.accessCache.invalidations.value
        observe(cluster, UsageTarget.Pods("shop")).test {
            awaitItem()
            assertEquals("shop", assertIs<UsageState.Forbidden>(awaitItem()).failure.namespace)
            expectNoEvents()
        }
        assertTrue(session.accessCache.invalidations.value > before)
    }

    @Test
    fun a405IsUnavailableAndIsNotAskedAgain() = runTest {
        served()
        metrics.nodes = Outcome.Failure(KubeFailure.NotAllowed("list", "nodes.metrics.k8s.io"))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            awaitItem()
            assertEquals(UsageState.Unavailable(MetricsUnavailable.NOT_ALLOWED), awaitItem())
            val reads = metrics.calls.size
            testScheduler.advanceTimeBy(MetricsLimits.POLL_INTERVAL * 3)
            expectNoEvents()
            assertEquals(reads, metrics.calls.size)
        }
    }

    @Test
    fun aFailedReadKeepsTheLastValuesAsStaleUntilTheNextGoodOne() = runTest {
        served()
        metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 10, 64 * MI)))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pod("shop", "api")).test {
            awaitItem()
            val good = assertIs<UsageState.Ready>(awaitItem())
            assertNull(good.stale)
            metrics.pods = Outcome.Failure(KubeFailure.Timeout)
            val stale = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(KubeFailure.Timeout, stale.stale)
            assertEquals(good.usage, stale.usage)
            assertEquals(good.readAt, stale.readAt)
            metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 5, 70 * MI)))
            val again = assertIs<UsageState.Ready>(awaitItem())
            assertNull(again.stale)
            assertEquals(Usage(CORE / 5, 70 * MI), again.usage.values.single())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aFirstReadThatFailsIsAFailureNotZero() = runTest {
        served()
        metrics.nodes = Outcome.Failure(KubeFailure.Unreachable())
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Node("n1")).test {
            awaitItem()
            assertEquals(UsageState.Failed(KubeFailure.Unreachable()), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * The client key needs the phone's prompt, the vault lost the credential, or the Keystore is silent: the failure in its own
     * words, never an unavailable metrics API or an empty usage. The reads go on, as an authentication elsewhere in the
     * app lets the key sign again without a renewal of the session.
     */
    @Test
    fun aFailureOfTheCredentialIsToldAsItselfAndTheReadsGoOn() = runTest {
        served()
        val (observe, _) = observe()
        val failures =
            listOf(KubeFailure.ClientKeyNeedsAuthentication, KubeFailure.CredentialMissing, KubeFailure.KeystoreUnavailable)
        for (failure in failures) {
            metrics.pods = Outcome.Failure(failure)
            observe(cluster, UsageTarget.Pod("shop", "api")).test {
                awaitItem()
                assertEquals(UsageState.Failed(failure), awaitItem())
                metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 10, 64 * MI)))
                assertNull(assertIs<UsageState.Ready>(awaitItem()).stale)
                metrics.pods = Outcome.Failure(failure)
                assertEquals(failure, assertIs<UsageState.Ready>(awaitItem()).stale)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    /** "Confirm it is you" and a credential added again renew the session: the new one is read at once, not at the interval. */
    @Test
    fun theRenewalAfterAConfirmationReadsAtOnce() = runTest {
        served()
        metrics.pods = Outcome.Failure(KubeFailure.ClientKeyNeedsAuthentication)
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pod("shop", "api")).test {
            awaitItem()
            assertEquals(UsageState.Failed(KubeFailure.ClientKeyNeedsAuthentication), awaitItem())
            sessions.scriptNew = { renewed ->
                renewed.discovery.ready(FakeMetrics.catalog)
                renewed.access.decide = { _, _ -> true }
                renewed.metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 10, 64 * MI)))
            }
            val before = testScheduler.currentTime
            sessions.renew(listOf(cluster), resolved = true)
            assertEquals(UsageState.Loading, awaitItem())
            assertIs<UsageState.Ready>(awaitItem())
            assertEquals(before, testScheduler.currentTime)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aPodWithoutMetricsYetHasNoUsageRatherThanAnUnavailableApi() = runTest {
        served()
        metrics.pods = Outcome.Failure(KubeFailure.NotFound(null))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pod("shop", "new")).test {
            awaitItem()
            assertEquals(emptyMap(), assertIs<UsageState.Ready>(awaitItem()).usage)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anAnswerThatIsNoMetricsIsUnreadable() = runTest {
        served()
        metrics.nodes = Outcome.Success(FakeMetrics.refused)
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            awaitItem()
            assertEquals(UsageState.Unavailable(MetricsUnavailable.UNREADABLE), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aPodsSparklineGrowsOnePointPerReadAndKeepsThirty() = runTest {
        served()
        metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 10, 64 * MI)))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pod("shop", "api")).test {
            awaitItem()
            assertEquals(1, assertIs<UsageState.Ready>(awaitItem()).history.size)
            assertEquals(2, assertIs<UsageState.Ready>(awaitItem()).history.size)
            repeat(MetricsLimits.HISTORY_POINTS + 5) { awaitItem() }
            val last = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(MetricsLimits.HISTORY_POINTS, last.history.size)
            assertEquals(last.readAt, last.history.last().at)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aWorkloadSumsThePodsItsSelectorSelects() = runTest {
        served()
        metrics.pods = Outcome.Success(
            FakeMetrics.payload(FakeMetrics.pod("shop", "api-1", CORE / 10, 64 * MI), FakeMetrics.pod("shop", "api-2", CORE / 5, 36 * MI)),
        )
        val ref = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
        val (observe, history) = observe()
        observe(cluster, UsageTarget.Workload(ref, "app=api")).test {
            awaitItem()
            val shown = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(mapOf(UsageKey(GroupKind.DEPLOYMENT, "shop", "api") to Usage(3 * CORE / 10, 100 * MI)), shown.usage)
            assertEquals(2, shown.pods)
            assertEquals(1, shown.history.size)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(listOf("pods/shop?app=api"), metrics.calls.distinct())
        assertEquals(
            emptyList(),
            history.of(cluster, UsageKey(GroupKind.POD, "shop", "api-1")),
            "a workload's read starts no series of its pods",
        )
    }

    @Test
    fun aWorkloadWithAPodThatCouldNotBeReadHasNoSumRatherThanAShortOne() = runTest {
        served()
        metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api-1", CORE / 10, 64 * MI), unreadable = 1))
        val ref = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
        val (observe, history) = observe()
        observe(cluster, UsageTarget.Workload(ref, "app=api")).test {
            awaitItem()
            val shown = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(emptyMap(), shown.usage)
            assertEquals(1, shown.skipped)
            assertNull(shown.pods)
            assertTrue(shown.history.isEmpty(), "no point for a sum that is unknown")
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(emptyList(), history.of(cluster, UsageKey(GroupKind.DEPLOYMENT, "shop", "api")))
    }

    @Test
    fun aWorkloadWhosePodsHaveNoValuesYetHasNoUsageNotZero() = runTest {
        served()
        metrics.pods = Outcome.Success(FakeMetrics.payload())
        val ref = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Workload(ref, "app=api")).test {
            awaitItem()
            val shown = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(emptyMap(), shown.usage)
            assertEquals(0, shown.skipped)
            assertNull(shown.pods)
            assertTrue(shown.history.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aPodWhoseEntryCouldNotBeReadSaysSo() = runTest {
        served()
        metrics.pods = Outcome.Success(FakeMetrics.payload(unreadable = 1))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pod("shop", "api")).test {
            awaitItem()
            val shown = assertIs<UsageState.Ready>(awaitItem())
            assertEquals(emptyMap(), shown.usage)
            assertEquals(1, shown.skipped)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aLockEndsTheReadsAndDropsTheHistory() = runTest {
        served()
        metrics.pods = Outcome.Success(FakeMetrics.payload(FakeMetrics.pod("shop", "api", CORE / 10, 64 * MI)))
        val (observe, history) = observe()
        val key = UsageKey(GroupKind.POD, "shop", "api")
        observe(cluster, UsageTarget.Pod("shop", "api")).test {
            awaitItem()
            awaitItem()
            assertEquals(1, history.size())
            sessions.disposeAll()
            val reads = metrics.calls.size
            testScheduler.advanceTimeBy(MetricsLimits.POLL_INTERVAL * 3)
            assertEquals(reads, metrics.calls.size, "nothing is read while locked")
            assertEquals(0, history.size(), "the lock emptied the history, not only hid it")
            assertEquals(emptyList(), history.of(cluster, key))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aNameThatCannotBeAPathSegmentIsRefusedWithoutARead() = runTest {
        served()
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Pod("Shop!", "api")).test {
            assertIs<UsageState.Failed>(awaitItem())
            awaitComplete()
        }
        assertEquals(emptyList(), metrics.calls)
    }

    @Test
    fun aDiscoveryThatFailedLeavesTheDecisionToTheRead() = runTest {
        session.discovery.state.value = DiscoveryState.Failed(KubeFailure.Timeout)
        session.access.decide = { _, _ -> true }
        metrics.nodes = Outcome.Success(FakeMetrics.payload(FakeMetrics.node("n1", 1, 1)))
        val (observe, _) = observe()
        observe(cluster, UsageTarget.Nodes).test {
            awaitItem()
            assertIs<UsageState.Ready>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
