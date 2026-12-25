package io.github.johnnycube.pock8s.domain.time

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The most that is taken of a wish for more time: Android's longest choice, whatever the platform answers. */
val LONGEST_ASKED: Duration = 2.minutes

/**
 * How long the app waits for a person who has [actions] things to do: never less than [base], and at least [asked], the time
 * the person chose for one action (`TimeToAct`), for each of them.
 */
fun waitLimit(base: Duration, asked: Duration, actions: Int = 1): Duration =
    maxOf(base, asked.coerceIn(Duration.ZERO, LONGEST_ASKED) * actions)
