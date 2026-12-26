package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.terminal.KeyModifiers
import io.github.johnnycube.pock8s.terminal.TerminalKey
import io.github.johnnycube.pock8s.ui.guard.WriteTarget

/** Who and where the shell runs, for the identity strip. Cluster data until a plan names the stored profile. */
@Immutable
data class TerminalIdentity(
    /** Null while it is not known, as after a restore: the strip then names no cluster. */
    val clusterCode: String?,
    val environment: Environment?,
    val namespace: String,
    val pod: String,
    val container: String,
)

/** Why a session that ran is no longer open, as the closed state says it. */
enum class TerminalClosed {
    /** The user left the screen or closed the session. */
    BY_USER,

    /** The app locked or went to the background. */
    LOCKED,

    /** The write window the shell was confirmed in closed or ran out. */
    WINDOW_CLOSED,

    /** The cluster's session closed: removed, evicted or signed out. */
    SESSION_CLOSED,

    /** The screen came back after the app was closed; its shell ended with the process. */
    RESTORED,
}

/** Why no shell opened, or why it ended without an exit code. */
@Immutable
sealed interface TerminalFailure {
    data class Exec(val failure: ExecFailure) : TerminalFailure

    /** The guard refuses this exec outright; [reason] is the guard's. */
    data class Refused(val reason: String) : TerminalFailure

    /** The confirmation did not match what the guard asked for, for example after the cluster's profile changed. */
    data class Rejected(val reason: String) : TerminalFailure

    /** The ticket could not be redeemed: the app locked, the window closed or the confirmation took too long. */
    data class TicketRefused(val reason: Redemption.Reason) : TerminalFailure
}

/** Where the session stands. Every state but [Running] and [Connecting] offers Reconnect; none reconnects by itself. */
@Immutable
sealed interface TerminalPhase {
    /** Asking the guard what this shell needs. */
    data object Planning : TerminalPhase

    /** The confirmation the guard asks for, before anything is sent. */
    data class Confirm(val target: WriteTarget, val friction: Friction) : TerminalPhase

    /** The cluster is read-only until a write window opens. */
    data class NeedsWindow(val target: WriteTarget) : TerminalPhase

    data object Connecting : TerminalPhase

    data object Running : TerminalPhase

    data class Exited(val code: Int) : TerminalPhase

    data class Failed(val failure: TerminalFailure) : TerminalPhase

    data class Closed(val reason: TerminalClosed) : TerminalPhase

    val ended: Boolean get() = this is Exited || this is Failed || this is Closed

    /** Why the shell did not open, when the phone's prompt or a credential resolves it; the screen offers it beside Reconnect. */
    val toResolve: KubeFailure?
        get() = (((this as? Failed)?.failure as? TerminalFailure.Exec)?.failure as? ExecFailure.Kube)?.failure
            ?.takeIf { it.resolution == FailureResolution.CONFIRM_IDENTITY || it.resolution == FailureResolution.ADD_CREDENTIAL }
}

/**
 * A paste with a line break, held until the user says to send it. The prompt shows its start, with control characters as
 * visible marks, so the user sees what would run; every window of the app is kept out of screenshots, this one too.
 */
@Immutable
data class PendingPaste(val text: String) {
    /** A line break at the end ends the last line; it adds none. */
    val lines: Int get() = text.trimEnd('\n', '\r').lines().size
    val characters: Int get() = text.length

    /**
     * The start the prompt shows: the first [PREVIEW_LINES] lines as they are, their own line breaks and control
     * characters included, so the marks the screen draws for them stay where they are in the text.
     */
    val preview: String get() {
        if (!cut) return text
        var ends = 0
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (char == '\n' || char == '\r') {
                if (++ends == PREVIEW_LINES) return text.substring(0, index)
                if (char == '\r' && text.getOrNull(index + 1) == '\n') index++
            }
            index++
        }
        return text
    }

    /** Whether [preview] leaves lines out, so the prompt says "first 6 of N lines". */
    val cut: Boolean get() = lines > PREVIEW_LINES

    companion object {
        const val PREVIEW_LINES: Int = 6
    }
}

/** Everything of the screen but the cells, which come as [TerminalFrame] at their own pace. */
@Immutable
data class TerminalScreenState(
    val identity: TerminalIdentity,
    val phase: TerminalPhase = TerminalPhase.Planning,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    /** The key row's page, 0 or 1. */
    val keyPage: Int = 0,
    /** In sp; pinch changes it within [MIN_FONT_SIZE] and [MAX_FONT_SIZE]. */
    val fontSize: Float = DEFAULT_FONT_SIZE,
    val paste: PendingPaste? = null,
    /** The program tried to set the clipboard; said once per session. */
    val clipboardRefused: Boolean = false,
) {
    companion object {
        const val MIN_FONT_SIZE: Float = 8f
        const val MAX_FONT_SIZE: Float = 28f
        const val DEFAULT_FONT_SIZE: Float = 13f
    }
}

sealed interface TerminalIntent {
    /** The answer of the confirmation sheet. */
    data class Confirm(val confirmation: Confirmation) : TerminalIntent

    /** Leaves the screen; the session closes with it. */
    data object Leave : TerminalIntent

    data object OpenWriteWindow : TerminalIntent

    /** A new shell after the last one ended: a new exec through the gate. Never sent by the screen on its own. */
    data object Reconnect : TerminalIntent

    /** Opens the screen that resolves why the shell did not open: the phone's prompt or the missing credential. */
    data object Resolve : TerminalIntent

    /** Ends the running shell without leaving. */
    data object Disconnect : TerminalIntent

    /** A key of the key row, or of a hardware keyboard with the [held] modifiers; the latched ones add to them. */
    data class Key(val key: TerminalKey, val held: KeyModifiers = KeyModifiers.None) : TerminalIntent

    /** Text the keyboard typed; the latched Ctrl and Alt, and the [held] ones, apply to its first character. */
    data class Type(val text: String, val held: KeyModifiers = KeyModifiers.None) : TerminalIntent

    data object ToggleCtrl : TerminalIntent

    data object ToggleAlt : TerminalIntent

    data class KeyPage(val page: Int) : TerminalIntent

    /** The size in cells the view measured. */
    data class Resize(val columns: Int, val rows: Int) : TerminalIntent

    /** Lines into the scrollback (positive) or back towards the output (negative). */
    data class Scroll(val lines: Int) : TerminalIntent

    /** Pages into the scrollback (positive) or back towards the output (negative). */
    data class ScrollPages(val pages: Int) : TerminalIntent

    data object ScrollToBottom : TerminalIntent

    data class FontSize(val sp: Float) : TerminalIntent

    /** Text from the clipboard, from the Paste button only. */
    data class Paste(val text: String) : TerminalIntent

    data object SendPaste : TerminalIntent

    data object CancelPaste : TerminalIntent

    data object DismissClipboardNotice : TerminalIntent
}

/** Whether the intent may put keys or text into the shell. */
internal val TerminalIntent.reachesShell: Boolean
    get() = this is TerminalIntent.Key || this is TerminalIntent.Type || this is TerminalIntent.Paste || this == TerminalIntent.SendPaste
