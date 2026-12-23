package io.github.johnnycube.pock8s.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuantitiesTest {
    @Test
    fun cpuReadsEverySuffixMetricsServerAndSpecsUse() {
        assertEquals(250_000_000, Quantities.cpuNanocores("250m"))
        assertEquals(2_000_000_000, Quantities.cpuNanocores("2"))
        assertEquals(1_500_000_000, Quantities.cpuNanocores("1.5"))
        assertEquals(123_456_789, Quantities.cpuNanocores("123456789n"))
        assertEquals(12_000, Quantities.cpuNanocores("12u"))
        assertEquals(3_000_000_000_000, Quantities.cpuNanocores("3k"))
        assertEquals(100_000_000, Quantities.cpuNanocores("1e-1"))
        assertEquals(0, Quantities.cpuNanocores("0"))
        assertEquals(500_000_000, Quantities.cpuNanocores("+0.5"))
    }

    @Test
    fun memoryReadsBinaryAndDecimalSuffixes() {
        assertEquals(134_217_728, Quantities.bytes("128Mi"))
        assertEquals(1_000_000_000, Quantities.bytes("1G"))
        assertEquals(1_024 * 123_456L, Quantities.bytes("123456Ki"))
        assertEquals(1_610_612_736, Quantities.bytes("1.5Gi"))
        assertEquals(4_096, Quantities.bytes("4096"))
        assertEquals(1_000, Quantities.bytes("1e3"))
    }

    @Test
    fun aFractionBelowTheUnitRoundsUp() {
        assertEquals(1, Quantities.bytes("100m"))
        assertEquals(1, Quantities.cpuNanocores("1e-12"))
    }

    @Test
    fun whatIsNoQuantityOrDoesNotFitIsUnknownNeverZero() {
        listOf("", "-1", "abc", "1Xi", "1..2", "m", "1e", "1ee3", "99999999999999999999", "10E", "1e999", "1 Mi").forEach {
            assertNull(Quantities.bytes(it), it)
        }
        assertNull(Quantities.cpuNanocores("10E"))
        assertNull(Quantities.bytes("1".repeat(65)))
    }

    @Test
    fun sumsAndProductsThatDoNotFitAreUnknownNotWrappedRound() {
        assertEquals(3, Quantities.addOrNull(1, 2))
        assertNull(Quantities.addOrNull(Long.MAX_VALUE, 1))
        assertNull(Quantities.addOrNull(-1, 1))
        assertEquals(Long.MAX_VALUE, Quantities.timesOrNull(Long.MAX_VALUE, 1))
        assertNull(Quantities.timesOrNull(Long.MAX_VALUE / 2, 3))
        assertEquals(0, Quantities.timesOrNull(0, Long.MAX_VALUE))
        // Two containers of 9E memory each: each fits a Long, their sum does not.
        val nineE = checkNotNull(Quantities.bytes("9E"))
        assertNull(Usage(1, nineE).plusOrNull(Usage(1, nineE)))
        assertEquals(Usage(3, 30), Usage(1, 10).plusOrNull(Usage(2, 20)))
    }
}
