package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.informer.InformerSnapshot
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.TableColumn
import io.github.johnnycube.kubekmp.core.TableRow
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.time.ServerAge
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Clock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

/**
 * How old the ages were that the API server wrote into a row's cells, at the moment the row was read ([ages]). The cell's
 * own words are the truth:
 *
 * - A time of the object that agrees with them tells where within their span the age stood (`3h` may be nearly four). It
 *   agrees within the time an answer takes ([ANSWER_TIME]), never within a unit: a column that counts from something else
 *   could be near the creation by a day. A phone's clock that is wrong by less than the unit can still agree; the words are
 *   true then too, and only the next one comes that much early or late.
 * - Where none agrees, because the phone's clock is wrong or a CRD's "Age" counts from something else, words that are exact
 *   to the second (`12s`, `4m12s`) are the age themselves, and no wall clock is asked.
 * - Coarser words nothing agrees with stay as the server wrote them: true, only not running.
 */
internal object CellAges {
    /** The age each cell of [read] had when it was read, by column index, for the cells whose age is known to count on. */
    fun ages(kind: GroupKind, columns: List<TableColumn>, read: ReadRow): Map<Int, Duration> {
        val obj = read.row.obj ?: return emptyMap()
        return buildMap {
            columns.forEachIndexed { index, column ->
                val times = times(kind, column.name, obj) ?: return@forEachIndexed
                val written = written(read.row, index) ?: return@forEachIndexed
                val age = times.firstNotNullOfOrNull { time -> written.agreed(read.at.wall - time) }
                    ?: written.atLeast.takeIf { written.step == 1.seconds }
                if (age != null) put(index, age)
            }
        }
    }

    private fun written(row: TableRow, index: Int): ServerAge? =
        (row.cells.getOrNull(index) as? JsonPrimitive)?.contentOrNull?.let(ServerAge::read)

    /** [age] as the words allow it, or null when it is another age than theirs. */
    private fun ServerAge.agreed(age: Duration): Duration? =
        if (age >= atLeast - ANSWER_TIME && age < atLeast + step + ANSWER_TIME) hold(age) else null

    /** The times of [obj] the column may count from, the likeliest first; null for a column that is no age. */
    private fun times(kind: GroupKind, column: String, obj: KubeObject): List<Instant>? = when (column.lowercase()) {
        "age" -> listOfNotNull(Objects.createdAt(obj))
        "restarts" -> if (kind == GroupKind.POD) listOfNotNull(lastRestart(obj.raw)) else null
        "last seen" -> if (kind.kind == "Event") lastSeen(obj.raw) else null
        "last schedule" -> if (kind == GroupKind.CRON_JOB) listOfNotNull(obj.raw.obj("status")?.time("lastScheduleTime")) else null
        else -> null
    }

    private fun lastRestart(pod: JsonObject): Instant? {
        val status = pod.obj("status") ?: return null
        return (status.objects("initContainerStatuses") + status.objects("containerStatuses"))
            .mapNotNull { it.obj("lastState")?.obj("terminated")?.time("finishedAt") }
            .maxOrNull()
    }

    /** Core events and `events.k8s.io` name them differently, and the server prints the first one that is set. */
    private fun lastSeen(event: JsonObject): List<Instant> = listOfNotNull(
        event.obj("series")?.time("lastObservedTime"),
        event.time("lastTimestamp"),
        event.time("deprecatedLastTimestamp"),
        event.time("eventTime"),
        event.time("firstTimestamp"),
        event.time("deprecatedFirstTimestamp"),
    )

    private fun JsonObject.objects(key: String): List<JsonObject> = array(key).orEmpty().mapNotNull { it.asObjectOrNull() }

    private fun JsonObject.time(key: String): Instant? = string(key)?.let(Objects::instant)

    /** What may lie between the server writing an age and the phone reading it, with clocks that are right. */
    private val ANSWER_TIME = 10.seconds
}

/** When a row was read: [mark] on a clock that only runs forward, and [wall] on the phone's own, which may be wrong. */
internal class ReadAt(val mark: ComparableTimeMark, val wall: Instant)

/** A Table row and the moment it came, which its ages are true for. The informer keeps the row of an object that stays the same. */
internal class ReadRow(val row: TableRow, val at: ReadAt) {
    override fun equals(other: Any?): Boolean = other is ReadRow && other.row == row && other.at === at

    override fun hashCode(): Int = 31 * row.hashCode() + at.hashCode()
}

/**
 * These phases with the moment each row came. Done where the rows arrive, before anything shares or keeps them: a list
 * that opens later draws rows that were read long ago. A row keeps its moment for as long as the informer keeps the row.
 */
internal fun Flow<Phase<TableRow>>.stamped(clock: Clock, timeSource: TimeSource.WithComparableMarks): Flow<Phase<ReadRow>> = flow {
    var known: Map<TableRow, ReadRow> = emptyMap()

    fun stamp(snapshot: InformerSnapshot<TableRow>): InformerSnapshot<ReadRow> {
        val at = ReadAt(timeSource.markNow(), clock.now())
        val rows = snapshot.items.map { known[it] ?: ReadRow(it, at) }
        known = rows.associateBy { it.row }
        return InformerSnapshot(rows, snapshot.state, snapshot.resourceVersion, snapshot.columns, snapshot.hasSynced)
    }
    collect { phase ->
        emit(
            when (phase) {
                is Phase.Syncing -> Phase.Syncing(phase.previous?.let(::stamp))
                is Phase.Ready -> Phase.Ready(stamp(phase.snapshot), phase.polledEvery)
                is Phase.Unreachable -> Phase.Unreachable(phase.stale?.let(::stamp), phase.since, phase.cause)
                is Phase.Forbidden -> phase
                is Phase.Failed -> phase
            },
        )
    }
}
