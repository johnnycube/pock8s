package io.github.johnnycube.pock8s.domain.usecase.logs

import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals

class LogBufferTest {
    private val source = LogSource("shop", "api-1", "api")

    private fun line(text: String) = LogLine(source, null, text)

    @Test
    fun theOldestEntryGoesFirstAndIsCounted() {
        val buffer = LogBuffer(3)
        listOf("a", "b", "c", "d", "e").forEach { buffer.line(line(it)) }

        assertEquals(listOf("c", "d", "e"), buffer.snapshot().map { (it as LogEntry.Line).line.text })
        assertEquals(listOf(2L, 3L, 4L), buffer.snapshot().map { it.seq })
        assertEquals(2, buffer.dropped)
    }

    @Test
    fun aSeedContinuesItsSequenceAndKeepsItsCount() {
        val first = LogBuffer(3).apply { listOf("a", "b", "c", "d").forEach { line(line(it)) } }
        val resumed = LogBuffer(3, first.snapshot(), first.dropped)
        resumed.marker(null, LogMarker.Resumed, Fixtures.Now)

        assertEquals(listOf(2L, 3L, 4L), resumed.snapshot().map { it.seq })
        assertEquals(2, resumed.dropped)
    }

    @Test
    fun aSeedLargerThanTheRingKeepsItsNewest() {
        val seed = LogBuffer(10).apply { repeat(10) { line(line("l$it")) } }.snapshot()
        val small = LogBuffer(4, seed)

        assertEquals(listOf(6L, 7L, 8L, 9L), small.snapshot().map { it.seq })
        assertEquals(6, small.dropped)
    }
}
