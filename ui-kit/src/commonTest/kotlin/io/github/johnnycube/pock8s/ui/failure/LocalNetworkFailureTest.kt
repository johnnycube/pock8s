package io.github.johnnycube.pock8s.ui.failure

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

class LocalNetworkFailureTest {
    private val lab = ServerOrigin(ServerScheme.HTTPS, "192.168.10.100", 6443)

    private fun denied(permission: LocalNetworkPermission) = KubeFailure.LocalNetworkDenied(lab, permission)

    @Test
    fun theTextExplainsFirstThenSaysItWasDeniedThenWhereToAllowIt() = runComposeUiTest(testTimeout = 5.minutes) {
        setContent {
            Column {
                Text(failureText(denied(LocalNetworkPermission.NOT_ASKED)))
                Text(failureText(denied(LocalNetworkPermission.DENIED)))
                Text(failureText(denied(LocalNetworkPermission.DENIED_PERMANENTLY)))
            }
        }
        onNodeWithText(
            "pock8s needs local network access to reach clusters on your LAN. 192.168.10.100 is on your local network.",
        ).assertExists()
        onNodeWithText("Local network access is denied, so pock8s cannot reach 192.168.10.100 on your LAN.").assertExists()
        onNodeWithText(
            "Local network access is denied and Android no longer asks. Allow it for pock8s in the app settings to reach 192.168.10.100.",
        ).assertExists()
    }

    @Test
    fun theActionGrantsAccessInPlaceInsteadOfRetrying() = runComposeUiTest(testTimeout = 5.minutes) {
        var resolved = 0
        var retried = 0
        setContent { FailureAction(denied(LocalNetworkPermission.DENIED), onRetry = { retried++ }, onResolve = { resolved++ }) }
        onNodeWithText("Grant access").performClick()
        assertEquals(1, resolved)
        assertEquals(0, retried)
    }

    @Test
    fun afterDontAskAgainTheActionOpensTheSettings() = runComposeUiTest(testTimeout = 5.minutes) {
        var resolved = 0
        setContent { FailureAction(denied(LocalNetworkPermission.DENIED_PERMANENTLY), onRetry = {}, onResolve = { resolved++ }) }
        onNodeWithText("Open settings").performClick()
        assertEquals(1, resolved)
    }
}
