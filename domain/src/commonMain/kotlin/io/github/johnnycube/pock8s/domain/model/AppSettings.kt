package io.github.johnnycube.pock8s.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * How long the app may stay in the background before it locks (spec, "Security model"; owner decision of 7 December
 * 2026, M2-2). Ordered from the shortest. There is no "never": every choice ends in a lock. Screen off and device lock
 * lock whatever the choice; while Android has frozen the app in the background, on its return (the app's `AppLock`).
 */
enum class LockTimeout(val duration: Duration) {
    IMMEDIATELY(Duration.ZERO),
    SECONDS_30(30.seconds),
    SECONDS_60(60.seconds),
    MINUTES_5(5.minutes),
    ;

    companion object {
        val DEFAULT: LockTimeout = SECONDS_60
    }
}

/** The app's theme. [SYSTEM] follows Android's dark theme setting: dark or light. */
enum class ThemeChoice {
    SYSTEM,
    DARK,
    LIGHT,
    TRUE_BLACK,
    ;

    companion object {
        val DEFAULT: ThemeChoice = SYSTEM
    }
}

/** Settings of the app on this device, not of a cluster. Neither is a secret. */
data class AppSettings(
    val theme: ThemeChoice = ThemeChoice.DEFAULT,
    val lockTimeout: LockTimeout = LockTimeout.DEFAULT,
)
