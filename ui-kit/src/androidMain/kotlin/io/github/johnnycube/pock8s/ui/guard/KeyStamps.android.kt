package io.github.johnnycube.pock8s.ui.guard

import android.os.SystemClock
import androidx.compose.ui.input.key.KeyEvent

/**
 * Android's own key event: its time is the uptime of the press or the release as the input system stamped it, a repeat
 * counts on from the first key down and keeps that key down's time, and a release taken away (the window lost the focus
 * under the key) is canceled.
 */
internal actual fun platformKeyStamps(): KeyStamps = object : KeyStamps {
    override fun of(event: KeyEvent): KeyStamp {
        val native = event.nativeKeyEvent
        return KeyStamp(time = native.eventTime, repeat = native.repeatCount > 0, canceled = native.isCanceled, pressed = native.downTime)
    }

    override fun now(): Long = SystemClock.uptimeMillis()
}
