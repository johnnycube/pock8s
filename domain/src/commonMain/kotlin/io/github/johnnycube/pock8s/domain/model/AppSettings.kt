package io.github.johnnycube.pock8s.domain.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * How long the app may stay in the background before it locks (spec, "Security model"). Ordered from the shortest.
 * There is no "never": every choice ends in a lock. Screen off and device lock lock whatever the choice; while Android
 * has frozen the app in the background, on its return (the app's `AppLock`).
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

/**
 * How high the rows and keys are that a finger taps: rows of a detail, YAML lines that fold, log lines and the terminal's
 * keys. [COMPACT] shows more lines; with [LARGE] each is at least 48 dp high. It is about the hand, not the cluster.
 */
enum class RowSize {
    COMPACT,
    LARGE,
    ;

    companion object {
        val DEFAULT: RowSize = COMPACT
    }
}

/** Settings of the app on this device, not of a cluster. None is a secret. */
data class AppSettings(
    val theme: ThemeChoice = ThemeChoice.DEFAULT,
    val lockTimeout: LockTimeout = LockTimeout.DEFAULT,
    val rowSize: RowSize = RowSize.DEFAULT,
)
