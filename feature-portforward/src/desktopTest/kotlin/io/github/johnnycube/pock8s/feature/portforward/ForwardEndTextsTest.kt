package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.material3.Text
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes

/** What the tray says about how a forward ended. */
class ForwardEndTextsTest {
    /**
     * A connection that was not the confirmed request fails the forward with words of its own: before, it stopped "when the
     * app locked", which sent the user looking for a lock that never happened.
     */
    @Test
    fun aMismatchedConnectionIsNotTheLock() = runComposeUiTest(testTimeout = 5.minutes) {
        setContent { Text(endText(PortForwardState.Failed(PortForwardFailure.ConnectionMismatch)).orEmpty()) }
        onNodeWithText(
            "A connection of this forward was not opened: it was not the request you confirmed. Nothing of it was sent, and the forward ended.",
        ).assertExists()
        onNodeWithText("Stopped when the app locked.").assertDoesNotExist()
    }

    @Test
    fun theLockKeepsItsOwnWords() = runComposeUiTest(testTimeout = 5.minutes) {
        setContent { Text(endText(PortForwardState.Stopped(PortForwardStopReason.LOCKED, 40211)).orEmpty()) }
        onNodeWithText("Stopped when the app locked.").assertExists()
    }

    /** The line above says "Stopped" already; "Stopped." under it said nothing more. */
    @Test
    fun aForwardTheUserStoppedSaysSoOnce() = runComposeUiTest(testTimeout = 5.minutes) {
        val stopped = PortForwardState.Stopped(PortForwardStopReason.USER, 40211)
        setContent { Text(listOfNotNull(stateWord(stopped), endText(stopped)).joinToString(" / ")) }
        onNodeWithText("Stopped").assertExists()
    }
}
