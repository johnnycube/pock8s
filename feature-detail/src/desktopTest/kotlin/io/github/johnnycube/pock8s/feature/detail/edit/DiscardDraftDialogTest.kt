package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
