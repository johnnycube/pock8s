package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test

/** What a scale's confirmation says it does, with the count's own plural (the emulator walk of 0.2.0 read "1 replicas"). */
@OptIn(ExperimentalTestApi::class)
class ActionScaleTextTest {
    @Test
    fun aScaleToOneSaysReplica() = runDesktopComposeUiTest(width = 400, height = 900) {
        setContent { Confirm(ActionFacts(StandardAction.SCALE, replicasBefore = 2, replicasAfter = 1)) }
        onNodeWithText("Runs 1 replica instead of 2.").assertExists()
    }

    @Test
    fun aScaleToTwoSaysReplicas() = runDesktopComposeUiTest(width = 400, height = 900) {
        setContent { Confirm(ActionFacts(StandardAction.SCALE, replicasBefore = 1, replicasAfter = 2)) }
        onNodeWithText("Runs 2 replicas instead of 1.").assertExists()
    }

    @Test
    fun aScaleToZeroSaysReplicas() = runDesktopComposeUiTest(width = 400, height = 900) {
        setContent { Confirm(ActionFacts(StandardAction.SCALE, replicasBefore = 1, replicasAfter = 0)) }
        onNodeWithText("Runs 0 replicas instead of 1.").assertExists()
    }

    @Test
    fun aScaleFromAnUnknownCountSaysReplicaToo() = runDesktopComposeUiTest(width = 400, height = 900) {
        setContent { Confirm(ActionFacts(StandardAction.SCALE, replicasAfter = 1)) }
        onNodeWithText("Runs 1 replica.").assertExists()
    }

    @Composable
    private fun Confirm(facts: ActionFacts) = Pock8sTheme(ThemeVariant.LIGHT) {
        val step = ActionStep.Confirm(WEB, StandardAction.SCALE, LAB, facts, Friction.ConfirmSheet(holdToConfirm = true))
        ActionFlowHost(ActionFlowState(step = step), LayoutClass.COMPACT, onEvent = {})
    }

    private companion object {
        val WEB = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
        val LAB = WriteTarget("LAB", "homelab", Environment.LAB, "shop", "Deployment", listOf("web"))
    }
}
