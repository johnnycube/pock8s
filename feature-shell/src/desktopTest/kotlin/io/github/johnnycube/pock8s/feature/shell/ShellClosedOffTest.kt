package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.LEFT_WRITES_TAG
import io.github.johnnycube.pock8s.ui.context.ContextTags
import io.github.johnnycube.pock8s.ui.guard.WriteConfirmation
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.assertOnlyTheSheetIsInReach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What an open sheet covers or stands beside is out of reach of a screen reader and the keyboard, whoever opened it. */
@OptIn(ExperimentalTestApi::class)
class ShellClosedOffTest {
    private val list = Route.ResourceList(ClusterId("lab"), GroupKind.POD, NamespaceScope.Named("shop"))
    private val detail = Route.Detail(ClusterId("lab"), ObjectRef(GroupKind.POD, "shop", "api-1"))

    /** A list, and beside it a detail where the window has room for both. */
    private val both = ShellSamples.home.copy(stack = DrillStack(Route.Home, listOf(list, detail)))
    private var state by mutableStateOf(both)

    /** The route whose screen shows a sheet of its own. */
    private var sheetOf by mutableStateOf<Route?>(null)
    private val sent = mutableStateListOf<ShellIntent>()

    /** Compose of a desktop starts in keyboard mode; a finger on the screen is the other one. */
    private var touched by mutableStateOf(false)

    private fun shell(size: ScreenshotSize, block: DesktopComposeUiTest.() -> Unit) {
        state = both
        sheetOf = null
        sent.clear()
        ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = {
            val modes = LocalInputModeManager.current
            if (touched) modes.requestInputMode(InputMode.Touch)
            ShellScreen(
                state,
                onIntent = { sent += it },
                writes = ShellSamples.leftWrites,
                palette = { Overlay("Commands", OverlayPlacement.DIALOG, onDismiss = {}) { Text("Command") } },
                routeContent = { route ->
                    Box {
                        SheetRegion { TextButton({}, Modifier.testTag(button(route))) { Text("Button") } }
                        if (sheetOf == route) {
                            Overlay("Delete", OverlayPlacement.DIALOG, onDismiss = { sheetOf = null }) { Text("Sure?") }
                        }
                    }
                },
            )
        }, block = block)
    }

    private fun button(route: Route) = "button-${route::class.simpleName}"

    private fun ComposeUiTest.there(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.inReach(): Set<String> = CHROME.plus(listOf(button(list), button(detail))).filter { there(it) }.toSet()

    @Test
    fun `a picker, the palette and another app's request close off the screen and the chrome`() = ScreenshotSize.entries.forEach { size ->
        shell(size) {
            val before = inReach()
            assertTrue(before.size >= 4, "$size: $before")
            val sheets = listOf(
                both.copy(picker = ShellSamples.namespacePicker.picker),
                both.copy(picker = ShellSamples.kindPicker.picker),
                both.copy(picker = ShellSamples.clusterPicker.picker),
                both.copy(palette = PaletteRequest(1)),
                both.copy(openCluster = OpenClusterPrompt.NotFound(listOf("https://10.0.0.1:6443"))),
            )
            for (sheet in sheets) {
                state = sheet
                waitForIdle()
                // The scrim lies over the bar of the waiting writes, which only Android knows (SpokenShellTest).
                assertOnlyTheSheetIsInReach(alsoInReach = setOf(LEFT_WRITES_TAG))
                assertEquals(emptySet(), inReach(), "$size")
                if (sheet.picker != null) onNodeWithTag(PickerTags.SEARCH).assertExists()
                state = both
                waitForIdle()
                assertEquals(before, inReach(), "$size: everything is back")
            }
        }
    }

    /** A delete that counts down can be cancelled without closing the sheet first. */
    @Test
    fun `a sheet of a screen closes off the other pane and the chrome but not the waiting writes`() =
        ScreenshotSize.entries.forEach { size ->
            shell(size) {
                val before = inReach()
                for (route in listOf(list, detail).filter { there(button(it)) }) {
                    sheetOf = route
                    waitForIdle()
                    assertOnlyTheSheetIsInReach(alsoInReach = setOf(LEFT_WRITES_TAG))
                    assertEquals(emptySet(), inReach(), "$size")
                    onNode(hasText("Cancel") and hasAnyAncestor(hasTestTag(LEFT_WRITES_TAG))).assertExists()
                    sheetOf = null
                    waitForIdle()
                    assertEquals(before, inReach(), "$size: everything is back")
                }
            }
        }

    /** What the shell itself has to say stays readable beside a sheet, and can be dismissed. */
    @Test
    fun `a sheet of a screen leaves the notices of the shell in reach`() = ScreenshotSize.entries.forEach { size ->
        shell(size) {
            state = both.copy(notice = ShellNotice.SWITCH_FAILED, openedByRequest = ShellSamples.home.clusters.first().badge)
            sheetOf = if (there(button(detail))) detail else list
            waitForIdle()
            assertOnlyTheSheetIsInReach(alsoInReach = setOf(LEFT_WRITES_TAG, ShellTags.NOTICE, OpenClusterTags.OPENED))
            for (bar in listOf(ShellTags.NOTICE, OpenClusterTags.OPENED)) {
                onNode(hasText("Dismiss") and hasAnyAncestor(hasTestTag(bar))).assertExists()
            }
        }
    }

    @Test
    fun `no key but Esc acts behind a sheet`() = shell(ScreenshotSize.EXPANDED) {
        val shows = listOf<() -> Unit>({ sheetOf = detail }, { state = both.copy(picker = ShellSamples.kindPicker.picker) })
        shows.forEachIndexed { index, show ->
            show()
            waitForIdle()
            sent.clear()
            onRoot().performKeyInput {
                // The search field of the picker would type them.
                if (index == 0) listOf(Key.Zero, Key.L, Key.Slash).forEach { pressKey(it) }
                withKeyDown(Key.CtrlLeft) {
                    pressKey(Key.K)
                    pressKey(Key.One)
                }
            }
            waitForIdle()
            assertEquals(emptyList(), sent.toList(), "sheet $index")
            onRoot().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            if (index == 0) assertEquals(null, sheetOf) else assertEquals(listOf<ShellIntent>(ShellIntent.ClosePicker), sent.toList())
        }
    }

    /** The terminal asks in the screen itself, not in a sheet: typing there before a tap opened the palette over the question. */
    @Test
    fun `no key but Esc acts beside a question before a write`() {
        val intents = mutableListOf<ShellIntent>()
        val target = WriteTarget("PRD", "production", Environment.PRODUCTION, "shop", "Pod", listOf("web-1"))
        val friction = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web-1", false)
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK), content = {
            ShellScreen(ShellSamples.listShown, onIntent = intents::add, routeContent = {
                WriteConfirmation(target, "A shell.", "Open a shell in web-1", friction, onConfirm = {}, onCancel = {})
            })
        }) {
            intents.clear()
            onRoot().performKeyInput {
                listOf(Key.Zero, Key.L, Key.Slash).forEach { pressKey(it) }
                withKeyDown(Key.CtrlLeft) { pressKey(Key.K) }
            }
            waitForIdle()
            assertEquals(emptyList(), intents.toList())
            onRoot().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertEquals(listOf<ShellIntent>(ShellIntent.Back), intents.toList())
        }
    }

    @Test
    fun `Esc closes a sheet opened by touch and the screen behind stays`() = ScreenshotSize.entries.forEach { size ->
        touched = true
        shell(size) {
            sheetOf = if (there(button(detail))) detail else list
            waitForIdle()
            sent.clear()
            onRoot().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertEquals(null, sheetOf, "$size")
            assertEquals(emptyList(), sent.toList(), "$size")
        }
    }

    private companion object {
        val CHROME = listOf(
            ContextTags.CLUSTER,
            ContextTags.NAMESPACE,
            ContextTags.KIND,
            ContextTags.COMMAND,
            ContextTags.HOME,
            ShellTags.ACTIVITY_PANEL,
        )
    }
}
