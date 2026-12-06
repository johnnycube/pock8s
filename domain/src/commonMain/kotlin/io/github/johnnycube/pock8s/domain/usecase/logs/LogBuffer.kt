package io.github.johnnycube.pock8s.domain.usecase.logs

import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogSource
import kotlin.time.Instant

/**
 * The ring of a follow: at most [capacity] entries, the oldest dropped first and counted. Sequence numbers continue
 * across a resume, so a row key or a "new lines" anchor taken before a pause still means the same entry afterwards.
 */
internal class LogBuffer(private val capacity: Int, seed: List<LogEntry> = emptyList(), seedDropped: Long = 0) {
    private val entries = ArrayDeque<LogEntry>(capacity)
    private var nextSeq: Long = (seed.lastOrNull()?.seq ?: -1L) + 1

    var dropped: Long = seedDropped
        private set

    init {
        require(capacity > 0) { "capacity must be positive" }
        dropped += (seed.size - capacity).coerceAtLeast(0)
        seed.takeLast(capacity).forEach(entries::addLast)
    }

    fun line(line: LogLine) = add(LogEntry.Line(nextSeq++, line))

    fun marker(source: LogSource?, marker: LogMarker, at: Instant, pod: String? = null) =
        add(LogEntry.Marker(nextSeq++, source, marker, at, pod))

    fun snapshot(): List<LogEntry> = entries.toList()

    private fun add(entry: LogEntry) {
        if (entries.size == capacity) {
            entries.removeFirst()
            dropped++
        }
        entries.addLast(entry)
    }
}
