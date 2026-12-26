package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Performance budgets that hold on a machine busy with other builds, and on a slower one. A fixed limit in seconds
 * measures the machine as much as the code (a load average of 40 on 16 cores doubled and tripled it), so a budget test
 * here asserts four things:
 *
 * 1. **Structure**: how many items the lazy list composed ([composedCount]). A list that composes every row fails
 *    this on any machine, however fast.
 * 2. **Allocated bytes**, the big input's against the small one's, for the same scripted work. What a thread allocates
 *    depends on what it runs and not on the load, so this ratio has the tight limit ([assertScalesLikeReference]).
 * 3. **CPU time**, compared in the same way, for work that allocates nothing. It does depend on the load: the same jumps
 *    took 270 ms on a quiet laptop and 840 ms on a busy one. So the two inputs are measured in turns, the fastest run of
 *    each counts, and the limit, [CPU_RATIO], is about six times the ratio seen here, which is 1. It protects against
 *    work proportional to the input, whose ratio is the size factor, 12 to 20 in these tests.
 * 4. **A generous ceiling** ([CEILING]) that only a hang or a gross regression reaches.
 *
 * Both are those of the JVM's Java threads ([cost]), not of the whole process: the JIT and the garbage collector are not
 * what the test is about, and they take longer under load.
 */
internal object Budget {
    /** The most any budget test may take in CPU time, whatever the ratio says. A quiet laptop needs under a tenth of it. */
    val CEILING: Duration = 60.seconds

    /** The most CPU time the big input may take, as a multiple of the small one's. */
    const val CPU_RATIO: Double = 6.0

    /** How often each input is measured; the least of each counts. */
    private const val RUNS = 3

    /** What a piece of work cost the JVM's Java threads. */
    data class Cost(val cpu: Duration, val bytes: Long)

    /**
     * The cost of [block] on the JVM's Java threads: the test thread and whatever other threads Compose composes and draws
     * on, but not the JIT compiler and the garbage collector, which the JVM does not list. A thread that ends during
     * [block] is not counted, which the test dispatcher's threads do not do.
     */
    fun cost(block: () -> Unit): Cost {
        val before = javaThreads()
        block()
        val after = javaThreads()
        fun spent(of: (Cost) -> Long) = after.entries.sumOf { (id, cost) -> of(cost) - (before[id]?.let(of) ?: 0L) }
        return Cost(spent { it.cpu.inWholeNanoseconds }.nanoseconds, spent { it.bytes })
    }

    private fun javaThreads(): Map<Long, Cost> {
        val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
        return threads.allThreadIds
            .associateWith { Cost(threads.getThreadCpuTime(it).nanoseconds, threads.getThreadAllocatedBytes(it)) }
            .filterValues { it.cpu >= Duration.ZERO && it.bytes >= 0 }
    }

    /**
     * Measures [reference] and [measured], the same script on a small and on a big input, in turns, and fails when the big
     * one allocates more than [maxRatio] times what the small one does, takes more than [CPU_RATIO] times its CPU time, or
     * goes over [CEILING]. For work that does not grow with the input the ratios are about 1, for work proportional to
     * the input the size factor. A reference under [FLOOR] counts as [FLOOR], so a reference too fast to measure
     * cannot make the ratio meaningless.
     */
    fun assertScalesLikeReference(what: String, reference: () -> Cost, measured: () -> Cost, maxRatio: Double) {
        // One run of each that does not count, so the JIT's warm-up and what is made once make neither look dear.
        reference()
        measured()
        val runs = List(RUNS) { reference() to measured() }
        val small = Cost(runs.minOf { it.first.cpu }, runs.minOf { it.first.bytes })
        val big = Cost(runs.minOf { it.second.cpu }, runs.minOf { it.second.bytes })
        val cpu = big.cpu / maxOf(small.cpu, FLOOR)
        val bytes = big.bytes.toDouble() / small.bytes
        println(
            "BUDGET $what: allocated ${small.bytes} and ${big.bytes} ratio=${"%.2f".format(bytes)} limit=$maxRatio, " +
                "CPU ${small.cpu} and ${big.cpu} ratio=${"%.2f".format(cpu)} limit=$CPU_RATIO",
        )
        assertTrue(bytes <= maxRatio, "$what: ${big.bytes} bytes allocated, ${small.bytes} for the small input (limit $maxRatio times)")
        assertTrue(cpu <= CPU_RATIO, "$what: ${big.cpu} of CPU, ${small.cpu} for the small input (limit $CPU_RATIO times)")
        assertTrue(big.cpu < CEILING, "$what took ${big.cpu} of CPU, over the ceiling of $CEILING")
    }

    /**
     * The places a scroll test visits in a list of [count] items, the last one at the end: [STOPS] of them spread over
     * the list, each more than a third of it from the one before. So every jump, in a small list too, lands on a screen of
     * items that were not composed. Walked in order, the small list kept most of a screen from one place to the next, and
     * the big one looked three times as dear for that alone.
     */
    fun stops(count: Int): List<Int> = List(STOPS) { (it * STRIDE % STOPS) * (count - 1) / (STOPS - 1) } + (count - 1)

    fun hasTestTagStartingWith(prefix: String): SemanticsMatcher =
        SemanticsMatcher("test tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }

    private val FLOOR: Duration = 50.milliseconds
    private const val STOPS = 21
    private const val STRIDE = 8
}

/** How many nodes in the semantics tree have a test tag starting with [prefix]: the items a lazy list has composed. */
fun SemanticsNodeInteractionsProvider.composedCount(prefix: String): Int =
    onAllNodes(Budget.hasTestTagStartingWith(prefix)).fetchSemanticsNodes().size

/**
 * Asserts that a lazy list composed some of its [total] items, but fewer than [max]: the items on screen only. None at
 * all fails as well, so a tag [prefix] that matches nothing cannot pass the check.
 */
fun SemanticsNodeInteractionsProvider.assertComposesOnScreenOnly(prefix: String, total: Int, max: Int = 100) {
    val composed = composedCount(prefix)
    check(composed > 0) { "no item with a test tag starting with \"$prefix\" was composed; is the tag right?" }
    check(composed < max) { "a lazy list composes the items on screen only, not $composed of $total" }
}
