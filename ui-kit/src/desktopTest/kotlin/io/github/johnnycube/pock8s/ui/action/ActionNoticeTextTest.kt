package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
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

    @Test
    fun aRefusedConfirmationKeepsItsWords() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent { Notice(NotSentReason.REFUSED) }
        onNodeWithText("Cordon was refused before it went out. Nothing was sent.").assertExists()
        onNodeWithText(LAPSED).assertDoesNotExist()
    }

    @Composable
    private fun Notice(reason: NotSentReason) = Pock8sTheme(ThemeVariant.LIGHT) {
        ActionFlowHost(ActionFlowState(notice = ActionNotice.NotSent(NODE, StandardAction.CORDON, reason)), LayoutClass.COMPACT, onEvent = {})
    }

    private companion object {
        val NODE = ObjectRef(GroupKind.NODE, null, "node-1")
        const val LAPSED =
            "Not sent: the app locked or went to the background, the write window closed, or the confirmation ran out before it went " +
                "out. Nothing was sent."
    }
}
