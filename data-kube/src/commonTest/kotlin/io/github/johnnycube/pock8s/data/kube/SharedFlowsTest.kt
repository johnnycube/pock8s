package io.github.johnnycube.pock8s.data.kube

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A2 re-review, item 7: a key holds a list's keep set, so an entry whose upstream stopped must not stay. */
class SharedFlowsTest {
    @Test
    fun aStoppedUpstreamTakesItsEntryWithIt() = runTest {
        val shared = SharedFlows<String, Int>(backgroundScope)
        var started = 0
        fun upstream() = flow {
            started++
            emit(started)
            awaitCancellation()
        }
        assertEquals(1, shared.get("keep a") { upstream() }.first())
        assertEquals(1, shared.get("keep a") { upstream() }.first(), "shared within the stop timeout")
        assertEquals(setOf("keep a"), shared.keys)

        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(emptySet(), shared.keys)
        assertEquals(2, shared.get("keep a") { upstream() }.first(), "a new upstream after the entry went")
    }

    /**
     * A stale value starts the upstream anew for every collector, not only for the one that came (review N2): a screen
     * that already showed the failure leaves it as well, and the old upstream stops.
     */
    @Test
    fun aStaleUpstreamStartsAnewForEveryCollector() = runTest {
        val shared = SharedFlows<String, Int>(backgroundScope)
        var started = 0
        var running = 0
        fun upstream() = flow {
            started++
            running++
            try {
                emit(-started)
                awaitCancellation()
            } finally {
                running--
            }
        }
        val first = mutableListOf<Int>()
        backgroundScope.launch { shared.get("list", stale = { it < 0 }) { upstream() }.toList(first) }
        runCurrent()
        assertEquals(listOf(-1), first)

        val second = mutableListOf<Int>()
        backgroundScope.launch { shared.get("list", stale = { it < 0 }) { upstream() }.toList(second) }
        runCurrent()
        assertEquals(listOf(-2), second, "the stale value is not replayed to the collector that restarts")
        assertEquals(listOf(-1, -2), first, "the collector that was there moves to the new upstream")
        assertEquals(1, running)

        val third = mutableListOf<Int>()
        backgroundScope.launch { shared.get("list") { upstream() }.toList(third) }
        runCurrent()
        assertEquals(listOf(-2), third, "without a stale test the running upstream is shared")
    }

    /**
     * An upstream may stop, and take its entry with it, between a screen's [SharedFlows.get] and its collection, on another
     * thread or because the screen kept the flow. Collected then, the flow is the key's again (review DW-2).
     */
    @Test
    fun aFlowCollectedAfterItsEntryWentPutsItBack() = runTest {
        val shared = SharedFlows<String, Int>(backgroundScope)
        val watches = Watches()
        val kept = shared.get("list", stale = { it < 0 }, watches::upstream)
        kept.first()
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(emptySet(), shared.keys)

        val first = mutableListOf<Int>()
        backgroundScope.launch { kept.toList(first) }
        runCurrent()
        assertEquals(setOf("list"), shared.keys)
        assertEquals(listOf(-2), shared.latest())

        // Another screen's Retry restarts the one upstream, and both leave the failure.
        val second = mutableListOf<Int>()
        backgroundScope.launch { shared.get("list", stale = { it < 0 }, watches::upstream).toList(second) }
        runCurrent()
        assertEquals(1, watches.running)
        assertEquals(listOf(-3), second)
        assertEquals(listOf(-2, -3), first)
    }

    /** The same when a third screen brought a new entry before the flow was collected: the flow follows that one. */
    @Test
    fun aFlowWhoseKeyHasANewEntryFollowsIt() = runTest {
        val shared = SharedFlows<String, Int>(backgroundScope)
        val watches = Watches()
        val kept = shared.get("list", stale = { it < 0 }, watches::upstream)
        kept.first()
        advanceTimeBy(5_001)
        runCurrent()
        val other = backgroundScope.launch { shared.get("list", stale = { it < 0 }, watches::upstream).collect {} }
        runCurrent()

        val first = mutableListOf<Int>()
        val screen = backgroundScope.launch { kept.toList(first) }
        runCurrent()
        assertEquals(1, watches.running)
        assertEquals(listOf(-2), first)
        val retry = backgroundScope.launch { shared.get("list", stale = { it < 0 }, watches::upstream).collect {} }
        runCurrent()
        assertEquals(1, watches.running)
        assertEquals(listOf(-2, -3), first)

        // The entry stays while the flow that follows it is collected, and goes with the last collector.
        other.cancel()
        retry.cancel()
        advanceTimeBy(10_001)
        runCurrent()
        assertEquals(1, watches.running)
        assertEquals(setOf("list"), shared.keys)
        screen.cancel()
        advanceTimeBy(10_001)
        runCurrent()
        assertEquals(0, watches.running)
        assertEquals(emptySet(), shared.keys)
    }

    /** Upstreams that fail at once and go on running; each emits its number, negative. */
    private class Watches {
        var started = 0
        var running = 0

        fun upstream() = flow {
            started++
            running++
            try {
                emit(-started)
                awaitCancellation()
            } finally {
                running--
            }
        }
    }
}
