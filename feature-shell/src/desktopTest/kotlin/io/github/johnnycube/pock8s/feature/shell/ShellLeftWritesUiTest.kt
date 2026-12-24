package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.ActionEvent
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.action.ActionNotice
import io.github.johnnycube.pock8s.ui.action.LEFT_WRITES_TAG
import io.github.johnnycube.pock8s.ui.action.LeftWriteEvent
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.action.PackActionState
import io.github.johnnycube.pock8s.ui.action.PackEvent
import io.github.johnnycube.pock8s.ui.action.PackNotice
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Fix review W1: a delete whose screen is not on the display can be cancelled on every screen, not only on Home. */
class ShellLeftWritesUiTest {
    private val prod = ShellHarness.PROD.id
    private val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
    private val target = WriteTarget("PRD", "production", Environment.PRODUCTION, "shop", "Deployment", listOf("web"))
    private val unknown = LeftWrites.Standard(7, prod, ActionFlowState(notice = ActionNotice.Unknown(web, StandardAction.DELETE, target)))

    private fun shell(
        state: ShellState,
        writes: List<LeftWrites>,
        size: ScreenshotSize = ScreenshotSize.COMPACT,
        block: DesktopComposeUiTest.(MutableList<ShellIntent>) -> Unit,
    ) {
        val sent = mutableListOf<ShellIntent>()
        ScreenshotMatrix.render(
            ScreenshotVariant(size, ScreenshotTheme.DARK),
            content = { ShellScreen(state, onIntent = { sent += it }, writes = writes) },
        ) { block(sent) }
    }

    @Test
    fun `a countdown shows with its Cancel below every screen at every width`() = ScreenshotSize.entries.forEach { size ->
        listOf(ShellSamples.home, ShellSamples.listShown, ShellSamples.detailShown).forEach { state ->
            // Handed over last, shown first: what can still be stopped is not scrolled away.
            shell(state, ShellSamples.leftWrites.reversed(), size) { sent ->
                val bar = onNodeWithTag(LEFT_WRITES_TAG).getUnclippedBoundsInRoot()
                val screen = onNodeWithTag(ShellTags.PRIMARY_PANE).getUnclippedBoundsInRoot()
                assertTrue(screen.bottom <= bar.top, "$size: over none of the screen")
                onNodeWithText("Cancel").assertIsDisplayed().performClick()
                assertEquals(ShellIntent.Write(LeftWriteEvent.Standard(1, ActionEvent.Cancel)), sent.last(), "$size")
            }
        }
    }

    /**
     * Fix review V1: the keyboard, opened by a filter, an edit or a terminal, covers the dock and what is just above it. The
     * bar then stands on the keyboard, and a screen that pads itself for the keyboard does not do so a second time.
     */
    @Test
    fun `the countdown and its Cancel stay above the keyboard`() {
        val windows = ScreenshotSize.entries.map { Triple(it, it.height, 320) } + Triple(ScreenshotSize.MEDIUM, SIDEWAYS, 200)
        windows.forEach { (size, height, keyboard) ->
            val insets = WindowInsets(bottom = keyboard.dp)
            val sent = mutableListOf<ShellIntent>()
            ScreenshotMatrix.render(
                ScreenshotVariant(size, ScreenshotTheme.DARK),
                height,
                content = {
                    ShellScreen(
                        ShellSamples.listShown,
                        onIntent = { sent += it },
                        writes = ShellSamples.leftWrites.reversed(),
                        keyboard = insets,
                    ) { Box(Modifier.fillMaxSize().windowInsetsPadding(insets).testTag(TYPING)) }
                },
            ) {
                val top = (height - keyboard).dp
                val cancel = onNodeWithText("Cancel").assertIsDisplayed()
                val bar = onNodeWithTag(LEFT_WRITES_TAG).getUnclippedBoundsInRoot()
                assertTrue(cancel.getUnclippedBoundsInRoot().bottom <= bar.bottom, "$size $height: Cancel is not scrolled away")
                assertTrue(bar.bottom <= top, "$size $height: the bar ends at ${bar.bottom}, the keyboard begins at $top")
                assertTrue(bar.bottom >= top - 16.dp, "$size $height: no gap below the bar, which ends at ${bar.bottom}")
                val pane = onNodeWithTag(ShellTags.PRIMARY_PANE).getUnclippedBoundsInRoot()
                val typing = onNodeWithTag(TYPING).getUnclippedBoundsInRoot()
                assertEquals(pane.bottom, typing.bottom, "$size $height: padded once")
                assertTrue(typing.height > 0.dp, "$size $height: the screen keeps some room")
                cancel.performClick()
                assertEquals(ShellIntent.Write(LeftWriteEvent.Standard(1, ActionEvent.Cancel)), sent.last(), "$size $height")
            }
        }
    }

    @Test
    fun `an unknown outcome is checked on its own cluster`() {
        shell(ShellSamples.listShown, listOf(unknown)) { sent ->
            onNodeWithText("Check").performClick()
            assertEquals(
                listOf(ActionEvent.NoticeShown, ActionEvent.Check).map { ShellIntent.Write(LeftWriteEvent.Standard(7, it)) },
                sent.filterIsInstance<ShellIntent.Write>(),
            )
            assertEquals(ShellIntent.OpenObject(prod, web), sent.last())
        }
        val pack = LeftWrites.Pack(8, prod, PackActionState(notice = PackNotice.Unknown(web, "Suspend", target)))
        shell(ShellSamples.listShown, listOf(pack)) { sent ->
            onNodeWithText("Check").performClick()
            assertEquals(ShellIntent.Write(LeftWriteEvent.Pack(8, PackEvent.DismissNotice)), sent[sent.lastIndex - 1])
            assertEquals(ShellIntent.OpenObject(prod, web), sent.last())
        }
    }

    /** Check opens the object above Home: over an edit it would throw the draft away. */
    @Test
    fun `an open edit offers no Check`() {
        val edit = ShellSamples.detailShown.copy(stack = ShellSamples.detailShown.stack.push(Route.Edit(prod, web)))
        shell(edit, listOf(unknown)) {
            onNodeWithText("Check").assertDoesNotExist()
            onNodeWithText("Dismiss").assertIsDisplayed()
        }
    }

    private companion object {
        const val TYPING = "typing"

        /** The height of a phone held sideways, in dp. */
        const val SIDEWAYS = 360
    }
}
