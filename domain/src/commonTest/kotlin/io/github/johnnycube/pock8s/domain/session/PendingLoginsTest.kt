package io.github.johnnycube.pock8s.domain.session

import io.github.johnnycube.pock8s.domain.testing.FakeTimeToAct
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class PendingLoginsTest {
    private val timeToAct = FakeTimeToAct()
    private val logins = PendingLogins(timeToAct)

    @Test
    fun theLimitIsFiveMinutesByDefaultAndEightWithTwoMinutesAsked() = runTest {
        val expected = mapOf(Duration.ZERO to 5.minutes, 30.seconds to 5.minutes, 2.minutes to 8.minutes, 10.minutes to 8.minutes)
        for ((asked, limit) in expected) {
            timeToAct.asked = asked
            assertEquals(limit, logins.during { it }, "$asked asked")
            assertEquals(limit, logins.newestLimit)
        }
        assertEquals(8.minutes, PendingLogins.LONGEST_EVER)
    }

    /** The message of a login that ran out counts in minutes; a service may ask for any time while the setting is on Default. */
    @Test
    fun theLimitIsAWholeNumberOfMinutesRoundedUp() = runTest {
        val expected = mapOf(76.seconds to 6.minutes, 90.seconds to 6.minutes, 100.seconds to 7.minutes, 119.seconds to 8.minutes)
        for ((asked, limit) in expected) {
            timeToAct.asked = asked
            assertEquals(limit, logins.during { it }, "$asked asked")
            assertEquals(limit, logins.newestLimit)
        }
    }

    /** The lock reads the limit when it hears of the login, so the count may not rise before the limit is there. */
    @Test
    fun theLimitIsFixedBeforeTheCountRises() = runTest {
        timeToAct.asked = 2.minutes
        val heard = mutableListOf<Pair<Int, Duration>>()
        val watcher = launch(Dispatchers.Unconfined) { logins.count.collect { heard += it to logins.newestLimit } }
        logins.during { }
        watcher.cancel()
        assertEquals(listOf(0 to 5.minutes, 1 to 8.minutes, 0 to 8.minutes), heard)
    }

    @Test
    fun aChangeOfTheSettingNeverMovesALoginThatRuns() = runTest {
        val end = CompletableDeferred<Unit>()
        var given = Duration.ZERO
        val login = launch(start = CoroutineStart.UNDISPATCHED) {
            logins.during { limit ->
                end.await()
                given = limit
            }
        }
        timeToAct.asked = 2.minutes
        end.complete(Unit)
        login.join()
        assertEquals(5.minutes, given)
        assertEquals(0, logins.count.value)
    }
}
