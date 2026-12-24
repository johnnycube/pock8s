package io.github.johnnycube.pock8s.domain.time

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The API server's way of writing an age, at each place where it changes its units. */
class ServerAgeTest {
    @Test
    fun anAgeReadsAsTheServerWritesIt() {
        val written = mapOf(
            (-5).seconds to "0s",
            12.seconds to "12s",
            119.seconds to "119s",
            2.minutes to "2m",
            2.minutes + 5.seconds to "2m5s",
            10.minutes + 30.seconds to "10m",
            179.minutes to "179m",
            3.hours to "3h",
            3.hours + 7.minutes to "3h7m",
            8.hours + 30.minutes to "8h",
            47.hours to "47h",
            48.hours to "2d",
            2.days + 4.hours to "2d4h",
            14.days + 4.hours to "14d",
            729.days to "729d",
            730.days to "2y",
            800.days to "2y70d",
            3000.days to "8y",
        )
        assertEquals(written.values.toList(), written.keys.map { ServerAge.format(it) })
    }

    /** Every age reads back as a span it lies in, and the whole span is written the same way. */
    @Test
    fun aWrittenAgeReadsBackAsTheSpanItStandsFor() {
        val ages = (0L..700L).toList() + (1..4000L).map { it * 977 } + (1..3000L).map { it * 86_399 }
        ages.forEach { seconds ->
            val text = ServerAge.format(seconds.seconds)
            val age = assertNotNull(ServerAge.read(text), text)
            assertEquals(seconds.seconds, age.hold(seconds.seconds), text)
            assertEquals(text, ServerAge.format(age.atLeast), text)
            assertEquals(text, ServerAge.format(age.atLeast + age.step - 1.seconds), text)
        }
        assertEquals(ServerAge(12.minutes, 1.minutes), ServerAge.read("12m"))
        assertEquals(ServerAge(2.minutes, 1.seconds), ServerAge.read("3 (2m ago)"))
        assertEquals(ServerAge(9.hours, 1.hours), ServerAge.read("9h"))
    }

    @Test
    fun whatTheServerDoesNotWriteIsNoAge() {
        listOf("", "0", "3", "12", "s", "5d ago", "90d5h", "3m0s", "61m1s", "1m", "48h", "-5s", "<unknown>", "v1", "9999999d", "1 h")
            .forEach { assertNull(ServerAge.read(it), it) }
    }
}
