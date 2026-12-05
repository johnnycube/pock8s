package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

class SessionLruTest {
    private val time = TestTime()
    private val policy = SessionPolicy(maxLive = 3, idleTimeout = 5.minutes)

    @Test
    fun evictsTheLeastRecentlyUsedBeyondTheLimit() {
        val lru = listOf("a", "b", "c", "d").fold(SessionLru()) { acc, id -> acc.touch(ClusterId(id), time.markNow()) }
        assertEquals(listOf("d", "c", "b", "a"), lru.ids.map { it.value })
        assertEquals(listOf(ClusterId("a")), lru.evictions(policy, time.markNow()))
    }

    @Test
    fun touchingMovesToTheFront() {
        val lru = SessionLru()
            .touch(ClusterId("a"), time.markNow())
            .touch(ClusterId("b"), time.markNow())
            .touch(ClusterId("a"), time.markNow())
        assertEquals(listOf("a", "b"), lru.ids.map { it.value })
    }

    @Test
    fun idleSessionsCloseButNeverTheMostRecent() {
        var lru = SessionLru().touch(ClusterId("a"), time.markNow())
        time.advanceBy(2.minutes)
        lru = lru.touch(ClusterId("b"), time.markNow())
        time.advanceBy(3.minutes)
        assertEquals(listOf(ClusterId("a")), lru.evictions(policy, time.markNow()))
        time.advanceBy(10.minutes)
        assertEquals(listOf(ClusterId("a")), lru.evictions(policy, time.markNow()))
    }

    @Test
    fun idleTimeIsMonotonicNotWallClock() {
        val lru = SessionLru().touch(ClusterId("a"), time.markNow()).touch(ClusterId("b"), time.markNow())
        time.jumpWallClock(time.wall + 60.minutes)
        assertEquals(emptyList(), lru.evictions(policy, time.markNow()))
    }
}
