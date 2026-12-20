package io.github.johnnycube.pock8s.domain.testing

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Budgets for plain (non-UI) code that hold on a machine busy with other builds, where a limit in milliseconds
 * measures the machine as much as the code. Common code has no thread CPU clock, so this uses wall time and gets its
 * robustness from two things: [bestOf] takes the fastest of several runs, which drops runs that were descheduled or
 * paid for the JIT, and [assertScalesLikeReference] compares the run on the big input with a run on a small one a
 * moment earlier, so the load cancels out and work that grows faster than the input does not. The UI budget tests use
 * `Budget` in the UI modules' `desktopTest`, which measures thread CPU time and counts composed items.
 */
object WallBudget {
    /** The most any budget may take, whatever the ratio says. A quiet laptop needs well under a tenth of it. */
    val CEILING: Duration = 5.seconds

    /** The fastest of [runs] runs of [block]. */
    inline fun bestOf(runs: Int = 7, block: () -> Unit): Duration {
        var best = Duration.INFINITE
        repeat(runs) {
            val mark = TimeSource.Monotonic.markNow()
            block()
            val took = mark.elapsedNow()
            if (took < best) best = took
        }
        return best
    }

    /**
     * Fails when [measured] is more than [maxRatio] times [reference], or over [ceiling]. [reference] is the same work
     * on an input smaller by `sizeFactor`; pass a [maxRatio] of a few times that factor, so linear work passes with
     * room for noise and quadratic work fails. A reference under one millisecond counts as one millisecond.
     */
    fun assertScalesLikeReference(
        what: String,
        reference: Duration,
        measured: Duration,
        maxRatio: Double,
        ceiling: Duration = CEILING,
    ) {
        val ratio = measured / maxOf(reference, 1.milliseconds)
        println("BUDGET $what: reference=$reference measured=$measured ratio=${ratio.toInt()} limit=${maxRatio.toInt()}")
        check(ratio <= maxRatio) {
            "$what: $measured is ${ratio.toInt()} times the $reference of the small input (limit ${maxRatio.toInt()})"
        }
        check(measured < ceiling) { "$what took $measured, over the ceiling of $ceiling" }
    }
}
