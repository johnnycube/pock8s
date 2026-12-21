package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.math.sign
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * A column's sort must be a total order: a descriptor's number column may hold "1Gi" or "5x" beside numbers, and an
 * order that compared numbers as numbers but a mixed pair as text was not transitive, so the sort threw "Comparison
 * method violates its general contract" (A2 review M1).
 */
class CellOrderTest {
    private fun randomCell(random: Random): CellValue = when (random.nextInt(8)) {
        0 -> CellValue.Integer(random.nextLong(-50, 50))
        1 -> CellValue.Integer(if (random.nextBoolean()) Long.MAX_VALUE - random.nextLong(3) else Long.MIN_VALUE + random.nextLong(3))
        2 -> CellValue.Decimal(random.nextInt(-100, 100) / 4.0)
        3 -> CellValue.Decimal(listOf(Double.NaN, 9.223372036854776E18, -9.223372036854776E18, 1e300).random(random))
        4 -> CellValue.Text(listOf("1Gi", "5x", "10", "9", "a", "B", "", "Ready").random(random))
        5 -> CellValue.Time(Instant.fromEpochMilliseconds(random.nextLong(0, 5_000)))
        6 -> CellValue.Flag(random.nextBoolean())
        else -> CellValue.Missing
    }

    @Test
    fun theOrderIsTransitiveAndAntisymmetricOverMixedCells() {
        val random = Random(20261213)
        val cells = List(160) { randomCell(random) }
        for (a in cells) {
            for (b in cells) {
                val ab = RowView.cellOrder.compare(a, b)
                assertEquals(-ab.sign, RowView.cellOrder.compare(b, a).sign, "antisymmetric: $a, $b")
                if (ab > 0) continue
                for (c in cells) {
                    if (RowView.cellOrder.compare(b, c) <= 0) {
                        assertTrue(RowView.cellOrder.compare(a, c) <= 0, "transitive: $a <= $b <= $c")
                    }
                }
            }
        }
    }

    /** The sort of 2,000 mixed cells finishes, numbers by value first, then times, flags, text and missing cells. */
    @Test
    fun twoThousandMixedCellsSortByTypeThenValue() {
        val columns = listOf(TableColumn("Name", "string"), TableColumn("Size", "number"))
        repeat(50) { seed ->
            val random = Random(seed)
            val rows = List(2_000) { index ->
                Fixtures.podRow("p$index").copy(cells = listOf(CellValue.Text("p$index"), randomCell(random)))
            }
            val table = ResourceTable(Fixtures.pods, columns, rows)
            val sorted = RowView.sort(table, rows, SortOrder(SortKey.Column("Size"))).map { it.cells[1] }
            val ranks = sorted.map {
                when (it) {
                    is CellValue.Integer, is CellValue.Decimal -> 0
                    is CellValue.Time -> 1
                    is CellValue.Flag -> 2
                    is CellValue.Text -> 3
                    CellValue.Missing -> 4
                }
            }
            assertEquals(ranks.sorted(), ranks)
        }
    }

    @Test
    fun numbersCompareExactlyAcrossIntegersAndDecimals() {
        val order = RowView.cellOrder
        assertTrue(order.compare(CellValue.Integer(9), CellValue.Integer(10)) < 0)
        assertTrue(order.compare(CellValue.Integer(1), CellValue.Decimal(1.5)) < 0)
        assertEquals(0, order.compare(CellValue.Integer(2), CellValue.Decimal(2.0)))
        // 2^53 + 1 is not a double: a comparison through toDouble would call it equal to 2^53.
        assertTrue(order.compare(CellValue.Integer((1L shl 53) + 1), CellValue.Decimal((1L shl 53).toDouble())) > 0)
        assertTrue(order.compare(CellValue.Integer(Long.MAX_VALUE), CellValue.Decimal(Double.NaN)) < 0)
        assertTrue(order.compare(CellValue.Text("5x"), CellValue.Integer(100)) > 0, "text after every number")
    }

    /** A2 review L3: times compare as instants, so half a second later sorts later, as its text would not. */
    @Test
    fun timesCompareAsInstants() {
        val whole = CellValue.Time(Instant.parse("2026-12-13T10:00:00Z"))
        val half = CellValue.Time(Instant.parse("2026-12-13T10:00:00.5Z"))
        val earlierDay = CellValue.Time(Instant.parse("2026-12-12T23:59:59.9Z"))
        assertTrue(RowView.cellOrder.compare(whole, half) < 0)
        assertTrue(RowView.cellOrder.compare(half, whole) > 0)
        assertTrue(RowView.cellOrder.compare(earlierDay, whole) < 0)
        assertEquals(0, RowView.cellOrder.compare(half, CellValue.Time(Instant.parse("2026-12-13T10:00:00.500Z"))))
    }
}
