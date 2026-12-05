package io.github.johnnycube.pock8s.domain.port

/**
 * Legacy seconds-only wall clock, still used by `guard.WriteWindow` and `rbac.CheckAccess`.
 *
 * New code takes `kotlin.time.Clock` for wall time (timestamps, "unreachable since") and
 * `kotlin.time.TimeSource.WithComparableMarks` for durations (timeouts, TTLs, idle eviction): a wall clock jumps when
 * the user or the network changes the time, a monotonic source does not (security finding 16). Both are stdlib
 * interfaces and act as ports; `AppGraph` binds `Clock.System` and `TimeSource.Monotonic`, tests use `TestTime` from
 * `domain-testing`. Remove this interface when guard and rbac have moved to the monotonic source.
 */
fun interface Clock {
    fun nowEpochSeconds(): Long
}
