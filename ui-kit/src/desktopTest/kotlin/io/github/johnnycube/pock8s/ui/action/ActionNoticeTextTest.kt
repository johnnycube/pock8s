package io.github.johnnycube.pock8s.ui.action

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test

/**
 * The words of a write that was not sent, as the snackbar shows them: a confirmation that lapsed before the request went
 * out says so, and a refused one keeps its own words. The same sentence as poctos's for a lapsed write.
 */
@OptIn(ExperimentalTestApi::class)
class ActionNoticeTextTest {
    @Test
    fun aLapsedConfirmationSaysWhatMayHaveHappenedAndThatNothingWasSent() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent { Notice(NotSentReason.LAPSED) }
        onNodeWithText(LAPSED).assertExists()
    }

    /** A lapse before a second attempt, after the first was let go, says "Nothing more was sent" (followups 248). */
    @Test
    fun aLapseAfterAnAttemptSaysNothingMoreWasSent() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent { Notice(NotSentReason.LAPSED_AFTER_ATTEMPT) }
        onNodeWithText(
            "Not sent again: the app locked or went to the background, the write window closed, or the confirmation ran out " +
                "before the write was tried a second time. Nothing more was sent.",
        ).assertExists()
        onNodeWithText(LAPSED).assertDoesNotExist()
    }

    @Test
    fun aRefusedConfirmationKeepsItsWords() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent { Notice(NotSentReason.REFUSED) }
        onNodeWithText("Cordon was refused before it went out. Nothing was sent.").assertExists()
        onNodeWithText(LAPSED).assertDoesNotExist()
    }

    /**
     * A write sent once (kube-kmp 0.5.0) says what its failure means: a connect that failed sent nothing, a renewed
     * sign-in sent nothing twice, and a 429 changed nothing and names the server's wait when it gave one up to an hour.
     * A failure whose words say that nothing was changed is not prefixed with it again (B1 review): said once.
     */
    @Test
    fun aWriteSentOnceSaysWhatItsFailureMeans() = runDesktopComposeUiTest(width = 400, height = 600) {
        val failures = listOf(
            KubeFailure.Unreachable(nothingSent = true) to
                "Cordon failed: Not sent: the cluster could not be reached. Nothing was changed; confirm again to send.",
            KubeFailure.SignInRenewed to
                "Cordon failed: The cluster refused the sign-in, so nothing was changed and nothing was sent twice. The sign-in is " +
                "renewed now: confirm again to send.",
            KubeFailure.TooManyRequests(5, write = true) to
                "Cordon failed: The API server is busy (429) and changed nothing. Wait 5 s, then try again.",
            KubeFailure.TooManyRequests(write = true) to
                "Cordon failed: The API server is busy (429) and changed nothing. Try again later.",
            KubeFailure.TooManyRequests(86_400, write = true) to
                "Cordon failed: The API server is busy (429) and changed nothing. Try again later.",
            KubeFailure.AdmissionDenied(403, "no", byWebhookOrPolicy = true) to
                "Cordon failed: The cluster's admission control refused it (403), so nothing was changed: no",
            KubeFailure.Unreachable() to "Nothing was changed. Cordon failed: The cluster cannot be reached.",
        )
        var shown by mutableStateOf(failures.first().first)
        setContent { Failed(shown) }
        for ((failure, words) in failures) {
            shown = failure
            waitForIdle()
            onNodeWithText(words).assertExists()
            onNodeWithText("Nothing was changed. $words").assertDoesNotExist()
        }
    }

    /** A read's 429 does not say "changed nothing" (a read changes nothing anyway), and names a wait up to an hour. */
    @Test
    fun aReadsTooManyRequestsNamesOnlyTheWait() = runDesktopComposeUiTest(width = 400, height = 400) {
        val failures = listOf(
            KubeFailure.TooManyRequests(5) to "The API server is busy (429). Wait 5 s, then try again.",
            KubeFailure.TooManyRequests(3600) to "The API server is busy (429). Wait 3600 s, then try again.",
            KubeFailure.TooManyRequests(3601) to "The API server is busy (429). Try again later.",
            KubeFailure.TooManyRequests() to "The API server is busy (429). Try again later.",
        )
        var shown by mutableStateOf(failures.first().first)
        setContent { Pock8sTheme(ThemeVariant.LIGHT) { Text(failureText(shown)) } }
        for ((failure, words) in failures) {
            shown = failure
            waitForIdle()
            onNodeWithText(words).assertExists()
        }
    }

    @Composable
    private fun Failed(failure: KubeFailure) = Pock8sTheme(ThemeVariant.LIGHT) {
        val notice = ActionNotice.Failed(NODE, StandardAction.CORDON, failure)
        ActionFlowHost(ActionFlowState(notice = notice), LayoutClass.COMPACT, onEvent = {})
    }

    @Composable
    private fun Notice(reason: NotSentReason) = Pock8sTheme(ThemeVariant.LIGHT) {
        ActionFlowHost(ActionFlowState(notice = ActionNotice.NotSent(NODE, StandardAction.CORDON, reason)), LayoutClass.COMPACT, onEvent = {
        })
    }

    private companion object {
        val NODE = ObjectRef(GroupKind.NODE, null, "node-1")
        const val LAPSED =
            "Not sent: the app locked or went to the background, the write window closed, or the confirmation ran out before it went " +
                "out. Nothing was sent."
    }
}
