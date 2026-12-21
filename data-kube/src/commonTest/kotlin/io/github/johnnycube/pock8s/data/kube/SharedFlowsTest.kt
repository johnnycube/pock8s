package io.github.johnnycube.pock8s.data.kube

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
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
}
