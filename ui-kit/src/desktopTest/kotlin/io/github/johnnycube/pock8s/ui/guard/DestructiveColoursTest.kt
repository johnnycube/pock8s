package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.material3.ButtonColors
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.activity.keptWhileBusy
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Duration.Companion.minutes

/** The button that destroys something is red while it can be pressed, in every theme, and stays so while it is busy. */
@OptIn(ExperimentalTestApi::class)
class DestructiveColoursTest {
    @Test
    fun anEnabledDestructiveConfirmButtonIsRed() = ThemeVariant.entries.forEach { theme ->
        runDesktopComposeUiTest(width = 400, height = 900, testTimeout = 5.minutes) {
            setContent {
                Pock8sTheme(theme) {
                    WriteConfirmation(
                        TARGET,
                        "The pod is deleted.",
                        ACTION,
                        Friction.ConfirmSheet(holdToConfirm = false),
                        onConfirm = {},
                        onCancel = {},
                        destructive = true,
                    )
                }
            }
            val button = onNode(hasText(ACTION) and hasClickAction()).assertIsEnabled()
            assertEquals(red(theme), button.mainColour(), "$theme")
        }
    }

    /** Held almost to the end, so the fill covers the button. */
    @Test
    fun aDestructiveHoldButtonFillsRed() = ThemeVariant.entries.forEach { theme ->
        runDesktopComposeUiTest(width = 400, height = 200, testTimeout = 5.minutes) {
            setContent { Pock8sTheme(theme) { HoldToConfirmButton(ACTION, onConfirmed = {}, Modifier.testTag("hold")) } }
            mainClock.autoAdvance = false
            onNodeWithTag("hold").performTouchInput { down(center) }
            mainClock.advanceTimeBy(900)
            assertEquals(red(theme), onNodeWithTag("hold").mainColour(), "$theme")
        }
    }

    @Test
    fun aBusyButtonKeepsItsColours() {
        val colors = ButtonColors(
            containerColor = Color.Red,
            contentColor = Color.White,
            disabledContainerColor = Color.Gray,
            disabledContentColor = Color.DarkGray,
        )
        val busy = colors.keptWhileBusy(true)
        assertEquals(Color.Red, busy.disabledContainerColor)
        assertEquals(Color.White, busy.disabledContentColor)
        assertEquals(colors, colors.keptWhileBusy(false), "disabled for another reason, it looks disabled")
        assertNotEquals(colors, busy)
    }

    private fun red(theme: ThemeVariant): Color = Pock8sColors.of(theme).status(HealthState.FAILED)

    /** The colour of most pixels: the fill, not the label on it. */
    private fun SemanticsNodeInteraction.mainColour(): Color {
        val pixels = captureToImage().toPixelMap()
        val all = (0 until pixels.height).flatMap { y -> (0 until pixels.width).map { x -> pixels[x, y] } }
        return all.groupingBy { it }.eachCount().maxBy { it.value }.key
    }

    private companion object {
        const val ACTION = "Delete pod"
        val TARGET = WriteTarget("PRD", "prod-eu-1", Environment.PRODUCTION, "shop", "Pod", listOf("web-1"))
    }
}
