package io.github.johnnycube.pock8s.feature.terminal

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.terminal.TerminalKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The terminal's ViewModel on the real guard, gate and exec use case, with a scripted shell behind the fake exec port.
 * Nothing here runs the scheduler until idle: an open session checks its lease every second for as long as it runs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.harness() = TerminalHarness(testScheduler.timeSource)

    /**
     * The ViewModel's scope, in the test's background: an open session checks its lease every second, which would keep
     * a foreground scheduler busy for ever.
     */
    private fun TestScope.vmScope(): CoroutineScope =
        CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))

    private fun TestScope.open(
        h: TerminalHarness,
        cluster: ClusterId = h.lab,
        savedState: SavedStateHandle = SavedStateHandle(),
        drill: Boolean = true,
    ): TerminalViewModel = h.viewModel(dispatcher, cluster, savedState, scope = vmScope(), drill = drill)

    /** The view measured its size; the first size goes out at once. */
    private fun TestScope.measured(viewModel: TerminalViewModel, columns: Int = 80, rows: Int = 24) {
        viewModel.onIntent(TerminalIntent.Resize(columns, rows))
        runCurrent()
    }

    private fun TestScope.type(viewModel: TerminalViewModel, text: String) {
        viewModel.onIntent(TerminalIntent.Type(text))
        runCurrent()
    }

    private fun TestScope.key(viewModel: TerminalViewModel, key: TerminalKey) {
        viewModel.onIntent(TerminalIntent.Key(key))
        runCurrent()
    }

    private fun TestScope.command(viewModel: TerminalViewModel, line: String) {
        type(viewModel, line)
        key(viewModel, TerminalKey.Enter)
    }

    private val TerminalViewModel.screen: String get() = frame.value.text

    @Test
    fun onALabClusterTheShellOpensAtTheMeasuredSizeWithoutASheet() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        assertEquals(TerminalPhase.Connecting, vm.state.value.phase, "the shell waits for the view's size")
        assertTrue(h.port().opened.isEmpty())

        measured(vm, 100, 30)
        assertEquals(TerminalPhase.Running, vm.state.value.phase)
        assertEquals(listOf(TerminalSize(100, 30)), h.port().opened.single().resizes.value)
        assertEquals("$", vm.screen)
        assertEquals("LAB", vm.state.value.identity.clusterCode)

        command(vm, "echo hello")
        assertEquals("$ echo hello\nhello\n$", vm.screen)
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), h.log.entries.map { it.outcome })
    }

    @Test
    fun onProductionTheWindowOpensFirstAndThenTheContainersNameIsTyped() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h, h.prod)
        measured(vm)
        assertIs<TerminalPhase.NeedsWindow>(vm.state.value.phase)

        vm.onIntent(TerminalIntent.OpenWriteWindow)
        runCurrent()
        assertEquals(listOf<ReauthPurpose>(ReauthPurpose.OpenWriteWindow(h.prod)), h.prompt.asked)
        val confirm = assertIs<TerminalPhase.Confirm>(vm.state.value.phase)
        // The container, not the generated pod name.
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, "api", true), confirm.friction)
        assertEquals("PRD", confirm.target.clusterCode)
        assertTrue(h.port(h.prod).sent.isEmpty(), "nothing goes out before the name is typed")

        vm.onIntent(TerminalIntent.Confirm(Confirmation.Typed("api")))
        runCurrent()
        assertEquals(TerminalPhase.Running, vm.state.value.phase)
        assertEquals(1, h.port(h.prod).sent.size)
    }

    @Test
    fun aCancelledPromptLeavesTheNoticeAndOpensNothing() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        h.prompt.cancel = true
        val vm = open(h, h.prod)
        measured(vm)
        vm.onIntent(TerminalIntent.OpenWriteWindow)
        runCurrent()
        assertIs<TerminalPhase.NeedsWindow>(vm.state.value.phase)
        assertTrue(h.port(h.prod).tickets.isEmpty())
    }

    @Test
    fun ctrlAndAltLatchForTheNextKeyOnly() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        val process = h.port().opened.single()

        vm.onIntent(TerminalIntent.ToggleCtrl)
        assertTrue(vm.state.value.ctrl)
        type(vm, "c")
        assertFalse(vm.state.value.ctrl, "released after one key")
        assertEquals(listOf("CTRL-C"), h.shells.single().keys)

        vm.onIntent(TerminalIntent.ToggleAlt)
        type(vm, "xy")
        assertTrue(process.input.endsWith("\u001bxy"), "Alt applies to the first character only")

        vm.onIntent(TerminalIntent.ToggleCtrl)
        vm.onIntent(TerminalIntent.ToggleCtrl)
        type(vm, "c")
        assertTrue(process.input.endsWith("c"), "a second tap releases the latch")
    }

    @Test
    fun viRunsOnTheAlternateScreenWithApplicationCursorKeysAndSavesWithWq() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm, 40, 10)
        val shell = h.shells.single()

        key(vm, TerminalKey.Up)
        command(vm, "vi notes.txt")
        assertTrue(vm.frame.value.alternateScreen)
        assertTrue(vm.screen.endsWith("\"notes.txt\""), vm.screen)

        type(vm, "i")
        type(vm, "hello vi")
        assertTrue(vm.screen.startsWith("hello vi"), vm.screen)
        assertTrue(vm.screen.endsWith("-- INSERT --"), vm.screen)
        key(vm, TerminalKey.Left)
        key(vm, TerminalKey.Escape)
        type(vm, ":wq")
        key(vm, TerminalKey.Enter)

        assertEquals(mapOf("notes.txt" to "hello vi"), shell.files)
        assertFalse(vm.frame.value.alternateScreen)
        assertEquals(listOf("UP", "APP-LEFT", "ESC"), shell.keys, "arrows follow the cursor key mode vi set")
        assertEquals("$ vi notes.txt\n$", vm.screen, "the main screen comes back as it was")
    }

    @Test
    fun aResizeGoesToTheShellOnceTheSizeHoldsStill() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm, 80, 24)
        val process = h.port().opened.single()

        vm.onIntent(TerminalIntent.Resize(90, 24))
        advanceTimeBy(50.milliseconds)
        vm.onIntent(TerminalIntent.Resize(100, 30))
        advanceTimeBy(150.milliseconds)
        runCurrent()
        assertEquals(listOf(TerminalSize(80, 24)), process.resizes.value)

        advanceTimeBy(100.milliseconds)
        runCurrent()
        assertEquals(listOf(TerminalSize(80, 24), TerminalSize(100, 30)), process.resizes.value)
        assertEquals(100, vm.frame.value.columns)
        command(vm, "stty size")
        assertTrue(vm.screen.contains("30 100"), vm.screen)
    }

    @Test
    fun anExitShowsItsCodeAndOnlyReconnectOpensAgain() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        command(vm, "echo bye")
        command(vm, "exit 3")
        assertEquals(TerminalPhase.Exited(3), vm.state.value.phase)
        assertTrue(vm.screen.contains("bye"), "the last output stays in view")

        advanceTimeBy(2.minutes)
        assertEquals(1, h.port().opened.size, "nothing reconnects by itself")

        vm.onIntent(TerminalIntent.Reconnect)
        runCurrent()
        assertEquals(TerminalPhase.Running, vm.state.value.phase)
        assertEquals(2, h.port().opened.size)
        assertEquals("$", vm.screen, "a new shell on a clear screen")
        vm.onIntent(TerminalIntent.Scroll(24))
        runCurrent()
        assertTrue(vm.screen.contains("bye"), "the old output is in the scrollback: ${vm.screen}")
    }

    @Test
    fun theRoomBesideTheCardOfAnEndedShellIsNotTheSizeOfTheNext() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm, 80, 24)
        repeat(30) { command(vm, "echo line $it") }
        command(vm, "exit 3")

        // The card with the exit code takes six lines below the output.
        measured(vm, 80, 18)
        assertEquals(18, vm.frame.value.rows)
        assertTrue(vm.screen.endsWith("exit 3"), "the end of the output stays in view: ${vm.screen}")

        vm.onIntent(TerminalIntent.Reconnect)
        runCurrent()
        assertEquals(listOf(TerminalSize(80, 24)), h.port().opened.last().resizes.value)
        assertEquals(24, vm.frame.value.rows)
        measured(vm, 80, 24)
        advanceTimeBy(1.minutes)
        assertEquals(listOf(TerminalSize(80, 24)), h.port().opened.last().resizes.value, "no resize follows")
    }

    @Test
    fun aFailureSaysWhyAndIsLogged() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        h.port().refusal = { ExecFailure.ContainerNotRunning }
        val vm = open(h)
        measured(vm)
        assertEquals(TerminalPhase.Failed(TerminalFailure.Exec(ExecFailure.ContainerNotRunning)), vm.state.value.phase)
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.FAILED), h.log.entries.map { it.outcome })
    }

    @Test
    fun leavingTheScreenClosesTheShell() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        val process = h.port().opened.single()

        vm.onIntent(TerminalIntent.Leave)
        runCurrent()
        assertFalse(process.isOpen)
        assertEquals(TerminalPhase.Closed(TerminalClosed.BY_USER), vm.state.value.phase)
        assertEquals(Route.Detail(h.lab, TerminalHarness.pod), h.navigator.stack.value.top)
    }

    @Test
    fun anotherScreenOnTopClosesTheShellAndOpeningItAgainIsANewOne() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        h.navigator.back()
        runCurrent()
        assertFalse(h.port().opened.single().isOpen)
        advanceTimeBy(1.minutes)
        assertEquals(1, h.port().opened.size)

        h.navigator.drill(h.route())
        runCurrent()
        assertEquals(TerminalPhase.Running, vm.state.value.phase)
        assertEquals(2, h.port().opened.size)
    }

    /**
     * Back to the terminal from a screen drilled above it (the palette, My Access, a login prompt) is no tap on Shell:
     * it shows the closed state, and only Reconnect opens a new shell.
     */
    @Test
    fun backFromAScreenAboveShowsTheClosedStateAndOpensNothing() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        assertEquals(1, h.port().opened.size)
        h.navigator.drill(Route.Detail(h.lab, ObjectRef(GroupKind.POD, "shop", "other")))
        runCurrent()
        assertEquals(TerminalPhase.Closed(TerminalClosed.BY_USER), vm.state.value.phase)

        h.navigator.back()
        runCurrent()
        advanceTimeBy(1.minutes)
        assertEquals(TerminalPhase.Closed(TerminalClosed.BY_USER), vm.state.value.phase)
        assertEquals(1, h.port().opened.size, "no exec went out on Back")
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), h.log.entries.map { it.outcome })

        vm.onIntent(TerminalIntent.Reconnect)
        runCurrent()
        assertEquals(TerminalPhase.Running, vm.state.value.phase)
        assertEquals(2, h.port().opened.size)
    }

    /** The first show is saved at once, so a restore after a shell that never ran opens nothing either. */
    @Test
    fun aRestoredRouteAfterAFailedOpenOpensNothing() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val saved = SavedStateHandle()
        h.port().refusal = { ExecFailure.ContainerNotRunning }
        val first = open(h, savedState = saved)
        measured(first)
        assertEquals(TerminalPhase.Failed(TerminalFailure.Exec(ExecFailure.ContainerNotRunning)), first.state.value.phase)

        h.port().refusal = { null }
        val second = open(h, savedState = saved, drill = false)
        measured(second)
        assertEquals(TerminalPhase.Closed(TerminalClosed.RESTORED), second.state.value.phase)
        assertTrue(h.port().opened.isEmpty())
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.FAILED), h.log.entries.map { it.outcome })
    }

    /** A process that dies while the plan is still asked for comes back closed as well. */
    @Test
    fun theFirstShowIsSavedBeforeTheShellOpens() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val saved = SavedStateHandle()
        open(h, savedState = saved)
        // No size measured yet: the shell has not opened.
        assertTrue(h.port().opened.isEmpty())
        val second = open(h, savedState = saved, drill = false)
        measured(second)
        assertEquals(TerminalPhase.Closed(TerminalClosed.RESTORED), second.state.value.phase)
        assertTrue(h.port().opened.isEmpty())
    }

    /** A container name no API server returns never reaches a request, and the screen says no shell instead of crashing. */
    @Test
    fun aHostileContainerNameFailsWithoutARequest() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = h.viewModel(dispatcher, scope = vmScope(), container = "api\ncommand=rm")
        measured(vm)
        assertEquals(TerminalPhase.Failed(TerminalFailure.Exec(ExecFailure.UnknownContainer)), vm.state.value.phase)
        vm.onIntent(TerminalIntent.Reconnect)
        runCurrent()
        assertEquals(TerminalPhase.Failed(TerminalFailure.Exec(ExecFailure.UnknownContainer)), vm.state.value.phase)
        assertTrue(h.port().opened.isEmpty())
        assertTrue(h.log.entries.isEmpty())
    }

    @Test
    fun aLockOrTheBackgroundClosesTheShell() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        h.window.closeAll()
        advanceTimeBy(2.seconds)
        assertEquals(TerminalPhase.Closed(TerminalClosed.LOCKED), vm.state.value.phase)
        assertFalse(h.port().opened.single().isOpen)
    }

    @Test
    fun clearingTheViewModelClosesTheShell() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val scope = vmScope()
        val vm = h.viewModel(dispatcher, scope = scope)
        measured(vm)
        scope.cancel()
        runCurrent()
        assertFalse(h.port().opened.single().isOpen)
    }

    @Test
    fun aPasteWithALineBreakWaitsForTheUser() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        val process = h.port().opened.single()

        vm.onIntent(TerminalIntent.Paste("ls"))
        runCurrent()
        assertTrue(process.input.endsWith("ls"))

        vm.onIntent(TerminalIntent.Paste("echo one\nrm -rf /tmp/x\u001b[201~"))
        runCurrent()
        assertEquals(2, assertNotNull(vm.state.value.paste).lines)
        assertFalse(process.input.contains("rm"), "nothing of it goes out before the user says so")

        vm.onIntent(TerminalIntent.CancelPaste)
        runCurrent()
        assertNull(vm.state.value.paste)
        assertFalse(process.input.contains("rm"))

        vm.onIntent(TerminalIntent.Paste("echo two\necho three"))
        vm.onIntent(TerminalIntent.SendPaste)
        runCurrent()
        assertTrue(process.input.endsWith("echo two\recho three"), process.input)
    }

    /**
     * The steps of a check on an emulator, as the field hands them over: Ctrl from the key row interrupts, then a line
     * typed key by key runs whole, then a paste from Actions followed by the keyboard's Enter runs and prints, with and
     * without the shell's bracketed paste. On the emulator the line after Ctrl+C reached the shell as `echechos11ok`
     * and the pasted line printed nothing. Neither shows here, in the ViewModel, so the cause lies before it:
     * `TerminalInputConnectionTest` in app-android drives the field, and both are still open until an emulator says
     * more.
     */
    @Test
    fun afterCtrlCALineTypedKeyByKeyAndAPasteWithEnterRunWhole() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        val process = h.port().opened.single()

        type(vm, "sleep 30")
        vm.onIntent(TerminalIntent.ToggleCtrl)
        type(vm, "c")
        assertEquals(listOf("CTRL-C"), h.shells.single().keys)
        "echo s11ok".forEach { type(vm, it.toString()) }
        type(vm, "\n")
        assertTrue(vm.screen.lines().contains("s11ok"), vm.screen)

        vm.onIntent(TerminalIntent.Paste("echo s11paste"))
        runCurrent()
        assertNull(vm.state.value.paste, "one line goes without the prompt")
        type(vm, "\n")
        assertTrue(vm.screen.lines().contains("s11paste"), vm.screen)

        process.print("\u001b[?2004h")
        runCurrent()
        vm.onIntent(TerminalIntent.Paste("echo bracketed"))
        runCurrent()
        assertTrue(process.input.endsWith("\u001b[200~echo bracketed\u001b[201~"), process.input)
        type(vm, "\n")
        assertTrue(vm.screen.lines().contains("bracketed"), vm.screen)
    }

    /**
     * Text the keyboard puts in at once (a clipboard chip, an accessibility Paste, a dictation) takes the paste path when
     * it holds a line break or a control character: the prompt, then stripped and bracketed.
     */
    @Test
    fun textTheKeyboardInsertsAtOnceIsAPaste() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        val process = h.port().opened.single()
        process.print("\u001b[?2004h")
        runCurrent()

        edits("  ", "  echo one\nrm -rf /tmp/x\u001b[201~\n").forEach(vm::onIntent)
        runCurrent()
        assertEquals(2, assertNotNull(vm.state.value.paste).lines, "the line break at the end adds no line")
        assertFalse(process.input.contains("rm"), "nothing of it goes out before the user says so")

        vm.onIntent(TerminalIntent.SendPaste)
        runCurrent()
        assertTrue(process.input.contains("\u001b[200~echo one\rrm -rf /tmp/x[201~\r\u001b[201~"), process.input)

        // One line with an escape is a paste too: bracketed, the escape taken out, no prompt.
        vm.onIntent(TerminalIntent.Type("ls\u001b[201~; id"))
        runCurrent()
        assertNull(vm.state.value.paste)
        assertTrue(process.input.endsWith("\u001b[200~ls[201~; id\u001b[201~"), process.input)

        // Enter alone stays Enter, and plain words stay typing.
        val before = process.input.length
        vm.onIntent(TerminalIntent.Type("hello world"))
        vm.onIntent(TerminalIntent.Type("\n"))
        runCurrent()
        assertEquals("hello world\r", process.input.substring(before))
    }

    @Test
    fun aClipboardWriteFromThePodIsRefusedAndSaidOncePerSession() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        val process = h.port().opened.single()

        process.print("\u001b]52;c;c2VjcmV0\u0007")
        runCurrent()
        assertTrue(vm.state.value.clipboardRefused)
        vm.onIntent(TerminalIntent.DismissClipboardNotice)
        process.print("\u001b]52;c;c2VjcmV0\u0007")
        runCurrent()
        assertFalse(vm.state.value.clipboardRefused)
    }

    @Test
    fun aRestoredRouteShowsTheClosedStateAndOpensNothing() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val saved = SavedStateHandle()
        val first = open(h, savedState = saved)
        measured(first)
        first.onIntent(TerminalIntent.FontSize(18f))
        assertEquals(1, h.port().opened.size)

        val second = open(h, savedState = saved, drill = false)
        measured(second)
        assertEquals(TerminalPhase.Closed(TerminalClosed.RESTORED), second.state.value.phase)
        assertEquals(18f, second.state.value.fontSize)
        assertEquals(1, h.port().opened.size)

        second.onIntent(TerminalIntent.Reconnect)
        runCurrent()
        assertEquals(TerminalPhase.Running, second.state.value.phase)
    }

    /**
     * A program that asks for the cursor's position without end and never reads: the writer hangs in its write, and the
     * reports wait in the engine's queue of 16, which drops the rest. A key typed then has no more than those before it.
     */
    @Test
    fun aPodThatAsksAndNeverReadsGetsNoMoreReportsThanTheQueueHolds() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        val process = h.port().opened.single()
        val reads = CompletableDeferred<Unit>()
        process.beforeWrite = { reads.await() }
        val before = process.input.length
        repeat(200) {
            process.print("\u001b[6n")
            runCurrent()
        }
        vm.onIntent(TerminalIntent.Type("x"))
        reads.complete(Unit)
        runCurrent()

        val sent = process.input.substring(before)
        assertEquals(TerminalEngine.REPORT_QUEUE + 1, sent.count { it == 'R' }, "the one being written and the queue")
        assertTrue(sent.endsWith("x"), "$sent")
    }

    /**
     * A program asks for the cursor's position and reads the answer from its input, while the writer is busy and the user
     * types ahead: the answer goes before the keys typed after it, and an answer that comes later goes after them.
     */
    @Test
    fun reportsAndKeysReachTheProgramInTheOrderTheyCame() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm)
        val process = h.port().opened.single()
        val before = process.input.length
        val free = CompletableDeferred<Unit>()
        process.beforeWrite = { free.await() }
        vm.onIntent(TerminalIntent.Type("a"))
        runCurrent()
        process.print("\u001b[6n")
        runCurrent()
        vm.onIntent(TerminalIntent.Type("b"))
        process.print("\u001b[5n")
        runCurrent()
        vm.onIntent(TerminalIntent.Type("c"))
        free.complete(Unit)
        runCurrent()

        val sent = process.input.substring(before)
        assertTrue(Regex("a\u001b\\[\\d+;\\d+Rb\u001b\\[0nc").matches(sent), sent.replace('\u001b', '^'))
    }

    @Test
    fun aPageScrollsTheHeightLessOneLine() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm, 40, 10)
        command(vm, "seq 50")
        vm.onIntent(TerminalIntent.ScrollPages(2))
        runCurrent()
        assertEquals(18, vm.frame.value.scrolledBack)
        vm.onIntent(TerminalIntent.ScrollPages(-1))
        runCurrent()
        assertEquals(9, vm.frame.value.scrolledBack)
    }

    @Test
    fun editsTypeAgainWhatFollowsTheFirstDifference() {
        val back = TerminalIntent.Key(TerminalKey.Backspace)
        assertEquals(listOf(TerminalIntent.Type("o")), edits("ech", "echo"))
        assertEquals(List(3) { back } + TerminalIntent.Type("xc"), edits("abbc", "axc"))
        // One Backspace for a character of two halves, and never half of one.
        assertEquals(listOf(back), edits("a\uD83D\uDE00", "a"))
        assertEquals(listOf(back, TerminalIntent.Type("\uD83D\uDE01")), edits("\uD83D\uDE00", "\uD83D\uDE01"))
    }

    @Test
    fun typingWhileScrolledBackReturnsToThePrompt() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val vm = open(h)
        measured(vm, 40, 10)
        command(vm, "seq 50")
        vm.onIntent(TerminalIntent.Scroll(5))
        runCurrent()
        assertEquals(5, vm.frame.value.scrolledBack)
        type(vm, "x")
        assertEquals(0, vm.frame.value.scrolledBack)
    }

    /** Restored after the process died: the route is there before the cluster list has loaded. */
    @Test
    fun aRestoredTerminalNamesItsClusterOnceTheListIsThereAndNeverByItsId() = runTest(dispatcher, timeout = 20.seconds) {
        val h = harness()
        val saved = h.clusters.clusters.value
        h.clusters.clusters.value = emptyMap()
        val vm = h.viewModel(dispatcher, savedState = SavedStateHandle(mapOf("terminal.opened" to true)), scope = vmScope(), label = null)
        runCurrent()
        assertEquals(null, vm.state.value.identity.clusterCode)
        h.clusters.clusters.value = saved
        runCurrent()
        assertEquals("LAB", vm.state.value.identity.clusterCode)
    }
}
