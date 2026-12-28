package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.overlay.ProvideSheetCover
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** A notice stands at the bottom, where a sheet has its buttons and a list its last rows: it hides neither. */
@OptIn(ExperimentalTestApi::class)
class NoticeUnderSheetTest {
    private val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
    private val target = WriteTarget("PRD", "production", Environment.PRODUCTION, "shop", "Deployment", listOf("web"))
    private val failed = ActionNotice.Failed(web, StandardAction.RESTART, KubeFailure.Timeout)
    private val refused = PackNotice.Failed(web, "Suspend", KubeFailure.Timeout)

    private fun screen(content: @Composable () -> Unit, block: DesktopComposeUiTest.() -> Unit) =
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = { content() }, block = block)

    /** Also not marked as seen meanwhile, so nothing takes it away unread. */
    @Test
    fun aNoticeWaitsWhileItsOwnFlowHasASheetOpen() {
        val events = mutableListOf<Any>()
        var action by mutableStateOf(ActionFlowState(ActionStep.ScaleInput(web, "2", before = 2), notice = failed))
        screen({ ActionFlowHost(action, LayoutClass.COMPACT, onEvent = { events += it }) }) {
            onNodeWithText("Next").assertIsDisplayed()
            onNodeWithTag(ACTION_NOTICE_TAG).assertDoesNotExist()
            assertTrue(ActionEvent.NoticeShown !in events)
            action = action.copy(step = null)
            waitForIdle()
            onNodeWithTag(ACTION_NOTICE_TAG).assertIsDisplayed()
            assertTrue(ActionEvent.NoticeShown in events)
        }
        val pack = PackActionState(PackStep.Working(web, "Suspend"), notice = refused)
        screen({ PackActionHost(pack, LayoutClass.COMPACT, onEvent = {}) }) {
            onNodeWithTag(PACK_STEP_TAG).assertExists()
            onNodeWithTag(PACK_NOTICE_TAG).assertDoesNotExist()
        }
    }

    /** The detail has two flows, and the shell a picker: any sheet counts. A countdown stays, as it can still be cancelled. */
    @Test
    fun aNoticeWaitsUnderAnySheetAndACountdownDoesNot() {
        val counting = ActionStep.Counting(web, StandardAction.DELETE, target, ActionFacts(StandardAction.DELETE), 3.seconds, 5.seconds)
        var open by mutableStateOf(true)
        var action by mutableStateOf(ActionFlowState(notice = failed))
        screen({
            ProvideSheetCover {
                Box(Modifier.fillMaxSize()) {
                    if (open) Overlay("Another sheet", OverlayPlacement.BOTTOM_SHEET, onDismiss = {}) { Text("Its button") }
                    ActionFlowHost(action, LayoutClass.COMPACT, onEvent = {})
                    PackActionHost(PackActionState(notice = refused), LayoutClass.COMPACT, onEvent = {})
                }
            }
        }) {
            onNodeWithTag(ACTION_NOTICE_TAG).assertDoesNotExist()
            onNodeWithTag(PACK_NOTICE_TAG).assertDoesNotExist()
            action = ActionFlowState(counting)
            waitForIdle()
            onNodeWithTag(ACTION_NOTICE_TAG).assertIsDisplayed()
            action = ActionFlowState(notice = failed)
            open = false
            waitForIdle()
            onNodeWithTag(ACTION_NOTICE_TAG).assertIsDisplayed()
            onNodeWithTag(PACK_NOTICE_TAG).assertIsDisplayed()
        }
    }

    @Test
    fun whatStandsUnderANoticeEndsAboveIt() {
        var action by mutableStateOf(ActionFlowState())
        screen({
            val room = remember { NoticeRoom() }
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().endsAbove(room)) { Box(Modifier.fillMaxSize().testTag("list")) }
                ActionFlowHost(action, LayoutClass.COMPACT, onEvent = {}, room = room)
            }
        }) {
            fun end() = onNodeWithTag("list").getUnclippedBoundsInRoot().bottom
            assertEquals(ScreenshotSize.COMPACT.height.dp, end(), "without a notice it has all of the height")
            action = ActionFlowState(notice = failed)
            waitForIdle()
            assertTrue(end() <= onNodeWithTag(ACTION_NOTICE_TAG).getUnclippedBoundsInRoot().top, "ends at ${end()}")
            action = ActionFlowState()
            waitForIdle()
            assertEquals(ScreenshotSize.COMPACT.height.dp, end())
        }
    }
}
