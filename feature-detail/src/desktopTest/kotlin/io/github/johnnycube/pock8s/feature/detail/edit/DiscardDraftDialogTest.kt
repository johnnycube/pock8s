package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The one question before a draft is lost, for the edit and the manifest alike: Discard drops it, Back to editing keeps
 * it.
 */
@OptIn(ExperimentalTestApi::class)
class DiscardDraftDialogTest {
    @Test
    fun discardDropsTheDraftAndBackToEditingKeepsIt() = uiTest(compactLight) {
        val answers = mutableListOf<String>()
        setContent {
            Themed(compactLight) { DiscardDraftDialog(onDiscard = { answers += "discard" }, onKeepEditing = { answers += "keep" }) }
        }
        onNodeWithText("Discard your changes?").assertExists()
        onNodeWithText("The draft is not stored anywhere. It is gone once you leave.").assertExists()
        onNodeWithText("Back to editing").performClick()
        onNodeWithText("Discard").performClick()
        waitForIdle()
        assertEquals(listOf("keep", "discard"), answers)
    }

    /** Discard loses work: it is filled red, so it is never taken for Back to editing beside it. */
    @Test
    fun discardIsFilledRed() = uiTest(compactLight) {
        setContent { Themed(compactLight) { DiscardDraftDialog(onDiscard = {}, onKeepEditing = {}) } }
        val red = Pock8sColors.Light.status(HealthState.FAILED)
        assertTrue(shareOf("Discard", red) > 0.5f)
        assertEquals(0f, shareOf("Back to editing", red))
    }

    private fun DesktopComposeUiTest.shareOf(label: String, colour: Color): Float {
        val pixels = onNodeWithText(label).captureToImage().toPixelMap()
        val found = (0 until pixels.height).sumOf { y -> (0 until pixels.width).count { x -> pixels[x, y] == colour } }
        return found.toFloat() / (pixels.width * pixels.height)
    }
}
