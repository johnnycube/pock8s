package io.github.johnnycube.pock8s.app.clipboard

import io.github.johnnycube.pock8s.ui.clipboard.SECRET_COPY_LIMIT
import io.github.johnnycube.pock8s.ui.clipboard.TextCopier
import io.github.johnnycube.pock8s.ui.clipboard.pasteSafe
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** The platform clipboard as [SensitiveClipboard] needs it. Android: [AndroidClipboardPort]. */
interface ClipboardPort {
    /**
     * Replaces the clip with [text]. [marker] goes into the clip's description, so the app can tell its own clip later
     * without reading the content; [sensitive] hides the clip from the clipboard preview and from keyboards. False when
     * the platform refused the clip (too large for its transaction): the clipboard is as it was.
     */
    fun put(text: CharSequence, sensitive: Boolean, marker: String): Boolean

    /** The marker of the current clip, as far as the platform lets the app see it. */
    fun marker(): ClipMarker

    fun clear()

    /** Calls [listener] on the main thread each time the clip changes, here or in another app. */
    fun onChanged(listener: () -> Unit) = Unit
}

sealed interface ClipMarker {
    /**
     * Android 10 and later hide the clipboard from an app whose window has no focus: in the background, behind the
     * device's lock screen, under the biometric prompt. An empty clipboard looks the same.
     */
    data object Unreadable : ClipMarker

    /**
     * [marker] is null for a clip without one: another app's. [sensitive] is the clip's flag; [age] how long ago the app
     * copied it, on a clock that survives the app's process, null for a clip without a copy time.
     */
    data class Readable(val marker: String?, val sensitive: Boolean = false, val age: Duration? = null) : ClipMarker
}

/**
 * Every copy of the app (spec, "Security model"; security review, App lock 4; decision 0003, keyboard and clipboard
 * hygiene). A sensitive copy is flagged so the system hides its preview and keyboards keep it out of their history, and
 * it is taken off the clipboard [clearAfter] later and on every lock ([onLock]), but only while the clipboard still holds
 * that very clip: a later copy, in this app or in another, is never cleared.
 *
 * The app knows its clip by a random marker in the clip's description, kept in memory only; reading the description
 * does not count as reading the clipboard, so Android shows no "pasted" notice for it. Android lets only the focused
 * app read even that. When the time is up or the lock comes while the app cannot read ([ClipMarker.Unreadable]: the
 * user is in another app, the screen is off), clearing blindly could wipe what the user copied elsewhere since. So the
 * clear waits until the app can read again ([onReadable], when its window gets focus back), and then removes the clip
 * if it is still the app's. Until then a sensitive clip stays on the clipboard, flagged.
 *
 * The marker lives in memory, so a clip outlives a process that is killed or swiped away. The first time a new process
 * can read the clipboard, it adopts a clip that carries the app's marker key and the sensitive flag (only this app writes
 * that key): the clip's copy time, on a clock that survives the process, says how much of its [clearAfter] is left, and
 * it is cleared then, or at once when the time is up.
 *
 * A plain copy (a name, a command) replaces the clip like any other copy and is never cleared.
 *
 * Every copy, plain or sensitive, from a button or from Compose's own copy, loses the control characters a terminal
 * acts on ([pasteSafe]); only a Secret's value is copied exactly ([copySecret]).
 *
 * Call it from the main thread; [scope] runs the timer on it.
 */
class SensitiveClipboard(
    private val port: ClipboardPort,
    private val scope: CoroutineScope,
    private val clearAfter: Duration = CLEAR_AFTER,
    private val newMarker: () -> String = { UUID.randomUUID().toString() },
) : TextCopier {
    /** The marker of the sensitive clip the app put on the clipboard and has not seen replaced, else null. */
    private var pending: String? = null

    /** The time ran out or a lock came while the clipboard could not be read: clear as soon as it can. */
    private var due = false

    /** This process has looked for a sensitive clip of an ended one, or has copied, which replaced it anyway. */
    private var orphanChecked = false
    private var timer: Job? = null

    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override val clipboardChanges: Flow<Unit> = changes.asSharedFlow()

    init {
        port.onChanged { changes.tryEmit(Unit) }
    }

    /** The app went to the background: back in front, the clipboard may hold what the user copied elsewhere. */
    fun onBackground() {
        changes.tryEmit(Unit)
    }

    override fun copy(text: String, sensitive: Boolean) {
        put(pasteSafe(text), sensitive)
    }

    /**
     * A Secret's value (M4-12): exactly as it is, control characters and CR LF included, since a credential changed by a
     * single character is a wrong credential. The screen says before the tap when a value holds such characters. Longer
     * than [SECRET_COPY_LIMIT], or refused by the platform: nothing is copied, and false.
     */
    override fun copySecret(text: String): Boolean = text.length <= SECRET_COPY_LIMIT && put(text, sensitive = true)

    /** "Clear the clipboard" after a paste of a Secret's values (M4-8 A6): whatever the clipboard holds goes, on the tap. */
    override fun clearClipboard(): Boolean {
        port.clear()
        forget()
        return true
    }

    private fun put(text: String, sensitive: Boolean): Boolean {
        val marker = newMarker()
        if (!port.put(text, sensitive, marker)) return false
        forget()
        orphanChecked = true
        if (sensitive) track(marker, clearAfter)
        return true
    }

    /** The app locked: a sensitive clip goes now, or as soon as the clipboard can be read. */
    fun onLock() = clearWhenOurs()

    /** The app's window has focus again, so the clipboard can be read. */
    fun onReadable() {
        if (!orphanChecked) adoptOrphan()
        if (due) clearWhenOurs()
    }

    private fun adoptOrphan() {
        val current = port.marker() as? ClipMarker.Readable ?: return
        orphanChecked = true
        val marker = current.marker ?: return
        if (!current.sensitive) return
        val age = current.age
        val left = if (age == null || age < Duration.ZERO) Duration.ZERO else clearAfter - age
        if (left > Duration.ZERO) {
            track(marker, left)
        } else {
            pending = marker
            clearWhenOurs()
        }
    }

    private fun track(marker: String, clearIn: Duration) {
        pending = marker
        timer = scope.launch {
            delay(clearIn)
            timer = null
            clearWhenOurs()
        }
    }

    private fun clearWhenOurs() {
        val ours = pending ?: return
        when (val current = port.marker()) {
            ClipMarker.Unreadable -> due = true
            is ClipMarker.Readable -> {
                if (current.marker == ours) port.clear()
                forget()
            }
        }
    }

    private fun forget() {
        timer?.cancel()
        timer = null
        pending = null
        due = false
    }

    companion object {
        /** The spec's 60 seconds. */
        val CLEAR_AFTER: Duration = 60.seconds
    }
}
