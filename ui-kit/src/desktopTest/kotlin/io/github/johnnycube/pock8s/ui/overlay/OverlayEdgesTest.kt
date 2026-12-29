@file:OptIn(ExperimentalTestApi::class)

package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.layout.LocalScreenEdges
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sheet reaches the window's edges; what is in it stays clear of the camera, the system's bars and the keyboard. */
class OverlayEdgesTest {
    private val edges = WindowInsets(left = 44.dp, top = 24.dp, right = 0.dp, bottom = 20.dp)

    /** Where a sheet's content stands, with [below] of the window under the screen the sheet is drawn over. */
    private fun content(
        keyboard: Dp,
        below: Dp = 0.dp,
        tall: Boolean = false,
        placement: OverlayPlacement = OverlayPlacement.BOTTOM_SHEET,
        dock: Dp = 0.dp,
    ): DpRect {
        var bounds: DpRect? = null
        ScreenshotMatrix.renderWindow(915, 412, content = {
            CompositionLocalProvider(LocalScreenEdges provides edges) {
                Box(Modifier.fillMaxSize().padding(bottom = below)) {
                    Overlay(
                        "Kind",
                        placement,
                        onDismiss = {},
                        bottomInset = dock,
                        heightFraction = 1f,
                        showTitle = false,
                        keyboard = WindowInsets(bottom = keyboard),
                    ) {
                        Column(Modifier.testTag("content")) {
                            Spacer(Modifier.fillMaxWidth().height(if (tall) 900.dp else 60.dp))
                        }
                    }
                }
            }
        }) { bounds = onNodeWithTag("content").getUnclippedBoundsInRoot() }
        return bounds!!
    }

    @Test
    fun theContentStandsAboveTheGestureBarAndBesideTheCamera() {
        val bounds = content(keyboard = 0.dp)
        assertEquals(44.dp, bounds.left)
        assertEquals(915.dp, bounds.right)
        assertEquals(392.dp, bounds.bottom)
    }

    @Test
    fun withTheKeyboardOpenItStandsOnTheKeyboardAndBelowTheStatusBar() {
        val bounds = content(keyboard = 240.dp, tall = true)
        assertEquals(172.dp, bounds.bottom)
        assertEquals(24.dp, bounds.top)
    }

    /** A sheet of a screen above the dock: the dock already keeps clear of the gesture bar. */
    @Test
    fun aSheetAboveTheDockIsNotPaddedForTheBarBelowTheDock() {
        assertEquals(324.dp, content(keyboard = 0.dp, below = 88.dp).bottom)
    }

    /** A sheet over the whole window that leaves the dock free: the dock stands on the gesture bar. */
    @Test
    fun aSheetOverTheWindowEndsAtTheDock() {
        val placement = OverlayPlacement.ANCHORED_SHEET
        assertEquals(324.dp, content(keyboard = 0.dp, placement = placement, dock = 68.dp).bottom)
        assertEquals(172.dp, content(keyboard = 240.dp, placement = placement, dock = 68.dp).bottom)
        assertEquals(392.dp, content(keyboard = 0.dp, placement = placement).bottom)
    }

    /** They hang from the top: a long one ends on the keyboard, a short one stays as it is. */
    @Test
    fun aDialogAndAPopoverEndAboveTheKeyboard() {
        for (placement in listOf(OverlayPlacement.DIALOG, OverlayPlacement.POPOVER)) {
            assertEquals(172.dp, content(keyboard = 240.dp, tall = true, placement = placement).bottom, "$placement")
            assertEquals(content(keyboard = 0.dp, placement = placement), content(keyboard = 240.dp, placement = placement), "$placement")
            // Of a screen above the dock, which the keyboard covers first.
            assertEquals(172.dp, content(keyboard = 240.dp, below = 88.dp, tall = true, placement = placement).bottom, "$placement")
        }
    }
}
