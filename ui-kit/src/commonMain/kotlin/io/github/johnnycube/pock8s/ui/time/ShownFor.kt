package io.github.johnnycube.pock8s.ui.time

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalAccessibilityManager
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * How long something that goes by itself stays: [base], or as long as the person asked for on the phone where that is longer.
 * Android knows two such times, one to read a message and one to act, so [controls] says whether there is something to press.
 */
@Composable
internal fun shownFor(base: Duration, controls: Boolean): Duration =
    LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = base.inWholeMilliseconds,
        containsIcons = false,
        containsText = true,
        containsControls = controls,
    )?.milliseconds ?: base
