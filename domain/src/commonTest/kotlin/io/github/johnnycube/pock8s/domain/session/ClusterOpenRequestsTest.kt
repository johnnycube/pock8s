package io.github.johnnycube.pock8s.domain.session

import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The one waiting request: newest wins, a minute at most, only after the unlock, dropped by a lock that begins after it. */
class ClusterOpenRequestsTest {
    private val time = TestTime()
    private val requests = ClusterOpenRequests(time)

    private fun request(server: String) = OpenClusterRequest.of(listOf(server))

    @Test
    fun aRequestWhileLockedWaitsForTheUnlock() {
        requests.offer(request("https://a.example"), inFront = false)
        assertNull(requests.current(), "never handed out while locked")
        time.advanceBy(30.seconds)
        requests.unlocked()
        val pending = assertNotNull(requests.current())
        assertEquals(request("https://a.example"), pending.request)
        assertFalse(pending.askFirst, "it brought a locked pock8s to the front and the user unlocked for it")
    }

    /**
     * Owner decision in the S5 review: the question is skipped only when the request brought a locked pock8s to the front
     * and the user unlocked for it. Unlocked, in front or in the background, or locked with pock8s on the screen, it asks.
     */
    @Test
    fun everyRequestButOneThatBroughtALockedAppToTheFrontAsksFirst() {
        requests.offer(request("https://a.example"), inFront = true)
        requests.unlocked()
        assertTrue(assertNotNull(requests.current()).askFirst, "locked, but pock8s was on the screen")
        requests.offer(request("https://a.example"), inFront = true)
        assertTrue(assertNotNull(requests.current()).askFirst, "unlocked and in front: the user is in pock8s")
        requests.offer(request("https://a.example"), inFront = false)
        assertTrue(assertNotNull(requests.current()).askFirst, "unlocked in the background: no unlock was given for it")
    }

    @Test
    fun theNewestWins() {
        requests.offer(request("https://a.example"), inFront = true)
        requests.offer(request("https://b.example"), inFront = true)
        requests.unlocked()
        assertEquals(request("https://b.example"), requests.current()?.request)

        requests.offer(OpenClusterRequest.EMPTY, inFront = true)
        assertNull(requests.current(), "a request with no valid server clears the older one")
    }

    @Test
    fun aMinuteAtMostOnTheClockThatCountsSleep() {
        requests.offer(request("https://a.example"), inFront = true)
        time.advanceBy(60.seconds - 1.milliseconds)
        requests.unlocked()
        assertNotNull(requests.current())
        time.advanceBy(1.milliseconds)
        assertNull(requests.current())
        assertNull(requests.current(), "and dropped")
    }

    @Test
    fun theWallClockDoesNotMoveIt() {
        requests.offer(request("https://a.example"), inFront = true)
        time.jumpWallClock(kotlin.time.Instant.parse("2020-01-01T00:00:00Z"))
        requests.unlocked()
        assertNotNull(requests.current())
    }

    @Test
    fun aLockThatBeginsAfterTheArrivalDropsIt() {
        requests.unlocked()
        requests.offer(request("https://a.example"), inFront = true)
        time.advanceBy(1.seconds)
        requests.lockBegan(time.markNow())
        requests.unlocked()
        assertNull(requests.current())
    }

    @Test
    fun aLockDuringTheLockDropsIt() {
        // Arrived while locked, then the screen went off before the unlock: a second lock that began after it.
        requests.offer(request("https://a.example"), inFront = true)
        time.advanceBy(5.seconds)
        requests.lockBegan(time.markNow())
        requests.unlocked()
        assertNull(requests.current())
    }

    @Test
    fun aLockThatFellDueBeforeTheArrivalKeepsItForTheUnlock() {
        // The background timeout passed while the user was in another app; the request brings pock8s back, and the return
        // finds the timeout overdue.
        requests.unlocked()
        val due = time.markNow()
        time.advanceBy(10.seconds)
        requests.offer(request("https://a.example"), inFront = false)
        time.advanceBy(50.milliseconds)
        requests.lockBegan(due)
        assertNull(requests.current(), "locked")
        requests.unlocked()
        val pending = assertNotNull(requests.current())
        assertFalse(pending.askFirst, "the user unlocked for it: it opens without a second question")
    }

    @Test
    fun aClaimTakesOnlyTheRequestItMatched() {
        requests.unlocked()
        requests.offer(request("https://a.example"), inFront = true)
        val first = assertNotNull(requests.current())
        requests.offer(request("https://b.example"), inFront = true)
        assertFalse(requests.claim(first), "a newer one came")
        val second = assertNotNull(requests.current())
        assertTrue(requests.claim(second))
        assertFalse(requests.claim(second), "once")
        assertNull(requests.current())
    }

    @Test
    fun aClaimAfterALockOrTheMinuteFails() {
        requests.unlocked()
        requests.offer(request("https://a.example"), inFront = true)
        val pending = assertNotNull(requests.current())
        requests.lockBegan(time.markNow())
        requests.unlocked()
        assertFalse(requests.claim(pending))

        requests.offer(request("https://b.example"), inFront = true)
        val late = assertNotNull(requests.current())
        time.advanceBy(60.seconds)
        assertFalse(requests.claim(late))
    }

    @Test
    fun aNewProcessKnowsNothing() {
        requests.unlocked()
        requests.offer(request("https://a.example"), inFront = true)
        val afterProcessDeath = ClusterOpenRequests(time)
        afterProcessDeath.unlocked()
        assertNull(afterProcessDeath.current())
    }

    @Test
    fun theSignalsSayOnlyWhetherTheAppIsLocked() = runTest {
        assertEquals(ClusterOpenSignal(locked = true, version = 0), requests.signals.first())
        requests.unlocked()
        requests.offer(request("https://a.example"), inFront = true)
        val signal = requests.signals.first()
        assertFalse(signal.locked)
        assertFalse("a.example" in signal.toString())
        requests.lockBegan(time.markNow())
        assertTrue(requests.signals.first().locked)
    }

    @Test
    fun nothingOfTheAddressIsInToString() {
        requests.unlocked()
        requests.offer(request("https://secret-name.example"), inFront = true)
        assertFalse("secret-name" in requests.current().toString())
        assertSame(requests.current(), requests.current())
    }
}
