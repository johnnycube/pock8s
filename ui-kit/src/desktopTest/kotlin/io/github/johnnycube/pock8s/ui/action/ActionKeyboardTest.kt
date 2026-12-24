package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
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

    private companion object {
        val NEAR = 60.dp
    }
}
