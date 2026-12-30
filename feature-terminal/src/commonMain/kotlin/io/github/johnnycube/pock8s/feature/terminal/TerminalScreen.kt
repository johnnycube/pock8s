package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.terminal.generated.Res
import io.github.johnnycube.pock8s.feature.terminal.generated.actions
import io.github.johnnycube.pock8s.feature.terminal.generated.actions_description
import io.github.johnnycube.pock8s.feature.terminal.generated.clipboard_refused
import io.github.johnnycube.pock8s.feature.terminal.generated.closed_by_user
import io.github.johnnycube.pock8s.feature.terminal.generated.closed_locked
import io.github.johnnycube.pock8s.feature.terminal.generated.closed_restored
import io.github.johnnycube.pock8s.feature.terminal.generated.closed_session
import io.github.johnnycube.pock8s.feature.terminal.generated.closed_window
import io.github.johnnycube.pock8s.feature.terminal.generated.confirm_action
import io.github.johnnycube.pock8s.feature.terminal.generated.confirm_consequence
import io.github.johnnycube.pock8s.feature.terminal.generated.copy_screen
import io.github.johnnycube.pock8s.feature.terminal.generated.disconnect
import io.github.johnnycube.pock8s.feature.terminal.generated.dismiss
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_connection_lost
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_container_not_running
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_did_not_open
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_no_shell
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_not_opened
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_output_too_fast
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_protocol
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_refused
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_rejected
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_server_changed
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_ticket
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_unknown_container
import io.github.johnnycube.pock8s.feature.terminal.generated.failed_unsupported
import io.github.johnnycube.pock8s.feature.terminal.generated.font_larger
import io.github.johnnycube.pock8s.feature.terminal.generated.font_smaller
import io.github.johnnycube.pock8s.feature.terminal.generated.jump_to_bottom
import io.github.johnnycube.pock8s.feature.terminal.generated.keyboard_show
import io.github.johnnycube.pock8s.feature.terminal.generated.leave
import io.github.johnnycube.pock8s.feature.terminal.generated.leave_key_hint
import io.github.johnnycube.pock8s.feature.terminal.generated.paste
import io.github.johnnycube.pock8s.feature.terminal.generated.paste_body
import io.github.johnnycube.pock8s.feature.terminal.generated.paste_cancel
import io.github.johnnycube.pock8s.feature.terminal.generated.paste_preview_cut
import io.github.johnnycube.pock8s.feature.terminal.generated.paste_send
import io.github.johnnycube.pock8s.feature.terminal.generated.paste_title
import io.github.johnnycube.pock8s.feature.terminal.generated.reconnect
import io.github.johnnycube.pock8s.feature.terminal.generated.scroll_down
import io.github.johnnycube.pock8s.feature.terminal.generated.scroll_up
import io.github.johnnycube.pock8s.feature.terminal.generated.state_closed
import io.github.johnnycube.pock8s.feature.terminal.generated.state_confirm
import io.github.johnnycube.pock8s.feature.terminal.generated.state_connecting
import io.github.johnnycube.pock8s.feature.terminal.generated.state_exited
import io.github.johnnycube.pock8s.feature.terminal.generated.state_failed
import io.github.johnnycube.pock8s.feature.terminal.generated.state_needs_window
import io.github.johnnycube.pock8s.feature.terminal.generated.state_planning
import io.github.johnnycube.pock8s.feature.terminal.generated.state_running
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.saysTheServersWords
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.guard.ReadOnlyNotice
import io.github.johnnycube.pock8s.ui.guard.WriteConfirmation
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.rememberFocusRule
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.keyboardOpen
import io.github.johnnycube.pock8s.ui.layout.lowWindow
import io.github.johnnycube.pock8s.ui.overlay.FocusOnStep
import io.github.johnnycube.pock8s.ui.overlay.ScreenQuestion
import io.github.johnnycube.pock8s.ui.overlay.rememberSteppedBack
import io.github.johnnycube.pock8s.ui.overlay.sheetTitle
import io.github.johnnycube.pock8s.ui.overlay.stepTitle
import io.github.johnnycube.pock8s.ui.speech.AnnouncerHost
import io.github.johnnycube.pock8s.ui.speech.rememberAnnouncer
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal const val TERMINAL_STATUS_TAG = "terminal-status"
internal const val TERMINAL_CARD_TAG = "terminal-card"
internal const val RECONNECT_TAG = "terminal-reconnect"
internal const val PASTE_TAG = "terminal-paste"
internal const val COPY_TAG = "terminal-copy"
internal const val KEYBOARD_TAG = "terminal-keyboard"
internal const val LEAVE_KEY_TAG = "terminal-leave-key"
internal const val PASTE_SEND_TAG = "terminal-paste-send"
internal const val BOTTOM_TAG = "terminal-bottom"
internal const val ACTIONS_TAG = "terminal-actions"
internal const val IDENTITY_TAG = "terminal-identity"
internal const val DISCONNECT_TAG = "terminal-disconnect"
internal const val LEAVE_TAG = "terminal-leave"
internal const val SCROLL_UP_TAG = "terminal-scroll-up"
internal const val SCROLL_DOWN_TAG = "terminal-scroll-down"
internal const val FONT_SMALLER_TAG = "terminal-font-smaller"
internal const val FONT_LARGER_TAG = "terminal-font-larger"
internal const val PASTE_PREVIEW_TAG = "terminal-paste-preview"
internal const val PASTE_PREVIEW_CUT_TAG = "terminal-paste-preview-cut"

private const val PASTE_PREVIEW_CHARACTERS = 600

/** Lines a wrapped preview may take on screen: its six lines, each wrapped about twice on a narrow phone. */
private const val PASTE_PREVIEW_ROWS = 12

/** Minutes a write window lasts, for the read-only notice. */
private const val WINDOW_MINUTES = 10

/**
 * The exec terminal, full screen (spec, "Terminal"): the identity strip with the session's state and its actions, the
 * terminal surface, and the key row until the session ended. The confirmation and the read-only notice sit over the surface.
 * What an ended session says stands below it, so the last output stays in view.
 *
 * Above the [keyboard] of a phone held sideways there is room for four lines. The strip is one of them there, its actions stand
 * in the key row, and the output has the rest. A question has all of it: it lies over the strip and the keys, which keep their
 * room, so that the shell keeps its size ([Stage]).
 *
 * A screen reader hears new output in the app's words ([OutputAnnouncements]). Only [TerminalSurface] draws what the
 * program printed. Everything else on this screen is the app's own text, and the
 * names of the cluster, pod and container go through [UntrustedText].
 */
@Composable
fun TerminalScreen(
    state: TerminalScreenState,
    frame: TerminalFrame,
    onIntent: (TerminalIntent) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Unit = {},
    onPaste: () -> String? = { null },
    keyboard: WindowInsets = WindowInsets.ime,
) {
    val running = state.phase == TerminalPhase.Running
    val input = remember { TerminalInputLink() }
    val reader = rememberFocusRule().reader
    // One for each run of a shell: what the last one printed is no news in the next.
    val speech = remember(running) { OutputSpeech() }
    val announcer = rememberAnnouncer()
    // The key row, the paste and its dialog send to the shell beside the keyboard, which has to hear of it.
    val beside: (TerminalIntent) -> Unit = { intent ->
        if (intent.reachesShell) speech.typed()
        onIntent(intent)
        if (intent.reachesShell) input.lineChanged()
    }
    // Kept here: the keyboard may close when the menu opens, and its button then moves from the key row to the strip.
    var menuOpen by remember { mutableStateOf(false) }
    // The menu is a window of its own over the output, as a sheet is.
    val steppedBack = rememberSteppedBack()
    val covered = remember(steppedBack) { { menuOpen || steppedBack() } }
    // A latched Ctrl or Alt makes another key of what the keyboard typed.
    val latched = state.ctrl || state.alt
    val typed: (TerminalIntent) -> Unit = { intent ->
        // The focus goes to what opened over the terminal a frame later, and an input connection may outlive it: what comes
        // here meanwhile was not meant for the shell. The terminal's own question is the ViewModel's to guard.
        val lost = intent.reachesShell && covered()
        if (!lost) {
            if (intent.reachesShell) speech.typed()
            onIntent(intent)
        }
        if (lost || (latched && intent.reachesShell)) input.lineChanged()
    }
    val low = lowWindow()
    val tight = low && keyboardOpen(keyboard)
    val asks = low && state.asks
    if (running) OutputAnnouncements(frame, covered, speech, announcer)
    val actions = @Composable {
        ActionsMenu(
            state,
            running,
            enabled = !(tight && asks),
            menuOpen,
            onOpen = { menuOpen = it },
            canScrollUp = frame.scrolledBack < frame.scrollback,
            canScrollDown = frame.scrolledBack > 0,
            beside,
            onCopy = { onCopy(frame.text) },
            onPaste = { onPaste()?.let { beside(TerminalIntent.Paste(it)) } },
            onShowKeyboard = input::showKeyboard,
        )
    }
    Column(modifier.fillMaxSize().aboveKeyboard(keyboard)) {
        if (!tight) IdentityStrip(state, actions)
        Stage(
            Modifier.weight(1f).fillMaxWidth(),
            // Also while the shell opens, so the surface has its final size when the shell starts and no resize follows. For the
            // same reason they stay where they are under a question, which on a phone held sideways needs their height.
            keys = {
                if (!state.phase.ended) {
                    KeyRow(state, beside, Modifier.onlyRoom(asks), enabled = running && !state.asks, end = if (tight) actions else null)
                }
            },
            card = { Overlay(state, beside, keyboard) },
            cardOverKeys = asks,
            cardBelow = state.phase.ended,
        ) {
            Column(Modifier.fillMaxSize()) {
                if (tight) IdentityLine(state, Modifier.onlyRoom(asks))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AnnouncerHost(announcer)
                    // What the shell asks for first; the text field takes the focus once it runs.
                    FocusOnStep(
                        when (state.phase) {
                            TerminalPhase.Planning -> "planning"
                            is TerminalPhase.Confirm -> "confirm"
                            is TerminalPhase.NeedsWindow -> "needs window"
                            // A reader goes back to the screen's title, and the terminal leaves the focus there ([TerminalSurface]).
                            TerminalPhase.Connecting, TerminalPhase.Running -> "shell".takeIf { reader }
                            else -> null
                        },
                    )
                    // Apart from the steps above: a session that was open when the screen came has none before its end.
                    FocusOnStep(if (state.phase.ended) "ended" else "open")
                    TerminalSurface(frame, state.fontSize, typed, Modifier.fillMaxSize(), running, state.asks, input)
                    if (frame.scrolledBack > 0) {
                        TextAction(
                            onClick = { onIntent(TerminalIntent.ScrollToBottom) },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).testTag(BOTTOM_TAG),
                        ) { Text(stringResource(Res.string.jump_to_bottom)) }
                    }
                }
            }
        }
    }
}

/**
 * The output with the [keys] under it, and the [card] at the bottom over the output, or over both ([cardOverKeys]). The card
 * takes no room from either, so none that comes or goes changes the size of the shell. An ended shell has no size to keep:
 * its card stands under the output ([cardBelow]).
 */
@Composable
private fun Stage(
    modifier: Modifier,
    keys: @Composable () -> Unit,
    card: @Composable () -> Unit,
    cardOverKeys: Boolean,
    cardBelow: Boolean,
    output: @Composable () -> Unit,
) = Layout(listOf(output, keys, card), modifier) { (outputs, rows, cards), constraints ->
    val width = constraints.maxWidth
    val loose = constraints.copy(minWidth = 0, minHeight = 0)
    val row = rows.map { it.measure(loose) }
    val above = constraints.maxHeight - (row.maxOfOrNull { it.height } ?: 0)
    val bottom = if (cardOverKeys) constraints.maxHeight else above
    val over = cards.map { it.measure(loose.copy(maxHeight = bottom)) }
    val taken = if (cardBelow) over.maxOfOrNull { it.height } ?: 0 else 0
    val shown = outputs.map { it.measure(Constraints.fixed(width, (above - taken).coerceAtLeast(0))) }
    layout(width, constraints.maxHeight) {
        shown.forEach { it.place(0, 0) }
        // Before the card where it stands above them, so that its shadow does not fall on the keys.
        row.forEach { it.place(0, above, zIndex = if (cardOverKeys) 0f else 1f) }
        over.forEach { it.place(Alignment.CenterHorizontally.align(it.width, width, layoutDirection), bottom - it.height) }
    }
}

/** While [on] this takes its room and nothing else: it is not drawn, and a screen reader does not find it. */
private fun Modifier.onlyRoom(on: Boolean): Modifier = if (on) drawWithContent { }.clearAndSetSemantics { } else this

/**
 * Who and where, always whole: the environment, the cluster's code and the session's state on the first line, then the
 * namespace, pod and container, wrapped at the slashes rather than cut. The actions are in one menu at the end, so they
 * never push the names off a narrow screen or a large font.
 */
@Composable
private fun IdentityStrip(state: TerminalScreenState, actions: @Composable () -> Unit) {
    Surface(color = Pock8sTheme.colors.surface, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ClusterCode(state.identity)
                    Status(state.phase)
                }
                ContainerPath(state.identity)
            }
            actions()
        }
    }
}

/** The [IdentityStrip] in one line, as long as its names fit into one: above the keyboard of a phone held sideways. */
@Composable
private fun IdentityLine(state: TerminalScreenState, modifier: Modifier) {
    Surface(color = Pock8sTheme.colors.surface, modifier = modifier.fillMaxWidth()) {
        FlowRow(
            Modifier.padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ClusterCode(state.identity)
            Status(state.phase)
            ContainerPath(state.identity)
        }
    }
}

@Composable
private fun ClusterCode(identity: TerminalIdentity) = Row(
    Modifier.semantics(mergeDescendants = true) {},
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    identity.environment?.let { EnvironmentSwatch(it) }
    identity.clusterCode?.let { UntrustedText(it, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun ContainerPath(identity: TerminalIdentity) = UntrustedText(
    "${identity.namespace}/${identity.pod}/${identity.container}",
    modifier = Modifier.testTag(IDENTITY_TAG),
    style = Pock8sTheme.type.monoSmall,
    color = Pock8sTheme.colors.textMuted,
    maxLines = Int.MAX_VALUE,
    softBreakAfter = "/",
)

/**
 * Copy, the keyboard, Paste, scrolling by a page, the text size, Disconnect and Close. A drag and a pinch are the quick ways to scroll
 * and to the size; these are for one hand, a switch and a screen reader. The scrolling is offered when there is somewhere
 * to go: programs on the alternate screen (`vi`, `less`) have no scrollback.
 */
@Composable
private fun ActionsMenu(
    state: TerminalScreenState,
    running: Boolean,
    enabled: Boolean,
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    canScrollUp: Boolean,
    canScrollDown: Boolean,
    onIntent: (TerminalIntent) -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onShowKeyboard: () -> Unit,
) {
    val description = stringResource(Res.string.actions_description)
    Box {
        TextAction(
            onClick = { onOpen(true) },
            enabled = enabled,
            modifier = Modifier.testTag(ACTIONS_TAG).semantics { contentDescription = description },
        ) {
            Text(stringResource(Res.string.actions), Modifier.clearAndSetSemantics {})
            Icon(Pock8sIcons.ChevronDown, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(16.dp.scaledLikeText()))
        }
        DropdownMenu(expanded = open, onDismissRequest = { onOpen(false) }) {
            val close = { onOpen(false) }
            MenuItem(stringResource(Res.string.copy_screen), COPY_TAG, close, onCopy)
            if (running && !state.asks) {
                MenuItem(stringResource(Res.string.keyboard_show), KEYBOARD_TAG, close, onShowKeyboard)
                // One line goes to the shell with this tap; only a paste with line breaks asks first.
                ObscuredTouchGuard(reasonPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    MenuItem(stringResource(Res.string.paste), PASTE_TAG, close, onPaste)
                }
            }
            if (canScrollUp) {
                MenuItem(stringResource(Res.string.scroll_up), SCROLL_UP_TAG, close) { onIntent(TerminalIntent.ScrollPages(1)) }
            }
            if (canScrollDown) {
                MenuItem(stringResource(Res.string.scroll_down), SCROLL_DOWN_TAG, close) { onIntent(TerminalIntent.ScrollPages(-1)) }
            }
            MenuItem(stringResource(Res.string.font_smaller), FONT_SMALLER_TAG, close) {
                onIntent(TerminalIntent.FontSize(state.fontSize - 1f))
            }
            MenuItem(stringResource(Res.string.font_larger), FONT_LARGER_TAG, close) {
                onIntent(TerminalIntent.FontSize(state.fontSize + 1f))
            }
            if (running) MenuItem(stringResource(Res.string.disconnect), DISCONNECT_TAG, close) { onIntent(TerminalIntent.Disconnect) }
            MenuItem(stringResource(Res.string.leave), LEAVE_TAG, close) { onIntent(TerminalIntent.Leave) }
            // Not an action: the one key of the terminal that nothing else on the screen shows.
            if (running && LocalInputModeManager.current.inputMode == InputMode.Keyboard) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.leave_key_hint)) },
                    onClick = {},
                    enabled = false,
                    colors = MenuDefaults.itemColors(disabledTextColor = Pock8sTheme.colors.textMuted),
                    modifier = Modifier.testTag(LEAVE_KEY_TAG),
                )
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, tag: String, close: () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = {
            close()
            onClick()
        },
        modifier = Modifier.testTag(tag),
    )
}

/**
 * The session's state in words, with a glyph so it never rests on colour alone; announced when it changes. Not at the end: a
 * screen reader is brought to the reason in the card, or here where the reason has the server's words, which are read on the
 * way on.
 */
@Composable
private fun Status(phase: TerminalPhase) {
    val (health, text) = when (phase) {
        TerminalPhase.Planning -> HealthState.PROGRESSING to stringResource(Res.string.state_planning)
        is TerminalPhase.Confirm -> HealthState.PROGRESSING to stringResource(Res.string.state_confirm)
        is TerminalPhase.NeedsWindow -> HealthState.SUSPENDED to stringResource(Res.string.state_needs_window)
        TerminalPhase.Connecting -> HealthState.PROGRESSING to stringResource(Res.string.state_connecting)
        TerminalPhase.Running -> HealthState.HEALTHY to stringResource(Res.string.state_running)
        is TerminalPhase.Exited -> (if (phase.code == 0) HealthState.SUSPENDED else HealthState.WARNING) to
            stringResource(Res.string.state_exited, phase.code)
        is TerminalPhase.Failed -> HealthState.FAILED to stringResource(Res.string.state_failed)
        is TerminalPhase.Closed -> HealthState.SUSPENDED to stringResource(Res.string.state_closed)
    }
    Row(
        Modifier
            .testTag(TERMINAL_STATUS_TAG)
            .then(if (phase.endsInTheServersWords) Modifier.stepTitle(heading = false) else Modifier)
            .semantics(mergeDescendants = true) { if (!phase.ended) liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusGlyph(health, size = 14.dp)
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

private val TerminalPhase.endsInTheServersWords: Boolean
    get() {
        val exec = (this as? TerminalPhase.Failed)?.failure as? TerminalFailure.Exec
        return (exec?.failure as? ExecFailure.Kube)?.failure?.saysTheServersWords() == true
    }

/** Whether [Overlay] shows a card to answer first. The clipboard notice is none: it is one line and leaves the keys in use. */
private val TerminalScreenState.asks: Boolean
    get() = phase is TerminalPhase.Confirm || phase is TerminalPhase.NeedsWindow || phase.ended || paste != null

@Composable
private fun Overlay(state: TerminalScreenState, onIntent: (TerminalIntent) -> Unit, keyboard: WindowInsets) {
    val phase = state.phase
    val scroll = rememberScrollState()
    // The keyboard brought the field into view; without it the question starts with its target again.
    val typing = keyboardOpen(keyboard)
    LaunchedEffect(typing) { if (!typing) scroll.animateScrollTo(0) }
    val margin = if (lowWindow()) 4.dp else 12.dp
    val card = Modifier.padding(horizontal = 12.dp, vertical = margin).widthIn(max = 560.dp).fillMaxWidth()
    when {
        phase is TerminalPhase.Confirm -> Card(card, scroll) {
            WriteConfirmation(
                target = phase.target,
                consequence = stringResource(Res.string.confirm_consequence, state.identity.container),
                action = stringResource(Res.string.confirm_action, state.identity.pod),
                friction = phase.friction,
                onConfirm = { onIntent(TerminalIntent.Confirm(it)) },
                onCancel = { onIntent(TerminalIntent.Leave) },
                keyboard = keyboard,
            )
        }
        phase is TerminalPhase.NeedsWindow -> Card(card, scroll) {
            ReadOnlyNotice(
                phase.target,
                WINDOW_MINUTES,
                onOpenWindow = { onIntent(TerminalIntent.OpenWriteWindow) },
                onCancel = { onIntent(TerminalIntent.Leave) },
            )
        }
        phase.ended -> Card(card.testTag(TERMINAL_CARD_TAG), scroll) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val begin = if (phase.endsInTheServersWords) Modifier else Modifier.stepTitle(heading = false)
                endText(phase)?.let { WholeUntrustedText(it, begin, style = MaterialTheme.typography.bodyMedium) }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextAction(onClick = { onIntent(TerminalIntent.Leave) }) { Text(stringResource(Res.string.leave)) }
                    phase.toResolve?.let { FailureAction(it, onRetry = {}, onResolve = { onIntent(TerminalIntent.Resolve) }) }
                    ObscuredTouchGuard(horizontalAlignment = Alignment.End) {
                        Button(onClick = { onIntent(TerminalIntent.Reconnect) }, modifier = Modifier.testTag(RECONNECT_TAG)) {
                            Text(stringResource(Res.string.reconnect))
                        }
                    }
                }
            }
        }
        state.paste != null -> Card(card, scroll) { PasteQuestion(state.paste, onIntent) }
        state.clipboardRefused -> Card(card, scroll) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.clipboard_refused),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextAction(onClick = { onIntent(TerminalIntent.DismissClipboardNotice) }) { Text(stringResource(Res.string.dismiss)) }
            }
        }
    }
}

/** Asked before several lines go to the shell: what the keyboard types meanwhile is the question's ([ScreenQuestion]). */
@Composable
private fun PasteQuestion(
    paste: PendingPaste,
    onIntent: (TerminalIntent) -> Unit,
) = ScreenQuestion(onDismiss = { onIntent(TerminalIntent.CancelPaste) }) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(Res.string.paste_title), Modifier.sheetTitle(), style = MaterialTheme.typography.titleMedium)
        Text(
            pluralStringResource(Res.plurals.paste_body, paste.lines, paste.lines),
            style = MaterialTheme.typography.bodyMedium,
        )
        // What would run, control characters shown as marks; only the start of a long text, and it says so.
        if (paste.cut) {
            Text(
                stringResource(Res.string.paste_preview_cut, PendingPaste.PREVIEW_LINES, paste.lines),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(PASTE_PREVIEW_CUT_TAG),
            )
        }
        Surface(color = Pock8sTheme.colors.surface, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
            UntrustedText(
                paste.preview,
                modifier = Modifier.padding(8.dp).testTag(PASTE_PREVIEW_TAG),
                style = Pock8sTheme.type.monoSmall,
                maxLength = PASTE_PREVIEW_CHARACTERS,
                maxLines = PASTE_PREVIEW_ROWS,
                overflow = TextOverflow.Ellipsis,
                allowLineBreaks = true,
            )
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextAction(onClick = { onIntent(TerminalIntent.CancelPaste) }) { Text(stringResource(Res.string.paste_cancel)) }
            ObscuredTouchGuard(horizontalAlignment = Alignment.End) {
                OutlinedButton(onClick = { onIntent(TerminalIntent.SendPaste) }, modifier = Modifier.testTag(PASTE_SEND_TAG)) {
                    Text(stringResource(Res.string.paste_send))
                }
            }
        }
    }
}

@Composable
private fun Card(modifier: Modifier, scroll: ScrollState, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        color = Pock8sTheme.colors.raised,
        shape = MaterialTheme.shapes.medium,
        shadowElevation = 6.dp,
    ) { Box(Modifier.verticalScroll(scroll)) { content() } }
}

/** What an ended session says. Failures from the server may carry its words, so the text is drawn untrusted. */
@Composable
private fun endText(phase: TerminalPhase): String? = when (phase) {
    is TerminalPhase.Exited -> stringResource(Res.string.state_exited, phase.code)
    is TerminalPhase.Closed -> stringResource(
        when (phase.reason) {
            TerminalClosed.BY_USER -> Res.string.closed_by_user
            TerminalClosed.LOCKED -> Res.string.closed_locked
            TerminalClosed.WINDOW_CLOSED -> Res.string.closed_window
            TerminalClosed.SESSION_CLOSED -> Res.string.closed_session
            TerminalClosed.RESTORED -> Res.string.closed_restored
        },
    )
    is TerminalPhase.Failed -> when (val failure = phase.failure) {
        is TerminalFailure.Exec -> execFailureText(failure.failure)
        is TerminalFailure.Refused -> failure.reason
        is TerminalFailure.Rejected -> stringResource(Res.string.failed_rejected)
        is TerminalFailure.TicketRefused -> when (failure.reason) {
            Redemption.Reason.MISMATCH, Redemption.Reason.RISK_CHANGED -> stringResource(Res.string.failed_rejected)
            else -> stringResource(Res.string.failed_ticket)
        }
    }
    else -> null
}

@Composable
private fun execFailureText(failure: ExecFailure): String = when (failure) {
    is ExecFailure.Kube -> failureText(failure.failure)
    ExecFailure.ContainerNotRunning -> stringResource(Res.string.failed_container_not_running)
    ExecFailure.UnknownContainer -> stringResource(Res.string.failed_unknown_container)
    ExecFailure.NoShell -> stringResource(Res.string.failed_no_shell)
    ExecFailure.ProtocolNotSupported -> stringResource(Res.string.failed_protocol)
    ExecFailure.ConnectionLost -> stringResource(Res.string.failed_connection_lost)
    ExecFailure.OutputTooFast -> stringResource(Res.string.failed_output_too_fast)
    is ExecFailure.Refused -> stringResource(Res.string.failed_refused, failure.code)
    // A gateway's 5xx: the upgrade may have been passed on, so nothing is said about what started.
    is ExecFailure.DidNotOpen -> stringResource(Res.string.failed_did_not_open, failure.code)
    ExecFailure.NotOpened -> stringResource(Res.string.failed_not_opened)
    ExecFailure.Unsupported -> stringResource(Res.string.failed_unsupported)
    ExecFailure.ServerChanged -> stringResource(Res.string.failed_server_changed)
    // The same words as a confirmation that lapsed before the gate let the shell go (TerminalFailure.TicketRefused).
    ExecFailure.Lapsed -> stringResource(Res.string.failed_ticket)
}
