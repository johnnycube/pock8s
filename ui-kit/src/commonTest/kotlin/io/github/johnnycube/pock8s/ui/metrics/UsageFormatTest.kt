package io.github.johnnycube.pock8s.ui.metrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The values read as `kubectl top` prints them, so the two can be compared digit for digit. */
class UsageFormatTest {
    @Test
    fun cpuIsWholeMillicoresRoundedUp() {
        assertEquals("0m", UsageFormat.cpu(0))
        assertEquals("1m", UsageFormat.cpu(1))
        assertEquals("188m", UsageFormat.cpu(187_654_321))
        assertEquals("2000m", UsageFormat.cpu(2_000_000_000))
        assertEquals("${Long.MAX_VALUE / 1_000_000 + 1}m", UsageFormat.cpu(Long.MAX_VALUE), "the largest value does not wrap round")
    }

    @Test
    fun memoryIsWholeMibRoundedDown() {
        assertEquals("0Mi", UsageFormat.memory(1_048_575))
        assertEquals("1175Mi", UsageFormat.memory(1_203_456L * 1024))
    }

    @Test
    fun aShareIsAWholePercentOfAKnownCapacity() {
        assertEquals(4, UsageFormat.percent(187_654_321, 4_000_000_000))
        assertEquals(150, UsageFormat.percent(3, 2))
        assertNull(UsageFormat.percent(1, null))
        assertNull(UsageFormat.percent(1, 0))
        assertEquals(200, UsageFormat.percent(Long.MAX_VALUE, Long.MAX_VALUE / 2))
    }

    @Test
    fun aHugeUseOfASmallCapacityNeitherDividesByZeroNorWraps() {
        // A request of "64" bytes against a hostile "100Pi" of memory, and CPU "50n" against the largest value.
        assertEquals(Long.MAX_VALUE, UsageFormat.percent(Long.MAX_VALUE, 50))
        assertEquals(10_000L shl 44, UsageFormat.percent(100L shl 50, 64))
        assertEquals(Long.MAX_VALUE, UsageFormat.percent(Long.MAX_VALUE, 1))
        assertEquals(100, UsageFormat.percent(Long.MAX_VALUE, Long.MAX_VALUE))
        assertNull(UsageFormat.percent(-1, 50))
    }
}
