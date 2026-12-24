package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.ui.guard.TYPED_CONFIRMATION_TAG
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Fix review V1, on the write's own screen: typing in the list's filter does not hide the countdown and its Cancel. */
@OptIn(ExperimentalTestApi::class)
class ActionKeyboardTest {
    private val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
    private val target = WriteTarget("PRD", "production", Environment.PRODUCTION, "shop", "Deployment", listOf("web"))
    private val keyboard = WindowInsets(bottom = 320.dp)

    /** [button] of [host], on a screen above a dock, ends between the keyboard and [NEAR] above it. */
    private fun standsOnTheKeyboard(button: String, host: @Composable () -> Unit) = ScreenshotMatrix.render(
        ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
        content = {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) { host() }
                Box(Modifier.fillMaxWidth().height(92.dp))
            }
        },
    ) {
        val top = (ScreenshotSize.COMPACT.height - 320).dp
        val bottom = onNodeWithText(button).getUnclippedBoundsInRoot().bottom
        assertTrue(bottom <= top, "$button ends at $bottom, the keyboard begins at $top")
        assertTrue(bottom >= top - NEAR, "$button ends at $bottom, far above the keyboard at $top")
    }

    @Test
    fun aStandardActionsCountdownStandsOnTheKeyboard() = standsOnTheKeyboard("Cancel") {
        val step = ActionStep.Counting(web, StandardAction.DELETE, target, ActionFacts(StandardAction.DELETE), 3.seconds, 5.seconds)
        ActionFlowHost(ActionFlowState(step), LayoutClass.COMPACT, onEvent = {}, keyboard = keyboard)
    }

    @Test
    fun aPacksOutcomeStandsOnTheKeyboard() = standsOnTheKeyboard("Dismiss") {
        val notice = PackNotice.Unknown(web, "Suspend", target)
        PackActionHost(PackActionState(notice = notice), LayoutClass.COMPACT, onEvent = {}, keyboard = keyboard)
    }

    /** Emulator walk F11: the sheet stood a dock's height above the keyboard. */
    @Test
    fun aSheetStandsOnTheKeyboard() = standsOnTheKeyboard("Next") {
        ActionFlowHost(ActionFlowState(ActionStep.ScaleInput(web, "2", before = 2)), LayoutClass.COMPACT, onEvent = {}, keyboard = keyboard)
    }

    /** Emulator walk F11: while the name is typed, the buttons that end the confirmation stay above the keyboard. */
    @Test
    fun theButtonsOfATypedConfirmationStayAboveTheKeyboard() {
        val friction = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web", false)
        val facts = ActionFacts(StandardAction.DELETE)
        val step = ActionStep.Confirm(web, StandardAction.DELETE, target, facts, friction, DryRun.Accepted)
        // A phone in portrait with a tall keyboard, and one held sideways.
        listOf(860 to 520, 412 to 200).forEach { (height, covered) ->
            ScreenshotMatrix.render(
                ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
                height = height,
                content = {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            val open = WindowInsets(bottom = covered.dp)
                            ActionFlowHost(ActionFlowState(step), LayoutClass.COMPACT, onEvent = {}, keyboard = open)
                        }
                        Box(Modifier.fillMaxWidth().height(92.dp))
                    }
                },
            ) {
                onNodeWithTag(TYPED_CONFIRMATION_TAG).requestFocus()
                waitForIdle()
                val bottom = onNodeWithText("Cancel").assertIsDisplayed().getUnclippedBoundsInRoot().bottom
                assertTrue(bottom <= (height - covered).dp, "$height: Cancel ends at $bottom, the keyboard begins at ${height - covered}")
            }
        }
    }

    /** A room lower than the field and the buttons together: the field and the button that confirms stay in it. */
    @Test
    fun theFieldAndTheConfirmingButtonStayInTheLowestRoom() {
        val friction = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web", false)
        val step = ActionStep.Confirm(web, StandardAction.DELETE, target, ActionFacts(StandardAction.DELETE), friction, DryRun.Accepted)
        // Sideways under a tall keyboard, and a short phone whose buttons take two lines at twice the font.
        listOf(Triple(915, 412 to 240, 1f), Triple(360, 640 to 400, 2f)).forEach { (width, room, font) ->
            val (height, covered) = room
            runDesktopComposeUiTest(width = width, height = height, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                        Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                            val open = WindowInsets(bottom = covered.dp)
                            ActionFlowHost(ActionFlowState(step), LayoutClass.COMPACT, onEvent = {}, keyboard = open)
                        }
                    }
                }
                onNodeWithTag(TYPED_CONFIRMATION_TAG).requestFocus()
                onNodeWithTag(TYPED_CONFIRMATION_TAG).performTextInput("web")
                waitForIdle()
                val confirm = hasText("Delete deployment") and hasClickAction()
                listOf(hasTestTag(TYPED_CONFIRMATION_TAG), confirm).forEach { part ->
                    val node = onNode(part).assertIsDisplayed().fetchSemanticsNode()
                    val whole = node.size.height
                    assertTrue(node.boundsInRoot.height >= whole - 1, "$width: ${node.boundsInRoot.height} of $whole px are seen")
                    assertTrue(node.boundsInRoot.bottom <= (height - covered) * density.density + 1, "$width: behind the keyboard")
                }
                // Cancel is one scroll away, and the field keeps the focus and its text while the button moves.
                onNodeWithTag(TYPED_CONFIRMATION_TAG).assertIsFocused()
                onNode(confirm).assertIsEnabled()
                onNodeWithText("Cancel").performScrollTo().assertIsDisplayed()
            }
        }
    }

    private companion object {
        val NEAR = 60.dp
    }
}
