package io.github.johnnycube.pock8s.ui.metrics

import io.github.johnnycube.pock8s.domain.model.ChartPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Where the points of a chart stand: by their time within the hour, never by their number. */
class ChartLineTest {
    private val end = Instant.parse("2026-12-23T10:10:00Z")

    private fun at(vararg minutesAgo: Int) = minutesAgo.map { ChartPoint(end - it.minutes, it.toLong()) }

    @Test
    fun aWholeHourGoesFromEdgeToEdgeInOneLine() {
        val line = lineOverTime(at(*(60 downTo 0).toList().toIntArray()), end).single()
        assertEquals(61, line.size)
        assertEquals(0f, line.first().at)
        assertEquals(1f, line.last().at)
        assertEquals(0.5f, line[30].at)
    }

    @Test
    fun theLastFiveMinutesTakeTheLastTwelfth() {
        val line = lineOverTime(at(5, 4, 3, 2, 1, 0), end).single()
        assertEquals(55f / 60, line.first().at, 0.001f)
        assertEquals(1f, line.last().at)
    }

    @Test
    fun theLineBreaksWherePointsAreMissing() {
        val lines = lineOverTime(at(60, 59, 58, 20, 10, 9), end)
        assertEquals(listOf(3, 1, 2), lines.map { it.size })
        assertEquals(listOf(60L, 20L, 10L), lines.map { it.first().value })
    }

    @Test
    fun aPointThatIsALittleLateDoesNotBreakTheLine() {
        val points = listOf(ChartPoint(end - 75.seconds, 1), ChartPoint(end, 2))
        assertEquals(1, lineOverTime(points, end).size)
    }

    @Test
    fun pointsOutsideTheHourStayInTheChart() {
        val line = lineOverTime(at(61, 60, 0, -1), end).flatten()
        assertTrue(line.all { it.at in 0f..1f })
        assertEquals(emptyList(), lineOverTime(emptyList(), end))
    }
}
