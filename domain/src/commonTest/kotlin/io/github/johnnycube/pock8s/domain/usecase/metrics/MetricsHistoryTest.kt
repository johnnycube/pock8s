package io.github.johnnycube.pock8s.domain.usecase.metrics

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class MetricsHistoryTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val other = Fixtures.cluster("other").id
    private val start = Instant.parse("2026-12-23T10:00:00Z")
    private val api = UsageKey(GroupKind.POD, "shop", "api")

    private fun TestScope.history(): MetricsHistory = MetricsHistory(sessions, backgroundScope).also { runCurrent() }

    @Test
    fun twoReadsOfOnePollGiveOnePointAndTheNewestWins() = runTest {
        val history = history()
        history.record(cluster, start, mapOf(api to Usage(1, 1)), start = api)
        history.record(cluster, start + 2.seconds, mapOf(api to Usage(2, 2)), start = api)
        history.record(cluster, start + MetricsLimits.POLL_INTERVAL, mapOf(api to Usage(3, 3)), start = api)
        assertEquals(listOf(Usage(2, 2), Usage(3, 3)), history.of(cluster, api).map { it.usage })
    }

    @Test
    fun theSeriesWrittenLongestAgoGoesFirst() = runTest {
        val history = history()
        history.record(cluster, start, mapOf(api to Usage(1, 1)), start = api)
        repeat(MetricsLimits.MAX_SERIES) {
            val key = UsageKey(GroupKind.POD, "shop", "p$it")
            history.record(other, start, mapOf(key to Usage(1, 1)), start = key)
        }
        assertEquals(emptyList(), history.of(cluster, api))
        assertEquals(1, history.of(other, UsageKey(GroupKind.POD, "shop", "p0")).size)
    }

    @Test
    fun aListOfManyPodsExtendsTheDetailsSeriesAndStartsNoneOfItsOwn() = runTest {
        val history = history()
        val pods = (0 until 1_500).associate { UsageKey(GroupKind.POD, "shop", "p$it") to Usage(1, 1) }
        val shown = UsageKey(GroupKind.POD, "shop", "p3")
        repeat(4) { poll ->
            val at = start + MetricsLimits.POLL_INTERVAL * poll
            // The detail beside the list reads its pod, then the list reads all 1,500 in the same poll.
            history.record(cluster, at, mapOf(shown to Usage(2, 2)), start = shown)
            history.record(cluster, at + 1.seconds, pods)
        }
        assertEquals(4, history.of(cluster, shown).size, "the detail's sparkline grows with every poll")
        assertEquals(1, history.size(), "the list's reads start no series")
        assertEquals(Usage(1, 1), history.of(cluster, shown).last().usage, "the newest read of the poll wins")
    }

    @Test
    fun aRenewalStartsTheClustersSeriesAgainAndLeavesOthers() = runTest {
        val history = history()
        history.record(cluster, start, mapOf(api to Usage(1, 1)), start = api)
        history.record(other, start, mapOf(api to Usage(1, 1)), start = api)
        sessions.renew(listOf(cluster))
        runCurrent()
        assertEquals(1, history.size(), "dropped at the renewal, not at the next read")
        assertEquals(emptyList(), history.of(cluster, api))
        assertEquals(1, history.of(other, api).size)
    }

    @Test
    fun aLockDropsEverySeriesAtOnce() = runTest {
        val history = history()
        history.record(cluster, start, mapOf(api to Usage(1, 1)), start = api)
        history.record(other, start, mapOf(api to Usage(1, 1)), start = api)
        sessions.disposeAll()
        runCurrent()
        assertEquals(0, history.size(), "nothing read before the lock stays in memory")
    }
}
