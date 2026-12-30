package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.testing.FakeShell
import io.github.johnnycube.pock8s.terminal.TerminalKey
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.overlay.ProvideSheetCover
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.testing.BackTester
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.readerSettles
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An interactive shell and `vi` in a UI test: the real screen and ViewModel on the real guard and gate, a scripted
 * shell behind the fake exec port. The test types through the terminal's input field and the key row, as the soft
 * keyboard and a finger would, and reads the screen through the nodes of its lines.
 */
@OptIn(ExperimentalTestApi::class)
class TerminalScreenTest {
    private val variant = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)

    private class Running(val harness: TerminalHarness, val viewModel: TerminalViewModel, val privacy: MarkingKeyboardPrivacy) {
        val shell: FakeShell get() = harness.shells.last()
        val process get() = harness.port().opened.last()
    }

    /** [around] is what the app has around the screen. */
    private fun terminalTest(
        around: @Composable (@Composable () -> Unit) -> Unit = { it() },
        block: DesktopComposeUiTest.(Running) -> Unit,
    ) = runDesktopComposeUiTest(
        width = variant.size.width,
        height = variant.size.height,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val harness = TerminalHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val viewModel = harness.viewModel(Dispatchers.Default.limitedParallelism(1), scope = scope)
        // Every test types through the field inside the keyboard privacy, as the app wraps it.
        val privacy = MarkingKeyboardPrivacy()
        try {
            setContent { Themed(variant) { privacy.Provide { around { TerminalRoute(viewModel) } } } }
            waitUntil(timeoutMillis = TIMEOUT) { harness.shells.isNotEmpty() && screen(viewModel).startsWith("$") }
            block(Running(harness, viewModel, privacy))
        } finally {
            scope.cancel()
        }
    }

    private fun screen(viewModel: TerminalViewModel) = viewModel.frame.value.text

    private fun DesktopComposeUiTest.type(text: String) {
        onNodeWithTag(TERMINAL_INPUT_TAG).performTextInput(text)
    }

    /** A key of the row; the row scrolls sideways when the keys do not fit, as a finger would scroll it. */
    private fun DesktopComposeUiTest.tapKey(label: String) {
        onNodeWithTag(keyTag(label)).performScrollTo().performClick()
    }

    private fun DesktopComposeUiTest.press(key: Key) {
        onNodeWithTag(TERMINAL_INPUT_TAG).requestFocus().performKeyInput { pressKey(key) }
    }

    private fun DesktopComposeUiTest.untilScreen(viewModel: TerminalViewModel, condition: (String) -> Boolean) {
        waitUntil(timeoutMillis = TIMEOUT) { condition(screen(viewModel)) }
    }

    private fun DesktopComposeUiTest.surfaceShows(text: String) {
        val line = SemanticsMatcher("a line of the terminal that shows $text") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("terminal-row:") &&
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.contains(text) }
        }
        waitUntil(timeoutMillis = TIMEOUT) { onAllNodes(line).fetchSemanticsNodes().isNotEmpty() }
    }

    /** A word the keyboard holds open can be a part of a password: Android writes the saved state to its own storage. */
    @Test
    fun theFieldOfTheKeyboardSavesNoText() = runDesktopComposeUiTest(testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
        val registry = SaveableStateRegistry(restoredValues = null) { true }
        setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                LocalTerminalKeyboard.current.Input({}, TerminalInputLink(), Modifier)
            }
        }
        fun texts(value: Any?): List<String> = when (value) {
            is CharSequence -> listOf(value.toString())
            is Iterable<*> -> value.flatMap(::texts)
            is Map<*, *> -> value.values.flatMap(::texts)
            else -> emptyList()
        }
        assertEquals(emptyList(), runOnIdle { texts(registry.performSave()) })
    }

    @Test
    fun anInteractiveShellTakesTypedTextKeysFromTheRowAndEnter() = terminalTest { session ->
        val vm = session.viewModel
        onNodeWithText("Running").assertIsDisplayed()
        type("echo hello from the pod")
        press(Key.Enter)
        untilScreen(vm) { it.contains("\nhello from the pod\n") }
        surfaceShows("hello from the pod")

        // Ctrl latches from the row and applies to the next typed key only.
        tapKey("CTRL")
        onNodeWithTag(keyTag("CTRL")).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Latched for the next key"))
        type("c")
        waitUntil(timeoutMillis = TIMEOUT) { "CTRL-C" in session.shell.keys }
        untilScreen(vm) { it.endsWith("^C\n$") }

        // The second page: symbols and Home and End; the arrows of the first page outside vi are plain cursor keys.
        tapKey("UP")
        tapKey("TAB")
        onNodeWithTag(keyTag("pages")).performClick()
        tapKey("|")
        tapKey("~")
        tapKey("HOME")
        waitUntil(timeoutMillis = TIMEOUT) { session.shell.keys.takeLast(3) == listOf("UP", "TAB", "HOME") }
        untilScreen(vm) { it.endsWith("$ |~") }

        // Backspace and Enter from a hardware keyboard.
        press(Key.Backspace)
        press(Key.Backspace)
        press(Key.Enter)
        untilScreen(vm) { it.endsWith("^C\n$\n$") }
        assertEquals(listOf(TerminalSize(vm.frame.value.columns, vm.frame.value.rows)), session.process.resizes.value)
    }

    private fun DesktopComposeUiTest.focusedTag(): String? =
        onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()?.config?.getOrNull(SemanticsProperties.TestTag)

    private fun DesktopComposeUiTest.leaveBy(shift: Boolean) {
        onNodeWithTag(TERMINAL_INPUT_TAG).requestFocus().performKeyInput {
            withKeyDown(Key.CtrlLeft) { if (shift) withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } else pressKey(Key.Tab) }
        }
        waitForIdle()
    }

    @Test
    fun theKeysAreTheShellsAsSoonAsItRunsAndAfterTheQuestionOfAPaste() = terminalTest { session ->
        waitForIdle()
        assertEquals(TERMINAL_INPUT_TAG, focusedTag())
        runOnUiThread { session.viewModel.onIntent(TerminalIntent.Paste("echo one\necho two\n")) }
        onNodeWithTag(PASTE_SEND_TAG).requestFocus().performKeyInput { pressKey(Key.Enter) }
        untilScreen(session.viewModel) { it.contains("\ntwo\n") }
        waitForIdle()
        assertEquals(TERMINAL_INPUT_TAG, focusedTag())
    }

    /** Enter at the question ran the line that stood in the shell under it. */
    @Test
    fun nothingTypedReachesTheShellUnderTheQuestionOfAPaste() = terminalTest { session ->
        type("echo under")
        untilScreen(session.viewModel) { it.endsWith("$ echo under") }
        val before = session.process.input
        runOnUiThread {
            session.viewModel.onIntent(TerminalIntent.Paste("echo one\necho two\n"))
            // Before the question is on the screen.
            session.viewModel.onIntent(TerminalIntent.Key(TerminalKey.Enter))
        }
        waitForIdle()
        assertNotEquals(TERMINAL_INPUT_TAG, focusedTag())
        onRoot().performKeyInput { listOf(Key.X, Key.Enter, Key.DirectionUp).forEach { pressKey(it) } }
        // What a soft keyboard commits and an accessibility service puts in ask nobody for the focus.
        val input = onNodeWithTag(TERMINAL_INPUT_TAG)
        listOf("typed", "\n", "all at once\nin two lines").forEach { text ->
            input.performSemanticsAction(SemanticsActions.InsertTextAtCursor) { it(AnnotatedString(text)) }
        }
        onNodeWithTag(TERMINAL_SURFACE_TAG).performClick()
        waitForIdle()
        assertNotEquals(TERMINAL_INPUT_TAG, focusedTag(), "a tap beside the question")
        onNodeWithTag(keyTag("ESC")).assertIsNotEnabled()
        onNodeWithTag(ACTIONS_TAG).performClick()
        onNodeWithTag(COPY_TAG).assertExists()
        onNodeWithTag(PASTE_TAG).assertDoesNotExist()
        onNodeWithTag(FONT_LARGER_TAG).performClick()
        waitForIdle()
        assertEquals(before, session.process.input)
        assertEquals("echo one\necho two\n", session.viewModel.state.value.paste?.text)

        // Tab goes round in the question, and Enter presses its button.
        val stops = List(3) {
            onRoot().performKeyInput { pressKey(Key.Tab) }
            waitForIdle()
            focusedTag()
        }
        assertEquals(listOf(null, PASTE_SEND_TAG, null), stops)
        onNodeWithText("Keep it out").assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertNull(session.viewModel.state.value.paste)
        assertEquals(before, session.process.input)
        assertEquals(TERMINAL_INPUT_TAG, focusedTag())
        onRoot().performKeyInput { pressKey(Key.Enter) }
        untilScreen(session.viewModel) { it.contains("\nunder\n") }
    }

    /** Back left the terminal, which ends the shell. */
    @Test
    fun escAndBackKeepAPasteOut() {
        val back = BackTester()
        terminalTest(around = { back.Provide(it) }) { session ->
            val before = session.process.input
            listOf("Esc" to { onRoot().performKeyInput { pressKey(Key.Escape) } }, "Back" to { assertTrue(runOnUiThread { back.press() }) })
                .forEach { (name, press) ->
                    runOnUiThread { session.viewModel.onIntent(TerminalIntent.Paste("echo one\necho two\n")) }
                    waitForIdle()
                    press()
                    waitForIdle()
                    assertNull(session.viewModel.state.value.paste, name)
                    assertEquals(before, session.process.input, name)
                    assertEquals(TERMINAL_INPUT_TAG, focusedTag(), name)
                }
            assertFalse(runOnUiThread { back.press() }, "without the question Back is the screen's")
            press(Key.Escape)
            waitUntil(timeoutMillis = TIMEOUT) { session.shell.keys == listOf("ESC") }
        }
    }

    @Test
    fun aScreenReaderComesToTheQuestionOfAPaste() {
        val reader = TestReader()
        terminalTest(around = { reader.ProvideScreen(it) }) { session ->
            reader.attach(this)
            readerSettles()
            reader.goTo(ACTIONS_TAG)
            runOnUiThread { session.viewModel.onIntent(TerminalIntent.Paste("echo one\necho two\n")) }
            readerSettles()
            assertEquals("Paste several lines?", reader.on)
        }
    }

    /** What puts text into the terminal's input, as a keyboard's connection that outlives the focus would. */
    private fun DesktopComposeUiTest.lateKeyboard(): (String) -> Unit {
        val insert = onNodeWithTag(TERMINAL_INPUT_TAG).fetchSemanticsNode().config[SemanticsActions.InsertTextAtCursor].action!!
        return { text ->
            runOnUiThread { insert(AnnotatedString(text)) }
            waitForIdle()
        }
    }

    @Test
    fun whatAKeyboardStillSendsUnderTheActionsMenuIsDropped() = terminalTest { session ->
        val type = lateKeyboard()
        onNodeWithTag(ACTIONS_TAG).performClick()
        onNodeWithTag(COPY_TAG).assertExists()
        type("under")
        onNodeWithTag(COPY_TAG).performClick()
        onNodeWithTag(COPY_TAG).assertDoesNotExist()
        type("after")
        untilScreen(session.viewModel) { it.endsWith("after") }
        assertEquals("$ after", screen(session.viewModel))
    }

    @Test
    fun whatAKeyboardStillSendsUnderASheetIsDropped() {
        var open by mutableStateOf(false)
        terminalTest(
            around = { screen ->
                ProvideSheetCover {
                    SheetRegion { screen() }
                    if (open) Overlay("A sheet", OverlayPlacement.BOTTOM_SHEET, onDismiss = { open = false }) { Text("Over the shell") }
                }
            },
        ) { session ->
            val type = lateKeyboard()
            open = true
            onNodeWithText("Over the shell").assertIsDisplayed()
            type("under")
            open = false
            waitForIdle()
            type("after")
            untilScreen(session.viewModel) { it.endsWith("after") }
            assertEquals("$ after", screen(session.viewModel))
        }
    }

    @Test
    fun ctrlShiftTabLeavesTheTerminalForActionsAndTheShellGetsNothing() = terminalTest { session ->
        val before = session.process.input
        leaveBy(shift = true)
        assertEquals(ACTIONS_TAG, focusedTag())
        assertEquals(before, session.process.input)
        onNodeWithTag(ACTIONS_TAG).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertEquals(TERMINAL_INPUT_TAG, focusedTag(), "Tab from Actions enters the terminal")
    }

    @Test
    fun ctrlTabLeavesTheTerminalForTheKeyRow() = terminalTest { session ->
        val before = session.process.input
        leaveBy(shift = false)
        assertEquals(keyTag("ESC"), focusedTag())
        assertEquals(before, session.process.input)
    }

    /** What stands over the surface comes before the key row. */
    @Test
    fun ctrlTabWhileScrolledBackGoesToTheWayBack() = terminalTest { session ->
        type("seq 200")
        press(Key.Enter)
        untilScreen(session.viewModel) { it.contains("\n200\n") }
        runOnUiThread { session.viewModel.onIntent(TerminalIntent.ScrollPages(1)) }
        waitUntil(timeoutMillis = TIMEOUT) { session.viewModel.frame.value.scrolledBack > 0 }
        leaveBy(shift = false)
        assertEquals(BOTTOM_TAG, focusedTag())
    }

    @Test
    fun tabGoesToTheShellAndTheFocusStays() = terminalTest { session ->
        press(Key.Tab)
        waitUntil(timeoutMillis = TIMEOUT) { "TAB" in session.shell.keys }
        assertEquals(TERMINAL_INPUT_TAG, focusedTag())
        press(Key.Escape)
        waitUntil(timeoutMillis = TIMEOUT) { "ESC" in session.shell.keys }
        assertEquals(TERMINAL_INPUT_TAG, focusedTag())
    }

    @Test
    fun theMenuNamesTheKeyThatLeavesTheTerminal() = terminalTest {
        onNodeWithTag(ACTIONS_TAG).requestFocus().performKeyInput { pressKey(Key.Enter) }
        onNodeWithTag(LEAVE_KEY_TAG).assertIsNotEnabled()
        onNodeWithText("Ctrl+Shift+Tab: leave the terminal").assertExists()
    }

    /** Without a keyboard there is no such key to name. */
    @Test
    fun aFingerFindsNoKeyInTheMenu() = terminalTest {
        onNodeWithTag(ACTIONS_TAG).performClick()
        onNodeWithTag(COPY_TAG).assertExists()
        onNodeWithTag(LEAVE_KEY_TAG).assertDoesNotExist()
    }

    /** The scrollback without a drag: a screen reader's scroll action, the Actions menu, and Shift with the page keys. */
    @Test
    fun theScrollbackIsReachedWithoutADrag() = terminalTest { session ->
        val vm = session.viewModel
        onNodeWithTag(ACTIONS_TAG).performClick()
        onNodeWithTag(SCROLL_UP_TAG).assertDoesNotExist()
        onNodeWithTag(FONT_SMALLER_TAG).performClick()
        // Smaller text makes room for more lines, and the terminal takes the new size a moment later, once it holds still.
        // A page is counted in lines, so the size the shell opened with and the new one must both have reached it.
        waitUntil(timeoutMillis = TIMEOUT) { session.process.resizes.value.size == 2 }
        type("seq 200")
        press(Key.Enter)
        untilScreen(vm) { it.contains("\n200\n") }
        val page = vm.frame.value.rows - 1
        fun untilScrolled(lines: Int) = waitUntil(timeoutMillis = TIMEOUT) { vm.frame.value.scrolledBack == lines }

        onNodeWithTag(ACTIONS_TAG).performClick()
        onNodeWithTag(SCROLL_DOWN_TAG).assertDoesNotExist()
        onNodeWithTag(SCROLL_UP_TAG).performClick()
        untilScrolled(page)
        waitForIdle()
        onNodeWithTag(ACTIONS_TAG).performClick()
        onNodeWithTag(SCROLL_DOWN_TAG).performClick()
        untilScrolled(0)

        val before = session.shell.keys.size
        onNodeWithTag(TERMINAL_INPUT_TAG).requestFocus()
            .performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.PageUp) } }
        untilScrolled(page)
        onNodeWithTag(TERMINAL_INPUT_TAG).performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.PageDown) } }
        untilScrolled(0)
        assertEquals(before, session.shell.keys.size, "nothing of it goes to the shell")

        waitForIdle()
        onNodeWithTag(TERMINAL_SURFACE_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -1_000_000f) }
        untilScrolled(vm.frame.value.scrollback)
        waitForIdle()
        onNodeWithTag(TERMINAL_SURFACE_TAG).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
        untilScrolled(0)
    }

    /**
     * A command can hold a password or a token: the keyboard is asked not to suggest or learn from what is typed, and for
     * a keyboard of keys (seen on an emulator: Gboard kept its suggestions with the two flags alone).
     */
    @Test
    fun theInputSitsInsideTheKeyboardPrivacyOnAKeyboardOfKeys() = terminalTest { session ->
        onNode(hasTestTag(TERMINAL_INPUT_TAG) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG)))
            .assertExists()
        onNode(hasTestTag(TERMINAL_INPUT_TAG) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.KEYS_ONLY_TAG)))
            .assertExists()
        assertTrue(session.privacy.wrapped >= 1)
    }

    @Test
    fun viOpensEditsWithTheKeyRowAndSavesWithWq() = terminalTest { session ->
        val vm = session.viewModel
        type("vi notes.txt")
        press(Key.Enter)
        waitUntil(timeoutMillis = TIMEOUT) { vm.frame.value.alternateScreen }
        untilScreen(vm) { it.endsWith("\"notes.txt\"") }

        type("i")
        untilScreen(vm) { it.endsWith("-- INSERT --") }
        type("hello vi")
        press(Key.Enter)
        type("second line")
        untilScreen(vm) { it.startsWith("hello vi\nsecond line") }
        tapKey("LEFT")
        tapKey("ESC")
        untilScreen(vm) { it.endsWith("\"notes.txt\"") }
        type(":wq")
        press(Key.Enter)

        waitUntil(timeoutMillis = TIMEOUT) { !vm.frame.value.alternateScreen }
        assertEquals(mapOf("notes.txt" to "hello vi\nsecond line"), session.shell.files)
        assertTrue("APP-LEFT" in session.shell.keys, "vi asked for application cursor keys: ${session.shell.keys}")
        untilScreen(vm) { it == "$ vi notes.txt\n$" }
    }

    @Test
    fun aResizeOfTheLayoutReachesTheShell() = runDesktopComposeUiTest(
        width = variant.size.width,
        height = variant.size.height,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val harness = TerminalHarness()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val vm = harness.viewModel(Dispatchers.Default.limitedParallelism(1), scope = scope)
        var width by mutableStateOf(380)
        try {
            // requiredSize: the window's constraints would otherwise stretch the box back to the window.
            setContent { Themed(variant) { Box(Modifier.requiredSize(width.dp, 600.dp)) { TerminalRoute(vm) } } }
            waitUntil(timeoutMillis = TIMEOUT) { harness.shells.isNotEmpty() }
            val first = harness.port().opened.single().resizes.value.single()

            width = 250
            waitUntil(timeoutMillis = TIMEOUT) { harness.port().opened.single().resizes.value.size == 2 }
            val second = harness.port().opened.single().resizes.value.last()
            // The identity strip may wrap onto another line at the narrower width, so the rows may change too.
            assertTrue(second.columns < first.columns, "$first, then $second")

            type("stty size")
            press(Key.Enter)
            untilScreen(vm) { it.contains("${second.rows} ${second.columns}") }
            assertEquals(second.columns, vm.frame.value.columns, "the screen reflowed to the same width")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun anExitShowsItsCodeAndReconnectIsATap() = terminalTest { session ->
        type("exit 3")
        press(Key.Enter)
        waitUntil(timeoutMillis = TIMEOUT) { session.viewModel.state.value.phase == TerminalPhase.Exited(3) }
        onNodeWithTag(TERMINAL_STATUS_TAG).assert(hasContentDescriptionOrText("Exited with code 3"))
        onNodeWithTag(KEY_ROW_TAG).assertDoesNotExist()
        onNodeWithTag(TERMINAL_INPUT_TAG).assertDoesNotExist()
        assertEquals(1, session.harness.port().opened.size)

        onNodeWithTag(RECONNECT_TAG).performClick()
        waitUntil(timeoutMillis = TIMEOUT) {
            session.harness.port().opened.size == 2 && session.viewModel.state.value.phase == TerminalPhase.Running
        }
        onNodeWithTag(KEY_ROW_TAG).assertIsDisplayed()
    }

    /** The first column began at x = 0, under the ring of the keyboard's focus. */
    @Test
    fun theFocusRingCoversNoCellAndTheShellHearsOfTheRoomInsideIt() = runDesktopComposeUiTest(testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
        val sizes = mutableListOf<TerminalIntent.Resize>()
        var cell = Cell(0f, 0f)
        setContent {
            Themed(variant) {
                val font = 13f
                cell = cellOf(rememberTextMeasurer(), Pock8sTheme.type.mono.copy(fontSize = font.sp, lineHeight = (font * LINE_HEIGHT).sp))
                Box(Modifier.requiredSize(WIDTH.dp, HEIGHT.dp)) {
                    TerminalSurface(TerminalFixtures.shell(38, 10), font, { if (it is TerminalIntent.Resize) sizes += it })
                }
            }
        }
        waitForIdle()
        val surface = onNodeWithTag(TERMINAL_SURFACE_TAG).getBoundsInRoot()
        val row = onNodeWithTag(terminalRowTag(0)).getBoundsInRoot()
        // Two lines of 1 dp each, and air.
        assertEquals(surface.left + 4.dp, row.left)
        assertEquals(surface.top + 4.dp, row.top)
        assertEquals(surface.right - 4.dp, row.right)
        assertEquals(
            TerminalIntent.Resize(((WIDTH - 8) / cell.width).toInt(), ((HEIGHT - 8) / cell.height).toInt()),
            sizes.distinct().single(),
        )
    }

    /** Above the keyboard of a phone held sideways there is room for two rows, and the edge may not take one of them. */
    @Test
    fun theEdgeTakesNoneOfTheFewRowsOfAPhoneHeldSideways() = runDesktopComposeUiTest(testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
        val rows = mutableListOf<Int>()
        var height by mutableStateOf(0.dp)
        setContent {
            Themed(variant) {
                val font = 13f
                val style = Pock8sTheme.type.mono.copy(fontSize = font.sp, lineHeight = (font * LINE_HEIGHT).sp)
                height = with(LocalDensity.current) { (cellOf(rememberTextMeasurer(), style).height * 2 + 1).toDp() }
                Box(Modifier.requiredSize(WIDTH.dp, height)) {
                    TerminalSurface(TerminalFixtures.shell(38, 2), font, { if (it is TerminalIntent.Resize) rows += it.rows })
                }
            }
        }
        waitForIdle()
        assertEquals(listOf(2), rows.distinct())
    }

    /** The card with the exit code covered the last lines. */
    @Test
    fun whatAnEndedShellPrintedStaysAboveItsCard() = terminalTest { session ->
        val vm = session.viewModel
        val before = vm.frame.value.rows
        repeat(before) {
            type("echo line $it")
            press(Key.Enter)
        }
        waitUntil(timeoutMillis = TIMEOUT) { screen(vm).contains("\nline ${before - 1}\n") }
        type("exit 3")
        press(Key.Enter)
        waitUntil(timeoutMillis = TIMEOUT) { vm.state.value.phase == TerminalPhase.Exited(3) }
        surfaceShows("exit 3")
        val card = onNode(hasText("Exited with code 3") and hasAnyAncestor(hasTestTag(TERMINAL_CARD_TAG))).getBoundsInRoot()
        val last = onNode(
            SemanticsMatcher("the line of the exit") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("terminal-row:") &&
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.contains("exit 3") }
            },
        ).getBoundsInRoot()
        assertTrue(last.bottom <= card.top, "the line at $last, the card's text at $card")
        assertTrue(onNodeWithTag(TERMINAL_SURFACE_TAG).getBoundsInRoot().bottom <= card.top)
    }

    @Test
    fun aMultiLinePasteAsksFirst() = terminalTest { session ->
        // As the Paste button hands it over; the clipboard itself is the platform's.
        runOnUiThread { session.viewModel.onIntent(TerminalIntent.Paste("echo one\necho two\u0007\n")) }
        onNodeWithText("Paste several lines?").assertIsDisplayed()
        onNodeWithText("The text has 2 lines", substring = true).assertIsDisplayed()
        // The prompt shows what would run, the bell as a visible mark.
        onNodeWithTag(PASTE_PREVIEW_TAG).assert(hasContentDescriptionOrText("echo two‹U+0007›"))
        // Two lines are shown whole, so nothing says "first … of".
        onNodeWithTag(PASTE_PREVIEW_CUT_TAG).assertDoesNotExist()
        assertTrue("echo one" !in session.process.input)
        onNodeWithTag(PASTE_SEND_TAG).performClick()
        untilScreen(session.viewModel) { it.contains("\none\n") && it.contains("\ntwo\n") }
    }

    /** A cut preview says how much of the text it shows. */
    @Test
    fun aLongPasteSaysItShowsOnlyItsFirstLines() = terminalTest { session ->
        val text = (1..9).joinToString("\n") { "echo line$it" } + "\n"
        runOnUiThread { session.viewModel.onIntent(TerminalIntent.Paste(text)) }
        onNodeWithText("The text has 9 lines", substring = true).assertIsDisplayed()
        onNodeWithTag(PASTE_PREVIEW_CUT_TAG).assert(hasContentDescriptionOrText("First 6 of 9 lines")).assertIsDisplayed()
        onNodeWithTag(PASTE_PREVIEW_TAG).assert(hasContentDescriptionOrText("echo line6"))
        onNodeWithTag(PASTE_PREVIEW_TAG).assert(!hasContentDescriptionOrText("echo line7"))
        onNodeWithTag(PASTE_SEND_TAG).performClick()
        // The whole text goes out, not the preview.
        untilScreen(session.viewModel) { it.contains("\nline9\n") }
    }

    @Test
    fun theKeyRowSpeaksItsKeys() = terminalTest { session ->
        listOf("Escape", "Tab", "Control", "Alt", "Left", "Down", "Up", "Right").forEach {
            onNode(hasContentDescription(it)).assertExists()
        }
        onNode(hasContentDescription("More keys")).assertIsDisplayed()
        onNodeWithTag(TERMINAL_SURFACE_TAG).assert(hasContentDescription("Terminal, ", substring = true))
        onNodeWithTag(TERMINAL_INPUT_TAG).assert(hasContentDescription("Terminal input. Ctrl+Shift+Tab leaves it."))
        // The names stay whole; the actions are in one menu.
        onNodeWithTag(IDENTITY_TAG).assert(hasContentDescriptionOrText("shop/api-1/api"))
        onNodeWithTag(ACTIONS_TAG).assert(hasContentDescription("Terminal actions")).performClick()
        onNodeWithTag(PASTE_TAG).assertIsDisplayed()
        onNodeWithTag(COPY_TAG).assertIsDisplayed()
        onNodeWithTag(DISCONNECT_TAG).performClick()
        waitUntil(timeoutMillis = TIMEOUT) { session.viewModel.state.value.phase == TerminalPhase.Closed(TerminalClosed.BY_USER) }
        onNodeWithTag(ACTIONS_TAG).performClick()
        onNodeWithTag(COPY_TAG).assertIsDisplayed()
        onNodeWithTag(PASTE_TAG).assertDoesNotExist()
        onNodeWithTag(DISCONNECT_TAG).assertDoesNotExist()
    }

    private fun hasContentDescriptionOrText(text: String) = SemanticsMatcher("says $text") { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.contains(text) } ||
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.contains(text) }
    }

    private companion object {
        const val TIMEOUT = 10_000L
        const val WIDTH = 316
        const val HEIGHT = 200
    }
}
