package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.domain.usecase.write.InverseAction
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The screens' half of Android's **Time to take action**: a delete that waits asks the guard for the user's time, and a message
 * with Undo stays for it. The guard's half is in `WriteGateTest`.
 */
@OptIn(ExperimentalTestApi::class)
class TimeToActTest {
    private val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
    private val lab = WriteTarget("LAB", "homelab", Environment.LAB, "shop", "Deployment", listOf("web"))

    /** Asks for two minutes where there is something to press, and for no longer where there is only something to read. */
    private object TwoMinutes : AccessibilityManager {
        override fun calculateRecommendedTimeoutMillis(
            originalTimeoutMillis: Long,
            containsIcons: Boolean,
            containsText: Boolean,
            containsControls: Boolean,
        ): Long = if (containsControls) 2.minutes.inWholeMilliseconds else originalTimeoutMillis
    }

    private fun test(manager: AccessibilityManager?, content: @Composable () -> Unit, block: DesktopComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 400, height = 900, testTimeout = 5.minutes) {
            setContent {
                Pock8sTheme(ThemeVariant.DARK) { CompositionLocalProvider(LocalAccessibilityManager provides manager, content = content) }
            }
            block()
        }

    private fun askedForADelete(manager: AccessibilityManager?): Duration {
        val friction = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web", false)
        val step = ActionStep.Confirm(web, StandardAction.DELETE, lab, ActionFacts(StandardAction.DELETE), friction, DryRun.Accepted)
        val events = mutableListOf<ActionEvent>()
        test(manager, { ActionFlowHost(ActionFlowState(step), LayoutClass.COMPACT, onEvent = { events += it }) }) {
            onNode(hasSetTextAction()).performTextInput("web")
            onNode(hasText("Delete", substring = true) and hasClickAction()).performClick()
        }
        return events.filterIsInstance<ActionEvent.Confirmed>().single().cancelFor
    }

    @Test
    fun aDeleteAsksTheGuardForTheUsersTimeToAct() {
        assertEquals(2.minutes, askedForADelete(TwoMinutes))
        assertEquals(Duration.ZERO, askedForADelete(null), "without the setting the guard's own time holds")
    }

    @Test
    fun aPacksActionAsksForItToo() {
        val events = mutableListOf<PackEvent>()
        test(TwoMinutes, { PackConfirmation(PackSamples.suspendAccepted()) { events += it } }) {
            onNode(hasText("Suspend") and hasClickAction()).performClick()
        }
        assertEquals(2.minutes, events.filterIsInstance<PackEvent.Confirmed>().single().cancelFor)
    }

    /** [undo]: whether the message has something to press. When it goes, in seconds from its first frame, looked at each second. */
    private fun goesAfter(manager: AccessibilityManager?, undo: InverseAction?): Int {
        val notice = ActionNotice.Done(web, StandardAction.SCALE, ActionFacts(StandardAction.SCALE, 4, 2), false, undo)
        val events = mutableListOf<ActionEvent>()
        var seconds = 0
        test(manager, { ActionFlowHost(ActionFlowState(notice = notice), LayoutClass.COMPACT, onEvent = { events += it }) }) {
            mainClock.autoAdvance = false
            while (ActionEvent.NoticeExpired !in events && seconds < 200) {
                onNodeWithText("web", substring = true).assertExists()
                mainClock.advanceTimeBy(1.seconds.inWholeMilliseconds)
                seconds++
            }
        }
        return seconds
    }

    @Test
    fun aMessageWithUndoStaysForTheUsersTimeToAct() {
        val undo = InverseAction(StandardAction.SCALE, ActionInput.Replicas(4))
        assertEquals(2.minutes, goesAfter(TwoMinutes, undo).seconds)
        assertEquals(DONE_NOTICE_SHOWN, goesAfter(null, undo).seconds)
        assertEquals(DONE_NOTICE_SHOWN, goesAfter(TwoMinutes, undo = null).seconds, "nothing to press")
    }
}
