package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.KeyEvent

/**
 * What the platform stamped on a key event, for [HoldToConfirmButton]: [time] is when the key went down or came up, on
 * the platform's clock and not when the app came to the event, null where the platform does not say. [repeat] is a key
 * down that repeats a held key, whose press began earlier and maybe on another control or in another window. [pressed]
 * is when that press began, the first key down, on the same clock; null where the platform does not say. [canceled] is
 * a key up that is no release: the platform took the press away, as Android does when the window loses the focus.
 */
internal class KeyStamp(val time: Long?, val repeat: Boolean, val canceled: Boolean, val pressed: Long? = null)

/** Reads the [KeyStamp] of a key event. Tests give their own, as a desktop test's key events carry no platform event. */
internal interface KeyStamps {
    fun of(event: KeyEvent): KeyStamp

    /** Now, on the clock of [KeyStamp.time]; null where the platform has none. */
    fun now(): Long?
}

/** The platform's stamps; on a platform that has none every time is null, and no hold by a key confirms there. */
internal expect fun platformKeyStamps(): KeyStamps

internal val LocalKeyStamps = staticCompositionLocalOf { platformKeyStamps() }
