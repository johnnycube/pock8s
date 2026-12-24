package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.detail.edit.DIFF_LINES_TAG
import io.github.johnnycube.pock8s.feature.detail.edit.DIFF_SIDE_TAG
import io.github.johnnycube.pock8s.feature.detail.edit.DiffView
import io.github.johnnycube.pock8s.feature.detail.edit.EditFixtures
import io.github.johnnycube.pock8s.feature.detail.edit.EditStep
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyFixtures
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyIntent
import io.github.johnnycube.pock8s.feature.detail.manifest.ObjectStatus
import io.github.johnnycube.pock8s.ui.guard.DIFF_CONFIRMATION_BODY_TAG
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The confirmation of an apply and of an edit on a phone held sideways at 1.5 times the font (640 by 360 dp), at T3 (M4-8
 * A4b re-review L-c): the typed name and the buttons would leave the diff a sliver, so the whole review scrolls as one.
 * The diff comes first and has the height to be read, the confirmation is reached by scrolling, and the name typed there
 * confirms.
 */
@OptIn(ExperimentalTestApi::class)
class ConfirmationReachTest {
    private fun sideways(block: DesktopComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = WIDTH, height = HEIGHT, testTimeout = ScreenshotMatrix.TEST_TIMEOUT, block = block)

    private fun DesktopComposeUiTest.largeFont(content: @androidx.compose.runtime.Composable () -> Unit) = setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
            Themed(compactLight) { content() }
        }
    }

    /** The diff stands above the typed name and scrolls in most of the window's height, not in a sliver above it. */
    private fun DesktopComposeUiTest.diffFirstWithRoom() {
        val body = onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG).fetchSemanticsNode()
        assertTrue(body.boundsInRoot.height >= HEIGHT * density.density / 2, "the diff scrolls in ${body.boundsInRoot.height} px")
        val field = onNode(hasSetTextAction()).fetchSemanticsNode()
        assertTrue(body.positionInRoot.y < field.positionInRoot.y, "the diff first")
    }

    @Test
    fun anApplysTypedNameIsReachedBelowTheDiff() = sideways {
        val live = ApplyFixtures.reviewGrant()
        largeFont { remember { live }.Screen() }
        waitForIdle()
        diffFirstWithRoom()

        val apply = hasText("Apply clusterrole pod-reader") and hasClickAction()
        onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG).performScrollToNode(apply)
        onNode(hasSetTextAction()).performTextInput("pod-reader")
        waitForIdle()
        onNode(apply).assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(1, live.server.writes.sent.size)
        assertEquals(ObjectStatus.Applied, live.viewModel.state.value.objects.single().status)
    }

    @Test
    fun anEditsTypedNameIsReachedBelowTheDiff() = sideways {
        val live = EditFixtures.warnings()
        largeFont { live.Screen() }
        waitForIdle()
        diffFirstWithRoom()

        val save = hasText("Save deployment web") and hasClickAction()
        onNodeWithTag(DIFF_CONFIRMATION_BODY_TAG).performScrollToNode(save)
        onNode(hasSetTextAction()).performTextInput("web")
        waitForIdle()
        onNode(save).assertIsEnabled().performClick()
        waitForIdle()
        assertIs<EditStep.Saved>(live.viewModel.state.value.step)
    }

    private companion object {
        const val WIDTH = 640
        const val HEIGHT = 360
    }

    /** Emulator walk F4: a phone held sideways is wide and stays a phone, so nothing stands in two halves of its low window. */
    @Test
    fun aPhoneHeldSidewaysHasNoColumnsAndNoDiffSideBySide() {
        fun held(content: @androidx.compose.runtime.Composable () -> Unit, block: DesktopComposeUiTest.() -> Unit) =
            ScreenshotMatrix.renderSideways(ScreenshotTheme.DARK, content, block)

        held({ DetailFixtures.Screen(DetailFixtures.deploymentOverview(), ScreenshotSize.COMPACT) }) {
            onNodeWithTag(OVERVIEW_TAG).assertExists()
            onNodeWithTag(TREES_TAG).assertDoesNotExist()
        }
        val edit = EditFixtures.diff(DiffView.SIDE_BY_SIDE)
        held({ edit.Screen() }) {
            onNodeWithTag(DIFF_LINES_TAG).assertExists()
            onNodeWithTag(DIFF_SIDE_TAG).assertDoesNotExist()
        }
        val apply = ApplyFixtures.reviewChange().apply { viewModel.onIntent(ApplyIntent.ShowDiff(DiffView.SIDE_BY_SIDE)) }
        held({ apply.Screen() }) {
            onNodeWithTag(DIFF_LINES_TAG).assertExists()
            onNodeWithTag(DIFF_SIDE_TAG).assertDoesNotExist()
        }
    }

    /**
     * Second review M1: the review's buttons are above the software keyboard, on the edit screen and on the apply screen, on
     * a phone in portrait (the footer pinned) and on one held sideways (everything scrolls as one).
     */
    @Test
    fun theButtonsOfAReviewStandAboveTheKeyboard() {
        reviewAboveTheKeyboard(width = 412, height = 860, covered = 340)
        reviewAboveTheKeyboard(width = 915, height = 412, covered = 200)
    }

    private fun reviewAboveTheKeyboard(width: Int, height: Int, covered: Int) {
        val keyboard = WindowInsets(bottom = covered.dp)
        fun check(name: String, button: String, screen: @Composable () -> Unit) =
            runDesktopComposeUiTest(width = width, height = height, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                setContent { Themed(compactLight) { screen() } }
                waitForIdle()
                onNode(hasSetTextAction()).requestFocus()
                onNode(hasSetTextAction()).performTextInput(name)
                mainClock.advanceTimeBy(1_000)
                val node = onNode(hasText(button) and hasClickAction()).assertIsDisplayed().assertIsEnabled().fetchSemanticsNode()
                val whole = "$button, $width x $height: ${node.boundsInRoot} of ${node.size}"
                assertTrue(node.boundsInRoot.height >= node.size.height - 1, whole)
                assertTrue(node.boundsInRoot.bottom <= (height - covered) * density.density + 1, whole)
            }
        val edit = EditFixtures.warnings()
        check("web", "Save deployment web") { edit.Screen(keyboard) }
        val apply = ApplyFixtures.reviewGrant()
        check("pod-reader", "Apply clusterrole pod-reader") { apply.Screen(keyboard) }
    }
}
