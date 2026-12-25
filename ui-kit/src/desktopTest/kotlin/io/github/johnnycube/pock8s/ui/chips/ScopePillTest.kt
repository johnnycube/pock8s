package io.github.johnnycube.pock8s.ui.chips

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ScopePillTest {
    @Test
    fun itsRemoveButtonIsAWholeTouchTarget() {
        var removed = 0
        ScreenshotMatrix.renderWindow(400, 200, content = { ScopePill("payments", "Remove namespace scope", { removed++ }) }) {
            onNodeWithContentDescription("Remove namespace scope")
                .assertHeightIsAtLeast(Dimensions.MinTouchTarget)
                .assertWidthIsAtLeast(Dimensions.MinTouchTarget)
                .performClick()
        }
        assertEquals(1, removed)
    }
}
