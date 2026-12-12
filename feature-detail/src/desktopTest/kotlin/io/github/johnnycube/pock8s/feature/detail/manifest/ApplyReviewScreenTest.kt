package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The review on screen, as the independent review of A4b found it wanting: what the screen offers while a review is up. */
@OptIn(ExperimentalTestApi::class)
class ApplyReviewScreenTest {
    @Test
    fun theDefaultNamespaceCannotBeChangedWhileAReviewIsOnScreen() = uiTest(compactLight) {
        val live = ApplyFixtures.Live()
        setContent { Themed(compactLight) { live.Screen() } }
        live.paste(ApplyReviewTest.SETTINGS)
        waitForIdle()
        onNodeWithTag(APPLY_NAMESPACE_TAG).assertHasClickAction()

        onNodeWithTag(APPLY_REVIEW_BUTTON_TAG).performClick()
        waitForIdle()
        onNodeWithTag(APPLY_REVIEW_TAG).assertExists()
        onNodeWithTag(APPLY_NAMESPACE_TAG).assertHasNoClickAction()
        // Not even when asked for directly: no picker while the review is up.
        live.viewModel.onIntent(ApplyIntent.ChooseNamespace(true))
        waitForIdle()
        onNodeWithText(NAMESPACE_TITLE).assertDoesNotExist()
        assertIs<ApplyStep.Review>(live.viewModel.state.value.step)
    }

    /** L2, L3: a 409 at the apply changed nothing, though it was sent; "applied" claims no more than the server said. */
    @Test
    fun theOutcomesSayWhatHappenedAndNoMore() = uiTest(compactLight) {
        val live = ApplyFixtures.Live()
        val settings = ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")
        live.server.store(settings, ApplyReviewTest.SETTINGS)
        setContent { Themed(compactLight) { live.Screen() } }
        live.paste(ApplyReviewTest.SETTINGS.replace("fast", "slow"))
        waitForIdle()
        onNodeWithTag(APPLY_REVIEW_BUTTON_TAG).performClick()
        waitForIdle()
        live.server.beforeApply = { live.server.store(settings, ApplyReviewTest.SETTINGS.replace("fast", "other")) }
        onNode(hasText("Apply configmap settings") and hasClickAction()).performClick()
        waitForIdle()
        onNodeWithText("The object changed since your preview. Nothing was changed.").assertExists()

        live.server.beforeApply = {}
        onNodeWithText("Preview again").performClick()
        waitForIdle()
        onNode(hasText("Apply configmap settings") and hasClickAction()).performClick()
        waitForIdle()
        onNodeWithText("Applied. The server stored the object.").assertExists()
        // Announced to TalkBack: pock8s's own sentence, with a live region.
        onNode(hasText("Applied. The server stored the object.") and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
            .assertExists()
        onNodeWithText("as the dry run showed", substring = true).assertDoesNotExist()
    }

    /** L1: an unknown outcome has its own status, and its words stay above the text after Back to the manifest. */
    @Test
    fun anUnknownOutcomeStaysInViewAfterBackToTheManifest() = uiTest(compactLight) {
        val live = ApplyFixtures.unknown()
        setContent { Themed(compactLight) { live.Screen() } }
        waitForIdle()
        onNodeWithText("unknown, check it").assertExists()
        // Announced to TalkBack as the applied outcome is: pock8s's own words, with a live region (re-review nit).
        onNode(hasText("Outcome unknown") and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).assertExists()
        onNodeWithText("Back to the manifest").performClick()
        waitForIdle()
        onNodeWithTag(APPLY_OUTCOME_TAG).assertExists()
        onNodeWithText("Outcome unknown").assertExists()
        onNodeWithText("unknown, check it").assertExists()
        onNodeWithText("failed").assertDoesNotExist()
    }

    /** L7: Esc from the text is Back, which asks before the manifest goes. */
    @Test
    fun escFromTheTextAsksAsBackDoes() = uiTest(compactLight) {
        val live = ApplyFixtures.Live()
        setContent { Themed(compactLight) { live.Screen() } }
        live.paste(ApplyReviewTest.SETTINGS)
        waitForIdle()
        onNodeWithTag(APPLY_REVIEW_BUTTON_TAG).requestFocus()
        onNodeWithTag(APPLY_REVIEW_BUTTON_TAG).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(live.viewModel.state.value.confirmingLeave)
    }

    /** A typed default that no namespace can have is said, and not offered. */
    @Test
    fun aTypedNamespaceMustBeAName() = uiTest(compactLight) {
        val live = ApplyFixtures.picker()
        setContent { Themed(compactLight) { live.Screen() } }
        waitForIdle()
        onNodeWithTag(APPLY_NAMESPACE_FILTER_TAG).performTextInput("Shop_1")
        waitForIdle()
        onNodeWithText("Not a namespace name", substring = true).assertExists()
        onNodeWithText("Use Shop_1").assertDoesNotExist()
        onNodeWithTag(APPLY_NAMESPACE_FILTER_TAG).performTextClearance()
        onNodeWithTag(APPLY_NAMESPACE_FILTER_TAG).performTextInput("team-b")
        waitForIdle()
        onNodeWithText("Not a namespace name", substring = true).assertDoesNotExist()
    }

    private companion object {
        const val NAMESPACE_TITLE = "For objects that name no namespace. Changing it reads the manifest again."
    }
}
