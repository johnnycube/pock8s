package io.github.johnnycube.pock8s.domain.time

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class WaitLimitTest {
    @Test
    fun nothingAskedKeepsTheBase() {
        assertEquals(60.seconds, waitLimit(60.seconds, Duration.ZERO))
        assertEquals(5.minutes, waitLimit(5.minutes, Duration.ZERO, actions = 4))
    }

    @Test
    fun aShorterWishKeepsTheBase() {
        assertEquals(60.seconds, waitLimit(60.seconds, 10.seconds))
        assertEquals(5.minutes, waitLimit(5.minutes, 1.minutes, actions = 4))
    }

    @Test
    fun aLongerWishTimesTheActionsWins() {
        assertEquals(90.seconds, waitLimit(60.seconds, 90.seconds))
        assertEquals(6.minutes, waitLimit(5.minutes, 90.seconds, actions = 4))
        assertEquals(8.minutes, waitLimit(5.minutes, 2.minutes, actions = 4))
    }

    @Test
    fun aWishBeyondTwoMinutesCountsAsTwoMinutes() {
        for (asked in listOf(3.minutes, 5.hours, Duration.INFINITE)) {
            assertEquals(2.minutes, waitLimit(60.seconds, asked))
            assertEquals(8.minutes, waitLimit(5.minutes, asked, actions = 4))
        }
    }

    @Test
    fun aNegativeWishCountsAsNone() {
        assertEquals(60.seconds, waitLimit(60.seconds, (-5).minutes))
        assertEquals(60.seconds, waitLimit(60.seconds, -Duration.INFINITE))
    }
}
