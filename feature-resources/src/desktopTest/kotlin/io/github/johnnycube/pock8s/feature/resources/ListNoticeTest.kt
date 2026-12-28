package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.ui.action.ACTION_NOTICE_TAG
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.action.ActionNotice
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ListNoticeTest {
    private val phone = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)

    /** The outcome of an action covered the last rows, which could not be scrolled out from under it. */
    @Test
    fun theListEndsAboveANotice() {
        val list = ListFixtures.ready()
        var state by mutableStateOf(list)
        ScreenshotMatrix.render(phone, content = { ResourceListScreen(state, onIntent = {}) }) {
            fun end() = onNodeWithTag(LIST_TAG).getUnclippedBoundsInRoot().bottom
            val whole = end()
            val failed = ActionNotice.Failed(list.rows.first().ref, StandardAction.DELETE, KubeFailure.Timeout)
            state = list.copy(action = ActionFlowState(notice = failed))
            waitForIdle()
            val notice = onNodeWithTag(ACTION_NOTICE_TAG).assertIsDisplayed().getUnclippedBoundsInRoot().top
            assertTrue(end() <= notice, "the list ends at ${end()}, the notice starts at $notice")
            state = list
            waitForIdle()
            assertEquals(whole, end())
        }
    }

    /** The list's own message stands there too, such as after Copy name. */
    @Test
    fun theListEndsAboveItsMessage() {
        val list = ListFixtures.ready()
        var state by mutableStateOf(list)
        ScreenshotMatrix.render(phone, content = { ResourceListScreen(state, onIntent = {}) }) {
            fun end() = onNodeWithTag(LIST_TAG).getUnclippedBoundsInRoot().bottom
            val whole = end()
            state = list.copy(message = ListMessage.NameCopied)
            waitForIdle()
            val message = onNodeWithText("Name copied", substring = true).assertIsDisplayed().getUnclippedBoundsInRoot().top
            assertTrue(end() <= message, "the list ends at ${end()}, the message starts at $message")
            state = list
            waitForIdle()
            assertEquals(whole, end())
        }
    }

    /** The demo cluster has no admin who could run the check; the reason stays. */
    @Test
    fun theActionsOfADemoRowHaveNoCheckToCopy() {
        val real = ListFixtures.withSheet()
        val demo = real.copy(sheet = real.sheet?.copy(demo = true))
        for ((state, checks) in listOf(real to true, demo to false)) {
            ScreenshotMatrix.render(phone, height = 1600, content = { ResourceListScreen(state, onIntent = {}) }) {
                fun shows(
                    text: String,
                ) = onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                assertTrue(shows("No permission"))
                assertEquals(checks, shows("Copy check"))
            }
        }
    }
}
