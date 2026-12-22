package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test

/** The confirmation of a pack's action with its Call block (0.5 step A4b): T3 with the typed name, T2, and while the dry run runs. */
class PackActionScreenshotTest {
    @Test
    fun t3() = ScreenshotMatrix.capture("pack-action-t3", height = 1100) { Sheet(PackSamples.suspendAccepted()) }

    @Test
    fun t3LargeFont() = ScreenshotMatrix.captureLargeFont("pack-action-t3", height = 2600) { Sheet(PackSamples.suspendAccepted()) }

    @Test
    fun t2() = ScreenshotMatrix.capture("pack-action-t2", height = 1000) { Sheet(PackSamples.backupAccepted()) }

    @Test
    fun t2LargeFont() = ScreenshotMatrix.captureLargeFont("pack-action-t2", height = 2600) { Sheet(PackSamples.backupAccepted()) }

    @Test
    fun dryRunRunning() = ScreenshotMatrix.capture("pack-action-dry-run", height = 1000) { Sheet(PackSamples.suspendRunning()) }

    @androidx.compose.runtime.Composable
    private fun Sheet(step: PackStep.Confirm) = Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 560.dp)) {
        PackConfirmation(step) {}
    }
}
