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
}
