package io.github.johnnycube.pock8s.feature.terminal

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.guard.ReadOnlyNotice
import io.github.johnnycube.pock8s.ui.guard.WriteConfirmation
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.overlay.FocusOnStep
import io.github.johnnycube.pock8s.ui.overlay.rememberSteppedBack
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
 * terminal surface, and the key row until the session ended. The confirmation, the read-only notice and the end states
 * sit over the surface, so the last output stays in view behind an ended session.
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
    // One for each run of a shell: what the last one printed is no news in the next.
    val speech = remember(running) { OutputSpeech() }
    val announcer = rememberAnnouncer()
    // The key row, the paste and its dialog send to the shell beside the keyboard, which has to hear of it.
    val beside: (TerminalIntent) -> Unit = { intent ->
        if (intent.reachesShell) speech.typed()
        onIntent(intent)
        if (intent.reachesShell) input.lineChanged()
    }
    // A latched Ctrl or Alt makes another key of what the keyboard typed.
    val latched = state.ctrl || state.alt
    val typed: (TerminalIntent) -> Unit = { intent ->
        if (intent.reachesShell) speech.typed()
        onIntent(intent)
        if (latched && intent.reachesShell) input.lineChanged()
    }
    if (running) OutputAnnouncements(frame, rememberSteppedBack(), speech, announcer)
    Column(modifier.fillMaxSize().aboveKeyboard(keyboard)) {
        IdentityStrip(
            state,
            running,
            canScrollUp = frame.scrolledBack < frame.scrollback,
            canScrollDown = frame.scrolledBack > 0,
            beside,
            onCopy = { onCopy(frame.text) },
            onPaste = { onPaste()?.let { beside(TerminalIntent.Paste(it)) } },
            onShowKeyboard = input::showKeyboard,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AnnouncerHost(announcer)
            TerminalSurface(frame, state.fontSize, typed, Modifier.fillMaxSize(), acceptsInput = running, input = input)
            if (frame.scrolledBack > 0) {
                TextAction(
                    onClick = { onIntent(TerminalIntent.ScrollToBottom) },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).testTag(BOTTOM_TAG),
                ) { Text(stringResource(Res.string.jump_to_bottom)) }
            }
            // What the shell asks for first; the text field takes the focus once it runs.
            FocusOnStep(
                when (state.phase) {
                    TerminalPhase.Planning -> "planning"
                    is TerminalPhase.Confirm -> "confirm"
                    is TerminalPhase.NeedsWindow -> "needs window"
                    else -> null
                },
            )
            Overlay(state, beside, Modifier.align(Alignment.BottomCenter))
        }
        // Also while the shell opens, so the surface has its final size when the shell starts and no resize follows.
        if (!state.phase.ended) KeyRow(state, beside, enabled = running)
    }
}

/**
 * Who and where, always whole: the environment, the cluster's code and the session's state on the first line, then the
 * namespace, pod and container, wrapped at the slashes rather than cut. The actions are in one menu at the end, so they
 * never push the names off a narrow screen or a large font.
 */
@Composable
private fun IdentityStrip(
    state: TerminalScreenState,
    running: Boolean,
    canScrollUp: Boolean,
    canScrollDown: Boolean,
    onIntent: (TerminalIntent) -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onShowKeyboard: () -> Unit,
) {
    val identity = state.identity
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
                    Row(
                        Modifier.semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        identity.environment?.let { EnvironmentSwatch(it) }
                        UntrustedText(identity.clusterCode, style = MaterialTheme.typography.labelLarge)
                    }
                    Status(state.phase)
                }
                UntrustedText(
                    "${identity.namespace}/${identity.pod}/${identity.container}",
                    modifier = Modifier.testTag(IDENTITY_TAG),
                    style = Pock8sTheme.type.monoSmall,
                    color = Pock8sTheme.colors.textMuted,
                    maxLines = Int.MAX_VALUE,
                    softBreakAfter = "/",
                )
            }
            ActionsMenu(state, running, canScrollUp, canScrollDown, onIntent, onCopy, onPaste, onShowKeyboard)
        }
    }
}

/**
 * Copy, the keyboard, Paste, scrolling by a page, the text size, Disconnect and Close. A drag and a pinch are the quick ways to scroll
 * and to the size; these are for one hand, a switch and a screen reader. The scrolling is offered when there is somewhere
 * to go: programs on the alternate screen (`vi`, `less`) have no scrollback.
 */
@Composable
private fun ActionsMenu(
    state: TerminalScreenState,
    running: Boolean,
    canScrollUp: Boolean,
    canScrollDown: Boolean,
    onIntent: (TerminalIntent) -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onShowKeyboard: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val description = stringResource(Res.string.actions_description)
    Box {
        TextAction(
            onClick = { open = true },
            modifier = Modifier.testTag(ACTIONS_TAG).semantics { contentDescription = description },
        ) {
            Text(stringResource(Res.string.actions), Modifier.clearAndSetSemantics {})
            Icon(Pock8sIcons.ChevronDown, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(16.dp.scaledLikeText()))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val close = { open = false }
            MenuItem(stringResource(Res.string.copy_screen), COPY_TAG, close, onCopy)
            if (running) {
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

/** The session's state in words, with a glyph so it never rests on colour alone; announced when it changes. */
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
        Modifier.testTag(TERMINAL_STATUS_TAG).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusGlyph(health, size = 14.dp)
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Overlay(state: TerminalScreenState, onIntent: (TerminalIntent) -> Unit, modifier: Modifier) {
    val phase = state.phase
    val card = modifier.padding(12.dp).widthIn(max = 560.dp).fillMaxWidth()
    when {
        phase is TerminalPhase.Confirm -> Card(card) {
            WriteConfirmation(
                target = phase.target,
                consequence = stringResource(Res.string.confirm_consequence, state.identity.container),
                action = stringResource(Res.string.confirm_action, state.identity.pod),
                friction = phase.friction,
                onConfirm = { onIntent(TerminalIntent.Confirm(it)) },
                onCancel = { onIntent(TerminalIntent.Leave) },
            )
        }
        phase is TerminalPhase.NeedsWindow -> Card(card) {
            ReadOnlyNotice(
                phase.target,
                WINDOW_MINUTES,
                onOpenWindow = { onIntent(TerminalIntent.OpenWriteWindow) },
                onCancel = { onIntent(TerminalIntent.Leave) },
            )
        }
        phase.ended -> Card(card) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                endText(phase)?.let { WholeUntrustedText(it, style = MaterialTheme.typography.bodyMedium) }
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
        state.paste != null -> Card(card) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.paste_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    pluralStringResource(Res.plurals.paste_body, state.paste.lines, state.paste.lines),
                    style = MaterialTheme.typography.bodyMedium,
                )
                // What would run, control characters shown as marks; only the start of a long text, and it says so.
                if (state.paste.cut) {
                    Text(
                        stringResource(Res.string.paste_preview_cut, PendingPaste.PREVIEW_LINES, state.paste.lines),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag(PASTE_PREVIEW_CUT_TAG),
                    )
                }
                Surface(color = Pock8sTheme.colors.surface, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                    UntrustedText(
                        state.paste.preview,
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
        state.clipboardRefused -> Card(card) {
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

@Composable
private fun Card(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        color = Pock8sTheme.colors.raised,
        shape = MaterialTheme.shapes.medium,
        shadowElevation = 6.dp,
    ) { Box(Modifier.verticalScroll(rememberScrollState())) { content() } }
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
