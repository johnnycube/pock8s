package io.github.johnnycube.pock8s.domain.usecase.logs

import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogSource
import kotlin.time.Instant

/**
 * The ring of a follow: at most [capacity] entries whose lines hold at most [maxChars] characters together, the oldest
 * dropped first and counted. The newest entry always stays. Sequence numbers continue across a resume, so a row key or a
 * "new lines" anchor taken before a pause still means the same entry afterwards.
 */
internal class LogBuffer(
    private val capacity: Int,
    private val maxChars: Int,
    seed: List<LogEntry> = emptyList(),
    seedDropped: Long = 0,
) {
    private val entries = ArrayDeque<LogEntry>(capacity + 1)
    private var chars = 0L
    private var nextSeq: Long = (seed.lastOrNull()?.seq ?: -1L) + 1

    var dropped: Long = seedDropped
        private set

    init {
        require(capacity > 0) { "capacity must be positive" }
        seed.forEach(::add)
    }

    fun line(line: LogLine) = add(LogEntry.Line(nextSeq++, line))

    fun marker(source: LogSource?, marker: LogMarker, at: Instant, pod: String? = null) =
        add(LogEntry.Marker(nextSeq++, source, marker, at, pod))

    fun snapshot(): List<LogEntry> = entries.toList()

    private fun add(entry: LogEntry) {
        entries.addLast(entry)
        chars += entry.chars
        while (entries.size > capacity || (chars > maxChars && entries.size > 1)) {
            chars -= entries.removeFirst().chars
            dropped++
        }
    }

    private val LogEntry.chars: Int get() = (this as? LogEntry.Line)?.line?.text?.length ?: 0
}
