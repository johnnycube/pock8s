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
        val buffer = LogBuffer(3, ROOM)
        listOf("a", "b", "c", "d", "e").forEach { buffer.line(line(it)) }

        assertEquals(listOf("c", "d", "e"), buffer.snapshot().map { (it as LogEntry.Line).line.text })
        assertEquals(listOf(2L, 3L, 4L), buffer.snapshot().map { it.seq })
        assertEquals(2, buffer.dropped)
    }

    @Test
    fun aSeedContinuesItsSequenceAndKeepsItsCount() {
        val first = LogBuffer(3, ROOM).apply { listOf("a", "b", "c", "d").forEach { line(line(it)) } }
        val resumed = LogBuffer(3, ROOM, first.snapshot(), first.dropped)
        resumed.marker(null, LogMarker.Resumed, Fixtures.Now)

        assertEquals(listOf(2L, 3L, 4L), resumed.snapshot().map { it.seq })
        assertEquals(2, resumed.dropped)
    }

    @Test
    fun aSeedLargerThanTheRingKeepsItsNewest() {
        val seed = LogBuffer(10, ROOM).apply { repeat(10) { line(line("l$it")) } }.snapshot()
        val small = LogBuffer(4, ROOM, seed)

        assertEquals(listOf(6L, 7L, 8L, 9L), small.snapshot().map { it.seq })
        assertEquals(6, small.dropped)
    }

    @Test
    fun longLinesGoBeforeTheRingIsFull() {
        val buffer = LogBuffer(10, maxChars = 10)
        listOf("aaaa", "bbbb", "cc").forEach { buffer.line(line(it)) }
        assertEquals(0, buffer.dropped, "ten characters fit")
        buffer.marker(null, LogMarker.PodAdded, Fixtures.Now)
        assertEquals(0, buffer.dropped, "a marker takes no line's room")
        buffer.line(line("ddddd"))

        assertEquals(listOf(2L, 3L, 4L), buffer.snapshot().map { it.seq }, "as many of the oldest as it takes")
        assertEquals(2, buffer.dropped)

        buffer.line(line("x".repeat(50)))
        assertEquals(listOf(5L), buffer.snapshot().map { it.seq }, "the newest line always stays")
    }

    @Test
    fun aSeedKeepsWithinTheCharactersToo() {
        val seed = LogBuffer(10, ROOM).apply { repeat(10) { line(line("line$it")) } }.snapshot()
        val small = LogBuffer(10, maxChars = 15, seed = seed, seedDropped = 1)

        assertEquals(listOf(7L, 8L, 9L), small.snapshot().map { it.seq })
        assertEquals(8, small.dropped)
        small.line(line("next5"))
        assertEquals(listOf(8L, 9L, 10L), small.snapshot().map { it.seq })
    }

    private companion object {
        /** Characters enough that only the number of lines counts. */
        const val ROOM = 1_000
    }
}
