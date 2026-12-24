package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test

/**
 * A shell's upgrade is sent once (kube-kmp 0.5.0): one refused as such (a 501 or 505) says that nothing started; one a
 * proxy answered with 502, 503 or 504, which may have passed it on, says only that the shell did not open; one whose
 * connect failed says that nothing was sent (B1 review).
 */
@OptIn(ExperimentalTestApi::class)
class TerminalFailureTextTest {
    private val identity = TerminalIdentity("LAB", Environment.LAB, "shop", "api-7d9c-x1", "api")

    private fun failed(failure: ExecFailure) = TerminalScreenState(identity, TerminalPhase.Failed(TerminalFailure.Exec(failure)))

    @Test
    fun aRefusedUpgradeSaysNothingStarted() = runDesktopComposeUiTest(width = 600, height = 800) {
        val state = failed(ExecFailure.Refused(501))
        setContent { Pock8sTheme(ThemeVariant.LIGHT) { TerminalScreen(state, TerminalFrame.blank(80, 24), onIntent = {}) } }
        onNodeWithText("The server refused to open the shell (501), so nothing started. Try again.", substring = true).assertExists()
    }

    @Test
    fun aGatewaysAnswerSaysOnlyThatTheShellDidNotOpen() = runDesktopComposeUiTest(width = 600, height = 800) {
        val state = failed(ExecFailure.DidNotOpen(503))
        setContent { Pock8sTheme(ThemeVariant.LIGHT) { TerminalScreen(state, TerminalFrame.blank(80, 24), onIntent = {}) } }
        onNodeWithText("The shell did not open (503).", substring = true).assertExists()
        onNodeWithText("nothing started", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun aFailedConnectSaysNothingWasSent() = runDesktopComposeUiTest(width = 600, height = 800) {
        val state = failed(ExecFailure.NotOpened)
        setContent { Pock8sTheme(ThemeVariant.LIGHT) { TerminalScreen(state, TerminalFrame.blank(80, 24), onIntent = {}) } }
        onNodeWithText("Not opened: the cluster could not be reached. Nothing started; open it again.", substring = true).assertExists()
    }

    /** A session that failed after the shell opened is no refusal: its words never say that nothing started. */
    @Test
    fun aFailureAfterTheShellOpenedNeverSaysNothingStarted() = runDesktopComposeUiTest(width = 600, height = 800) {
        val state = failed(ExecFailure.Kube(KubeFailure.Server(503, "gone")))
        setContent { Pock8sTheme(ThemeVariant.LIGHT) { TerminalScreen(state, TerminalFrame.blank(80, 24), onIntent = {}) } }
        onNodeWithText("nothing started", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun aShellThatPrintedTooFastSaysSo() = runDesktopComposeUiTest(width = 600, height = 800) {
        val state = failed(ExecFailure.OutputTooFast)
        setContent { Pock8sTheme(ThemeVariant.LIGHT) { TerminalScreen(state, TerminalFrame.blank(80, 24), onIntent = {}) } }
        onNodeWithText("The shell printed faster than this app could take in", substring = true).assertExists()
    }
}
