package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/** The write confirmations by friction, the dry-run preview, the snackbars and the read-only notice. */
class WriteConfirmationScreenshotTest {
    @Test
    fun sheets() = ScreenshotMatrix.capture("write-confirmation") { Sheets() }

    @Test
    fun sheetsLargeFont() = ScreenshotMatrix.captureLargeFont("write-confirmation", height = 1500) { Sheets() }

    @Test
    fun typed() = ScreenshotMatrix.capture("write-confirmation-typed", height = 760) { Typed() }

    @Test
    fun typedLargeFont() = ScreenshotMatrix.captureLargeFont("write-confirmation-typed", height = 1900) { Typed() }

    @Test
    fun snackbars() = ScreenshotMatrix.capture("write-snackbars", height = 860) { Snackbars() }

    @Test
    fun snackbarsLargeFont() = ScreenshotMatrix.captureLargeFont("write-snackbars", height = 2700) { Snackbars() }

    /** Held past the second: the button is full and says to let go, which is what confirms. */
    @Test
    fun holdReady() = ScreenshotMatrix.capture(
        "hold-to-confirm-ready",
        sizes = listOf(ScreenshotSize.COMPACT),
        height = 120,
        interact = {
            onNodeWithContentDescription("Scale deployment").performTouchInput { down(center) }
            mainClock.advanceTimeBy(1_500)
        },
    ) { Box(Modifier.padding(16.dp)) { HoldToConfirmButton("Scale deployment", onConfirmed = {}, destructive = false) } }

    /** Another app's window over the screen: the tap does nothing and the sheet says why, above the button (review M5). */
    @Test
    fun obscured() = ScreenshotMatrix.capture(
        "write-confirmation-obscured",
        sizes = listOf(ScreenshotSize.COMPACT),
        height = 420,
        interact = {
            onNode(hasText("Delete config map") and hasClickAction()).performTouchInput { click() }
            onNodeWithTag(OBSCURED_TOUCH_TAG).assertExists()
        },
    ) {
        CompositionLocalProvider(LocalObscuredTouches provides ObscuredTouches { true }) {
            WriteConfirmation(
                target = DELETE,
                consequence = "The config map is deleted.",
                action = "Delete config map",
                friction = Friction.ConfirmSheet(holdToConfirm = false),
                onConfirm = { error("confirmed under another app's window") },
                onCancel = {},
                destructive = true,
            )
        }
    }

    @Composable
    private fun Sheets() = Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 560.dp)) {
        WriteConfirmation(
            target = SCALE,
            consequence = "The deployment runs 2 pods instead of 4.",
            action = "Scale deployment",
            friction = Friction.ConfirmSheet(holdToConfirm = false),
            onConfirm = {},
            onCancel = {},
        )
        WriteConfirmation(
            target = SCALE.copy(clusterCode = "PRD", clusterName = "prod-eu-1", environment = Environment.PRODUCTION),
            consequence = "The deployment runs 2 pods instead of 4.",
            action = "Scale deployment",
            friction = Friction.ConfirmSheet(holdToConfirm = true),
            onConfirm = {},
            onCancel = {},
            dryRun = DryRunState.Accepted(listOf("Deployment" to 1)),
            onDryRun = {},
        )
    }

    @Composable
    private fun Typed() = Column(Modifier.widthIn(max = 560.dp)) {
        WriteConfirmation(
            target = DELETE,
            consequence = "The config map is deleted. Pods that mount it fail to start again.",
            action = "Delete config map",
            friction = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "checkout-settings", false),
            onConfirm = {},
            onCancel = {},
            destructive = true,
            dryRun = DryRunState.Refused("You may not delete config maps in shop."),
            onDryRun = {},
        )
    }

    @Composable
    private fun Snackbars() = Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        DelayedWriteSnackbar("Deleting config map checkout-settings", Environment.PRODUCTION, "PRD", 3.2.seconds, 5.seconds, onCancel = {})
        UndoSnackbar("Scaled web to 2 replicas", onUndo = {})
        UnknownOutcomeSnackbar(DELETE, onCheck = {}, onDismiss = {})
        ReadOnlyNotice(DELETE, minutes = 10, onOpenWindow = {}, onCancel = {})
    }

    private companion object {
        val SCALE = WriteTarget("STG", "staging-eu", Environment.STAGING, "shop", "Deployment", listOf("web"))
        val DELETE = WriteTarget("PRD", "prod-eu-1", Environment.PRODUCTION, "shop", "ConfigMap", listOf("checkout-settings"))
    }
}
