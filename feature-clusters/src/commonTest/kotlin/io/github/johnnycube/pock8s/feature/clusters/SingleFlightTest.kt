package io.github.johnnycube.pock8s.feature.clusters

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The class alone, as poctos tests it; `AddClusterViewModelTest` tests its wiring into the import's taps. */
class SingleFlightTest {
    @Test
    fun `a second start while the first runs starts nothing`() = runTest {
        val flight = SingleFlight()
        val running = CompletableDeferred<Unit>()
        var runs = 0
        assertTrue(
            flight.start(this) {
                runs++
                running.await()
            },
        )
        assertFalse(flight.start(this) { runs++ })
        runCurrent()
        assertEquals(1, runs)
        running.complete(Unit)
        runCurrent()
        assertTrue(flight.start(this) { runs++ })
        runCurrent()
        assertEquals(2, runs)
    }

    @Test
    fun `a cancelled run frees the next start`() = runTest {
        val flight = SingleFlight()
        val never = CompletableDeferred<Unit>()
        var runs = 0
        // A scope of its own, as the ViewModel's that a cleared route cancels.
        val scope = CoroutineScope(coroutineContext + Job())
        assertTrue(
            flight.start(scope) {
                runs++
                never.await()
            },
        )
        runCurrent()
        scope.cancel()
        runCurrent()
        assertTrue(flight.start(this) { runs++ })
        runCurrent()
        assertEquals(2, runs)
    }
}
