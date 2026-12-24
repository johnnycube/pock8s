package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.TableColumn
import io.github.johnnycube.kubekmp.core.TableRow
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Which ages in the server's cells run on, and from where: the server's words decide, an object's time only fills them in. */
class CellAgesTest {
    private val event = GroupKind("", "Event")
    private val noon = at("12:00")

    private fun obj(json: String) = KubeObject(Json.parseToJsonElement(json).jsonObject)

    private fun at(time: String) = Instant.parse("2026-12-24T$time:00Z")

    private fun created(at: Instant) = """{"metadata":{"name":"a","creationTimestamp":"$at"}}"""

    /** The age the cell [text] of [column] is taken for, read at [now] by the phone's clock. */
    private fun age(kind: GroupKind, column: String, text: String, json: String, now: Instant = noon): Duration? {
        val row = ReadRow(TableRow(listOf(JsonPrimitive(text)), obj(json)), ReadAt(TestTime().markNow(), now))
        return CellAges.ages(kind, listOf(TableColumn(column, "string")), row)[0]
    }

    @Test
    fun anAgeCountsFromTheCreation() {
        assertEquals(4.minutes + 12.seconds, age(GroupKind.CONFIG_MAP, "Age", "4m12s", created(noon - 252.seconds)))
        assertNull(age(GroupKind.CONFIG_MAP, "Data", "4m12s", created(noon - 252.seconds)))
        assertNull(age(GroupKind.CONFIG_MAP, "Age", "<unknown>", created(noon - 252.seconds)))
        assertNull(age(GroupKind.CONFIG_MAP, "Age", "12m", """{"metadata":{"name":"a"}}"""))
    }

    /** A CRD may bind "Age" to another time: exact words are the age themselves, coarser ones stay as the server wrote them. */
    @Test
    fun anAgeThatDoesNotCountFromTheCreationRunsFromItsWordsOrNotAtAll() {
        val widget = GroupKind("example.com", "Widget")
        assertEquals(252.seconds, age(widget, "Age", "4m12s", created(noon - 30.days)))
        assertNull(age(widget, "Age", "12m", created(noon - 30.days)))
        assertNull(age(widget, "Age", "30d", created(noon - 5.minutes)))
        // Near by less than a unit: it is another time all the same.
        assertNull(age(widget, "Age", "30d", created(noon - 31.days - 1.hours)))
        assertNull(age(widget, "Age", "9h", created(noon - 8.hours - 30.minutes)))
    }

    /** The time an answer takes is all that may lie between the words and the object's time, on either side. */
    @Test
    fun anObjectsTimeAgreesWithinTheTimeAnAnswerTakes() {
        fun old(age: Duration) = age(GroupKind.CONFIG_MAP, "Age", "12m", created(noon - age))
        assertEquals(12.minutes, old(12.minutes - 9.seconds))
        assertNull(old(12.minutes - 11.seconds))
        assertEquals(13.minutes - 1.seconds, old(13.minutes + 9.seconds))
        assertNull(old(13.minutes + 11.seconds))
    }

    /** Young objects are right by any clock, old ones keep the server's words. */
    @Test
    fun aWrongClockLeavesExactWordsRunningAndCoarseOnesAlone() = listOf((-1).hours, 1.days, 25.seconds).forEach { wrong ->
        fun shown(text: String, old: Duration) = age(GroupKind.POD, "Age", text, created(noon - old), now = noon + wrong)
        assertEquals(5.seconds, shown("5s", 5.seconds))
        assertEquals(252.seconds, shown("4m12s", 252.seconds))
        assertNull(shown("12m", 12.minutes + 50.seconds))
        assertEquals(20.seconds, age(GroupKind.POD, "Restarts", "3 (20s ago)", "{}", now = noon + wrong))
    }

    /** `9h` is anything up to ten: the creation says how far into it, and never leads out of what the server wrote. */
    @Test
    fun theCreationFillsInWhatTheWordsLeaveOpen() {
        assertEquals(9.hours + 40.minutes, age(GroupKind.CONFIG_MAP, "Age", "9h", created(noon - 9.hours - 40.minutes)))
        assertEquals(10.hours - 1.seconds, age(GroupKind.CONFIG_MAP, "Age", "9h", created(noon - 10.hours - 5.seconds)))
        assertEquals(12.seconds, age(GroupKind.CONFIG_MAP, "Age", "12s", created(noon - 15.seconds)), "the answer took three seconds")
        assertEquals(0.seconds, age(GroupKind.CONFIG_MAP, "Age", "0s", created(noon + 2.seconds)))
    }

    @Test
    fun restartsCountFromTheLastOneOfAnyContainer() {
        fun ended(time: String) = """{"lastState":{"terminated":{"finishedAt":"2026-12-24T$time:00Z"}}}"""
        val json = """{"status":{"initContainerStatuses":[${ended("09:00")}],
            "containerStatuses":[${ended("08:00")},${ended("10:00")},{"lastState":{}}]}}"""
        assertEquals(2.hours, age(GroupKind.POD, "Restarts", "3 (120m ago)", json))
        assertNull(age(GroupKind.POD, "Restarts", "3 (4h ago)", json), "not the restart the server means")
        assertNull(age(GroupKind.POD, "Restarts", "3", json))
        assertNull(age(GroupKind.POD, "Restarts", "3 (120m ago)", """{"status":{"containerStatuses":[{"lastState":{}}]}}"""))
        assertNull(age(GroupKind.DEPLOYMENT, "Restarts", "3 (120m ago)", json))
    }

    @Test
    fun anEventCountsFromTheTimeTheServerPrinted() {
        fun seen(text: String, json: String) = age(event, "Last Seen", text, json)
        val old = """{"firstTimestamp":"2026-12-24T07:00:00Z","lastTimestamp":"2026-12-24T11:00:00Z"}"""
        assertEquals(1.hours, seen("60m", old))
        assertEquals(5.hours, seen("5h", old), "the first time, where that is what the server wrote")
        val new = """{"firstTimestamp":null,"lastTimestamp":null,"eventTime":"2026-12-24T11:55:00.000000Z"}"""
        assertEquals(5.minutes, seen("5m", new))
        val group = """{"deprecatedFirstTimestamp":"2026-12-24T07:00:00Z","deprecatedLastTimestamp":"2026-12-24T11:50:00Z",
            "eventTime":null}"""
        assertEquals(10.minutes, seen("10m", group), "events.k8s.io")
        val series = """{"lastTimestamp":"2026-12-24T08:00:00Z","series":{"lastObservedTime":"2026-12-24T11:59:00.000000Z"}}"""
        assertEquals(1.minutes, seen("60s", series))
        assertNull(seen("2h", series))
        val cron = """{"status":{"lastScheduleTime":"2026-12-24T11:58:00Z"}}"""
        assertEquals(2.minutes, age(GroupKind.CRON_JOB, "Last Schedule", "2m", cron))
    }
}
