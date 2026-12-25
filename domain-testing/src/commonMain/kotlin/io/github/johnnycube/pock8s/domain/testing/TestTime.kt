package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.port.TimeToAct
import kotlin.time.Clock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

/** The time to act a person chose on the phone, none until a test says so. */
class FakeTimeToAct(var asked: Duration = Duration.ZERO) : TimeToAct {
    override fun asked(): Duration = asked
}

/**
 * Wall clock and monotonic time source in one, moved together by [advanceBy]. [jumpWallClock] moves only the wall
 * clock, which is how tests prove that durations do not follow a changed system time.
 */
class TestTime(start: Instant = Instant.parse("2026-12-05T10:00:00Z")) : Clock, TimeSource.WithComparableMarks {
    private val monotonic = TestTimeSource()

    var wall: Instant = start
        private set

    override fun now(): Instant = wall

    override fun markNow(): ComparableTimeMark = monotonic.markNow()

    fun advanceBy(duration: Duration) {
        monotonic += duration
        wall += duration
    }

    fun jumpWallClock(to: Instant) {
        wall = to
    }
}
