package io.github.johnnycube.pock8s.feature.terminal

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import io.github.johnnycube.pock8s.domain.model.ExecConnection
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.usecase.exec.ExecProgress
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.WindowRequest
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.terminal.InputModes
import io.github.johnnycube.pock8s.terminal.KeyEncoder
import io.github.johnnycube.pock8s.terminal.KeyModifiers
import io.github.johnnycube.pock8s.terminal.TerminalKey
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.guard.confirmationWithoutSheet
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

data class TerminalArgs(
    val cluster: ClusterId,
    val pod: ObjectRef,
    val container: String,
    val clusterLabel: String? = null,
) {
    val route: Route.Terminal get() = Route.Terminal(cluster, pod, container)
    val target: ExecTarget get() = ExecTarget(pod, container)

    companion object {
        fun of(route: Route.Terminal, clusterLabel: String? = null): TerminalArgs =
            TerminalArgs(route.cluster, route.pod, route.container, clusterLabel)
    }
}

/**
 * The exec terminal of one container.
 *
 * A shell is a write: the screen asks [PlanWrite] what it needs, shows the confirmation or the read-only notice, and
 * hands the user's answer to [OpenExecSession], which goes through the write gate. Where the guard asks for no sheet
 * (T0, and T1 outside production) the tap that opened the screen is the answer. The size the view measured goes with
 * the request, so the shell starts at the right size.
 *
 * The session runs in a scope of its own under this ViewModel's: it ends when the user leaves (this route is no longer
 * on top of the stack), when the ViewModel is cleared, and on everything the use case ends it for (lock, background,
 * window, cluster session).
 *
 * Only a tap starts a shell. The tap that opened the screen counts once: the first time the route is shown, which saved
 * state remembers at once, so a route restored after the process died shows the closed state. A later tap on Shell
 * drills the route again, so the stack grows to put it on top. Every other way back to it (Back from a screen above,
 * a restore) shows the closed state with Reconnect, which is the user's tap as well.
 *
 * Output goes to [TerminalEngine] off the main thread; keys, typed text and pastes go through the core's encoder in the
 * order they came, one writer per session. A paste with a line break waits for the user's go, and so does text the
 * keyboard puts in at once when it holds a line break or a control character.
 */
@OptIn(FlowPreview::class)
class TerminalViewModel(
    private val args: TerminalArgs,
    private val planWrite: PlanWrite,
    private val requestWriteWindow: RequestWriteWindow,
    private val openExecSession: OpenExecSession,
    private val navigator: Navigator,
    private val savedState: SavedStateHandle = SavedStateHandle(),
    terminal: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val resizeDelay: Duration = RESIZE_DELAY,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** The cluster's short code, followed as the cluster list loads and changes; null while it is not known. */
    clusterCode: Flow<String?> = flowOf(args.clusterLabel),
) : ViewModel(scope) {
    /** One shell: its scope, its input in order, and the connection once it runs. */
    private class Session(val scope: CoroutineScope, val clipboardBefore: Int) {
        val input = Channel<Input>(Channel.UNLIMITED)
        var connection: ExecConnection? = null

        /** The clipboard notice was shown for this session; it is not shown again. */
        var noticed = false

        /** The size the shell knows, so a size it has is not sent again. */
        var sentSize: TerminalSize? = null

        suspend fun resize(size: TerminalSize) {
            val connection = connection ?: return
            if (size == sentSize) return
            sentSize = size
            connection.resize(size)
        }
    }

    /**
     * One piece of the user's input, encoded when its turn comes with the modes the program set by then. It goes after the
     * terminal's reports up to [after], which were queued before it.
     */
    private class Input(val after: Long, val encode: (InputModes) -> ByteArray)

    private val engine = TerminalEngine(confined = terminal)
    private val mutableState = MutableStateFlow(
        TerminalScreenState(
            identity = TerminalIdentity(args.clusterLabel, null, args.pod.namespace.orEmpty(), args.pod.name, args.container),
            fontSize = savedState.get<Float>(FONT_KEY) ?: TerminalScreenState.DEFAULT_FONT_SIZE,
        ),
    )

    /** What the view measured, for the picture of the screen; [forShell] not while an ended shell shares it with its card. */
    private data class Measured(val size: TerminalSize, val forShell: Boolean)

    private val view = MutableStateFlow<Measured?>(null)

    /** The size a shell has or gets. */
    private val size = MutableStateFlow<TerminalSize?>(null)
    private var session: Session? = null
    private var planJob: Job? = null

    val state: StateFlow<TerminalScreenState> = mutableState.asStateFlow()

    /** The cells, at the pace output arrives; the view draws the newest once per frame. */
    val frame: StateFlow<TerminalFrame> = engine.frame

    init {
        if (savedState.get<Boolean>(OPENED_KEY) == true) mutableState.update { it.copy(phase = RESTORED_PHASE) }
        // The plan's own profile names it too; a list that has not loaded takes nothing away.
        viewModelScope.launch {
            clusterCode.filterNotNull().collect { code -> mutableState.update { it.copy(identity = it.identity.copy(clusterCode = code)) } }
        }
        viewModelScope.launch {
            var onTop = false
            var depth: Int? = null
            navigator.stack.collect { stack ->
                val nowOnTop = stack.top == args.route
                // Drilled: the stack grew to put this route on top, which only a tap on Shell does. Not on the first look.
                val drilled = depth?.let { stack.size > it } == true
                depth = stack.size
                if (nowOnTop == onTop) return@collect
                onTop = nowOnTop
                if (nowOnTop) shown(drilled) else left()
            }
        }
        viewModelScope.launch {
            var first = true
            view.filterNotNull().debounce { if (first || !it.forShell) Duration.ZERO else resizeDelay }.distinctUntilChanged()
                .collect { measured ->
                    first = false
                    engine.resize(measured.size.columns, measured.size.rows)
                    if (measured.forShell) session?.resize(measured.size)
                }
        }
        viewModelScope.launch {
            engine.clipboardRefusals.collect { count ->
                val current = session ?: return@collect
                if (count > current.clipboardBefore && !current.noticed) {
                    current.noticed = true
                    mutableState.update { it.copy(clipboardRefused = true) }
                }
            }
        }
    }

    fun onIntent(intent: TerminalIntent) {
        // While a paste is asked about nothing else reaches the shell, from wherever it comes and before the screen shows the question.
        if (mutableState.value.paste != null && intent.reachesShell && intent != TerminalIntent.SendPaste) return
        when (intent) {
            is TerminalIntent.Confirm -> {
                val phase = mutableState.value.phase as? TerminalPhase.Confirm ?: return
                open(intent.confirmation, phase.target)
            }
            TerminalIntent.Leave -> {
                close(TerminalClosed.BY_USER)
                navigator.back()
            }
            TerminalIntent.OpenWriteWindow -> openWindow()
            TerminalIntent.Reconnect -> if (mutableState.value.phase.ended) start()
            TerminalIntent.Resolve -> mutableState.value.phase.toResolve?.let { failure ->
                Route.resolving(args.route.cluster, failure)?.let(navigator::drill)
            }
            TerminalIntent.Disconnect -> close(TerminalClosed.BY_USER)
            is TerminalIntent.Key -> send(intent.held) { modes, modifiers -> KeyEncoder.encode(intent.key, modifiers, modes) }
            is TerminalIntent.Type -> when {
                intent.text.isEmpty() -> Unit
                // A keyboard that inserts text at once may hand over a clipboard or a dictation: it goes as a paste.
                insertedAsPaste(intent.text) -> paste(intent.text)
                else -> send(intent.held) { _, modifiers -> typed(intent.text, modifiers) }
            }
            TerminalIntent.ToggleCtrl -> mutableState.update { it.copy(ctrl = !it.ctrl) }
            TerminalIntent.ToggleAlt -> mutableState.update { it.copy(alt = !it.alt) }
            is TerminalIntent.KeyPage -> mutableState.update { it.copy(keyPage = intent.page.coerceIn(0, 1)) }
            is TerminalIntent.Resize -> measured(TerminalSize(intent.columns.coerceIn(1, MAX_SIDE), intent.rows.coerceIn(1, MAX_SIDE)))
            is TerminalIntent.Scroll -> viewModelScope.launch { engine.scrollBy(intent.lines) }
            is TerminalIntent.ScrollPages -> viewModelScope.launch { engine.scrollPages(intent.pages) }
            TerminalIntent.ScrollToBottom -> viewModelScope.launch { engine.scrollToBottom() }
            is TerminalIntent.FontSize -> {
                val sp = intent.sp.coerceIn(TerminalScreenState.MIN_FONT_SIZE, TerminalScreenState.MAX_FONT_SIZE)
                savedState[FONT_KEY] = sp
                mutableState.update { it.copy(fontSize = sp) }
            }
            is TerminalIntent.Paste -> paste(intent.text)
            TerminalIntent.SendPaste -> mutableState.value.paste?.let { pending ->
                mutableState.update { it.copy(paste = null) }
                send { modes, _ -> KeyEncoder.encodePaste(pending.text, modes) }
            }
            TerminalIntent.CancelPaste -> mutableState.update { it.copy(paste = null) }
            TerminalIntent.DismissClipboardNotice -> mutableState.update { it.copy(clipboardRefused = false) }
        }
    }

    private fun measured(measured: TerminalSize) {
        val forShell = !mutableState.value.phase.ended
        // A screen restored as closed has no other size for the shell that Reconnect opens.
        if (forShell || size.value == null) size.value = measured
        view.value = Measured(measured, forShell)
    }

    /**
     * The route came on top. The first time ever, or [drilled] again by a tap on Shell, opens a shell: both are the
     * user's taps. Back to it from a screen above, or a restore, leaves the closed state with Reconnect.
     */
    private fun shown(drilled: Boolean) {
        val first = savedState.get<Boolean>(OPENED_KEY) != true
        // Saved before anything else, so a process that dies from here on comes back to the closed state.
        savedState[OPENED_KEY] = true
        if (session != null || planJob?.isActive == true) return
        if (first || drilled) start()
    }

    private fun left() {
        close(TerminalClosed.BY_USER)
        if (mutableState.value.phase == RESTORED_PHASE) {
            mutableState.update { it.copy(phase = TerminalPhase.Closed(TerminalClosed.BY_USER)) }
        }
    }

    private fun start() {
        close(null)
        if (!args.target.hasValidContainer) {
            // No API server returns such a name, so it came from a broken or hostile source; it never reaches a request.
            ended(TerminalPhase.Failed(TerminalFailure.Exec(ExecFailure.UnknownContainer)))
            return
        }
        mutableState.update { it.copy(phase = TerminalPhase.Planning, paste = null) }
        // An immediate dispatcher may finish the plan before the assignment below: only isActive says it still runs.
        planJob = viewModelScope.launch {
            when (val plan = planWrite(args.cluster, ExecRequests.request(args.target))) {
                is WritePlan.Ready -> {
                    val target = WriteTarget.of(plan.cluster, plan.request)
                    identify(target)
                    val implicit = confirmationWithoutSheet(plan.friction)
                    if (implicit != null) {
                        open(implicit, target)
                    } else {
                        mutableState.update { it.copy(phase = TerminalPhase.Confirm(target, plan.friction)) }
                    }
                }
                is WritePlan.NeedsWriteWindow -> {
                    val target = WriteTarget.of(plan.cluster, ExecRequests.request(args.target))
                    identify(target)
                    mutableState.update { it.copy(phase = TerminalPhase.NeedsWindow(target)) }
                }
                is WritePlan.Refused -> ended(TerminalPhase.Failed(TerminalFailure.Refused(plan.reason)))
                is WritePlan.Failed -> ended(TerminalPhase.Failed(TerminalFailure.Exec(ExecFailure.Kube(plan.failure))))
            }
        }
    }

    private fun identify(target: WriteTarget) {
        mutableState.update { it.copy(identity = it.identity.copy(clusterCode = target.clusterCode, environment = target.environment)) }
    }

    private fun openWindow() {
        val phase = mutableState.value.phase as? TerminalPhase.NeedsWindow ?: return
        viewModelScope.launch {
            when (requestWriteWindow(args.cluster)) {
                is WindowRequest.Opened -> start()
                // The notice stays; the user may ask again or leave.
                WindowRequest.Cancelled, WindowRequest.ProofRejected -> mutableState.update { it.copy(phase = phase) }
                is WindowRequest.Failed -> start()
            }
        }
    }

    private fun open(confirmation: Confirmation, target: WriteTarget) {
        val job = SupervisorJob(viewModelScope.coroutineContext[Job])
        val current = Session(CoroutineScope(viewModelScope.coroutineContext + job), engine.clipboardRefusals.value)
        session = current
        mutableState.update { it.copy(phase = TerminalPhase.Connecting, clipboardRefused = false) }
        current.scope.launch {
            engine.reset()
            val measured = size.filterNotNull().first()
            engine.resize(measured.columns, measured.rows)
            current.sentSize = measured
            openExecSession(args.cluster, args.target, measured, confirmation, current.scope).collect { progress ->
                when (progress) {
                    ExecProgress.Connecting -> Unit
                    is ExecProgress.Running -> run(current, progress.connection)
                    is ExecProgress.Failed -> ended(TerminalPhase.Failed(TerminalFailure.Exec(progress.failure)), current)
                    ExecProgress.RequiresWriteWindow -> {
                        drop(current)
                        mutableState.update { it.copy(phase = TerminalPhase.NeedsWindow(target)) }
                    }
                    is ExecProgress.Rejected -> ended(TerminalPhase.Failed(TerminalFailure.Rejected(progress.reason)), current)
                    is ExecProgress.Refused -> ended(TerminalPhase.Failed(TerminalFailure.TicketRefused(progress.reason)), current)
                }
            }
        }
    }

    private fun run(current: Session, connection: ExecConnection) {
        current.connection = connection
        mutableState.update { it.copy(phase = TerminalPhase.Running) }
        // The size may have changed while the shell opened.
        size.value?.let { measured -> current.scope.launch { current.resize(measured) } }
        // Reports of the shell before this one were dropped with its screen, so they count as taken.
        val before = engine.reported
        val output = current.scope.launch { connection.output.collect { engine.feed(it) } }
        // One writer. The terminal's reports stay in the engine's queue, which drops them when it is full, until the
        // writer is free: a pod that asks without end and never reads cannot fill the app. Reports and input go in the order
        // they came: a program that asks and then reads must not find keys typed later in front of its answer. The input is
        // looked at first, as it knows the reports before it; those that came later wait, so a Ctrl+C has at most a full
        // queue before it.
        current.scope.launch {
            var taken = before
            while (true) {
                select {
                    current.input.onReceive { input ->
                        while (taken < input.after) {
                            val report = engine.reports.tryReceive().getOrNull() ?: break
                            taken = report.number
                            connection.write(report.bytes)
                        }
                        // Typing while scrolled back shows the prompt again, as every terminal does.
                        engine.scrollToBottom()
                        connection.write(input.encode(engine.inputModes()))
                    }
                    engine.reports.onReceive { report ->
                        taken = report.number
                        connection.write(report.bytes)
                    }
                }
            }
        }
        current.scope.launch {
            val end = connection.awaitEnd()
            // What the shell printed before it ended is drawn before the state changes.
            output.join()
            ended(
                when (end) {
                    is ExecEnd.Exited -> TerminalPhase.Exited(end.code)
                    is ExecEnd.Failed -> TerminalPhase.Failed(TerminalFailure.Exec(end.failure))
                    is ExecEnd.Closed -> TerminalPhase.Closed(closedOf(end.reason))
                },
                current,
            )
        }
    }

    private fun ended(phase: TerminalPhase, of: Session? = null) {
        if (of != null && session !== of) return
        mutableState.update { it.copy(phase = phase, ctrl = false, alt = false, paste = null) }
        of?.let(::drop)
    }

    private fun drop(of: Session) {
        if (session === of) session = null
        of.connection?.close()
        of.scope.cancel()
    }

    /** Ends the shell, if one runs or opens; [reason] null when a new one replaces it. */
    private fun close(reason: TerminalClosed?) {
        planJob?.cancel()
        planJob = null
        val current = session
        val phase = mutableState.value.phase
        if (current != null) drop(current)
        if (reason != null && !phase.ended) ended(TerminalPhase.Closed(reason))
    }

    /**
     * Queues input for the running shell, in the order it came. The latched Ctrl and Alt are taken now and released, so
     * they apply to this key only; the encoding waits for its turn, so it sees the modes the program set by then.
     */
    private fun send(held: KeyModifiers = KeyModifiers.None, encode: (InputModes, KeyModifiers) -> ByteArray) {
        val current = session?.takeIf { it.connection != null } ?: return
        val modifiers = mutableState.value.let { KeyModifiers(ctrl = it.ctrl || held.ctrl, alt = it.alt || held.alt, shift = held.shift) }
        mutableState.update { it.copy(ctrl = false, alt = false) }
        current.input.trySend(Input(engine.reported) { modes -> encode(modes, modifiers) })
    }

    /** The latched modifiers apply to the first character only, as a held key would. A line break is Enter. */
    private fun typed(text: String, modifiers: KeyModifiers): ByteArray {
        val width = if (text[0].isHighSurrogate() && text.length > 1 && text[1].isLowSurrogate()) 2 else 1
        val first = if (width == 2) 0x10000 + ((text[0].code - 0xD800) shl 10) + (text[1].code - 0xDC00) else text[0].code
        val head = when (first) {
            '\n'.code, '\r'.code -> KeyEncoder.encode(TerminalKey.Enter, modifiers)
            else -> KeyEncoder.encodeChar(first, modifiers)
        }
        val rest = text.substring(width).replace("\r\n", "\r").replace('\n', '\r')
        return head + rest.encodeToByteArray()
    }

    /**
     * Text the keyboard put in at once that a terminal must not take as typing: more than one character with a line
     * break or a control character (C0, DEL, C1). A clipboard chip, an accessibility Paste or a dictation commit it so;
     * Enter alone is one character and stays Enter.
     */
    private fun insertedAsPaste(text: String): Boolean =
        text.length > 1 && text.any { it.code < SPACE || it.code in DEL..LAST_C1 }

    private fun paste(text: String) {
        if (text.isEmpty() || session?.connection == null) return
        if (text.contains('\n') || text.contains('\r')) {
            mutableState.update { it.copy(paste = PendingPaste(text)) }
        } else {
            send { modes, _ -> KeyEncoder.encodePaste(text, modes) }
        }
    }

    override fun onCleared() {
        close(TerminalClosed.BY_USER)
    }

    companion object {
        /** How long the size must hold still before it goes to the shell; a drag of a split screen sends one. */
        val RESIZE_DELAY: Duration = 200.milliseconds
        private const val MAX_SIDE = 1000
        private const val SPACE = 0x20
        private const val DEL = 0x7F
        private const val LAST_C1 = 0x9F
        private const val OPENED_KEY = "terminal.opened"
        private const val FONT_KEY = "terminal.font"
        private val RESTORED_PHASE = TerminalPhase.Closed(TerminalClosed.RESTORED)

        private fun closedOf(reason: ExecCloseReason): TerminalClosed = when (reason) {
            ExecCloseReason.USER -> TerminalClosed.BY_USER
            ExecCloseReason.LOCKED -> TerminalClosed.LOCKED
            ExecCloseReason.WINDOW_CLOSED -> TerminalClosed.WINDOW_CLOSED
            ExecCloseReason.SESSION_CLOSED -> TerminalClosed.SESSION_CLOSED
        }
    }
}
