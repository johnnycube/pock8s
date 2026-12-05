// Stand-in until the design system lands in ui-kit: moves to ui-kit (age formatting and the shared age ticker).
package io.github.johnnycube.pock8s.feature.resources.kit

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Ages in the kubectl style (`45s`, `12m`, `3h`, `14d`), so the numbers read like the server's own Age column. */
internal fun formatAge(from: Instant, now: Instant): String = formatAge(now - from)

internal fun formatAge(age: Duration): String {
    val seconds = age.inWholeSeconds.coerceAtLeast(0)
    return when {
        seconds < 60 -> "${seconds}s"
        seconds < 3_600 -> "${seconds / 60}m"
        seconds < 86_400 -> "${seconds / 3_600}h"
        seconds < 365 * 86_400 -> "${seconds / 86_400}d"
        else -> "${seconds / (365 * 86_400)}y"
    }
}

/**
 * Wall time for "since" and "last seen" labels. Ages only change the text, never the data, so screens combine this
 * with their state instead of recomputing rows. Tests pass a fixed flow instead.
 */
internal fun ageTicker(clock: Clock, period: Duration = 15.seconds): Flow<Instant> = flow {
    while (true) {
        emit(clock.now())
        delay(period)
    }
}
