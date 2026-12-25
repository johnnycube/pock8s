package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

/** Stands in for what the platform covers at the window's edges, in a test and in a screenshot; null for the platform's own. */
val LocalScreenEdges = staticCompositionLocalOf<WindowInsets?> { null }

/**
 * What covers the window's edges and takes no part in the app: the system's bars and the camera's cutout, which on a phone
 * held sideways lies over the left or the right edge. Not the keyboard, which comes and goes ([aboveKeyboard]).
 */
@Composable
fun screenEdges(): WindowInsets = LocalScreenEdges.current ?: WindowInsets.systemBars.union(WindowInsets.displayCutout)

/** Keeps the content clear of the [screenEdges] on [sides]; what stands around it has already kept clear of counts. */
@Composable
fun Modifier.clearOfEdges(sides: WindowInsetsSides): Modifier = windowInsetsPadding(screenEdges().only(sides))

/** A window as low as a phone held sideways, whose keyboard leaves room for a line or two of the screen. */
@Composable
fun lowWindow(): Boolean =
    with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < LayoutClass.MediumMinHeight
