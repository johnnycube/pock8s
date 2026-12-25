package io.github.johnnycube.pock8s.domain.session

import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import io.github.johnnycube.pock8s.domain.testing.FakeTimeToAct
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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The one waiting request: newest wins, a minute at most, only after the unlock, dropped by a lock that begins after it. */
class ClusterOpenRequestsTest {
    private val time = TestTime()
    private val timeToAct = FakeTimeToAct()
    private val requests = ClusterOpenRequests(time, timeToAct)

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
     * Decided: the question is skipped only when the request brought a locked pock8s to the front and the user unlocked
     * for it. Unlocked, in front or in the background, or locked with pock8s on the screen, it asks.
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

    /**
     * A request brought a locked pock8s to the front, and the user went away without unlocking. On the return the
     * unlock is not given for it: it asks first. A request that asks already, or none, stays as it is.
     */
    @Test
    fun aTripToTheBackgroundBeforeTheUnlockMakesItAsk() {
        requests.wentToBackground()
        assertNull(requests.current(), "nothing waits")
        requests.offer(request("https://a.example"), inFront = false)
        requests.wentToBackground()
        time.advanceBy(20.seconds)
        requests.unlocked()
        val pending = assertNotNull(requests.current(), "it still waits, within its minute")
        assertTrue(pending.askFirst, "the user left without unlocking for it")
        assertEquals(request("https://a.example"), pending.request)
    }

    /** The background moves the signal, so a shell that holds the old request claims nothing and takes the new one. */
    @Test
    fun theTripToTheBackgroundIsSignalledAndTheOldRequestCannotBeClaimed() = runTest {
        requests.offer(request("https://a.example"), inFront = false)
        requests.unlocked()
        val held = assertNotNull(requests.current())
        assertFalse(held.askFirst)
        val version = requests.signals.first().version
        requests.wentToBackground()
        assertTrue(requests.signals.first().version > version)
        assertFalse(requests.claim(held), "the request that would have opened unasked")
        assertTrue(assertNotNull(requests.current()).askFirst)
        val asking = assertNotNull(requests.current())
        requests.wentToBackground()
        assertSame(asking, requests.current(), "a request that asks already is left as it is")
    }

    /**
     * The lock that follows the trip to the background (Immediately, or the return's check) reports a time older than
     * the request, which keeps it. It keeps asking: the mark of the trip is the request's for good.
     */
    @Test
    fun aLockAfterTheTripKeepsTheRequestAsking() {
        val lockedAt = time.markNow()
        requests.lockBegan(lockedAt)
        time.advanceBy(5.seconds)
        requests.offer(request("https://a.example"), inFront = false)
        requests.wentToBackground()
        requests.lockBegan(lockedAt)
        time.advanceBy(10.seconds)
        requests.lockBegan(lockedAt)
        requests.unlocked()
        assertTrue(assertNotNull(requests.current(), "a lock older than the request keeps it").askFirst)
    }

    /** A newer request that arrives while the app is away brought it back itself: the trip before it is not its own. */
    @Test
    fun aNewerRequestAfterTheTripIsNotMarkedByIt() {
        val lockedAt = time.markNow()
        requests.lockBegan(lockedAt)
        time.advanceBy(5.seconds)
        requests.offer(request("https://a.example"), inFront = false)
        requests.wentToBackground()
        time.advanceBy(5.seconds)
        requests.offer(request("https://b.example"), inFront = false)
        requests.lockBegan(lockedAt)
        requests.unlocked()
        val pending = assertNotNull(requests.current())
        assertEquals(request("https://b.example"), pending.request)
        assertFalse(pending.askFirst, "it brought the locked app to the front, and the user unlocked for it")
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
    fun aRequestWaitsTwoMinutesWhenTwoMinutesWereAsked() {
        timeToAct.asked = 2.minutes
        requests.offer(request("https://a.example"), inFront = false)
        time.advanceBy(119.seconds)
        requests.unlocked()
        val pending = assertNotNull(requests.current(), "still waiting")
        time.advanceBy(1.seconds)
        assertNull(requests.current())
        assertFalse(requests.claim(pending))
    }

    /** Through a lock and a trip to the background too: they make a new record of the same request. */
    @Test
    fun aRequestKeepsTheLimitItArrivedWith() {
        timeToAct.asked = 2.minutes
        requests.offer(request("https://a.example"), inFront = false)
        timeToAct.asked = Duration.ZERO
        requests.wentToBackground()
        time.advanceBy(90.seconds)
        requests.unlocked()
        assertNotNull(requests.current(), "its two minutes are not over")
        time.advanceBy(30.seconds)
        assertNull(requests.current())
    }

    @Test
    fun aNewProcessKnowsNothing() {
        requests.unlocked()
        requests.offer(request("https://a.example"), inFront = true)
        val afterProcessDeath = ClusterOpenRequests(time, FakeTimeToAct())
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
