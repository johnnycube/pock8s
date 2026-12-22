package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.ui.input.key.KeyEvent

/** Not yet read from a hardware keyboard on iOS: no hold by a key confirms there, a finger and VoiceOver do. */
internal actual fun platformKeyStamps(): KeyStamps = object : KeyStamps {
    override fun of(event: KeyEvent) = KeyStamp(time = null, repeat = false, canceled = false)

    override fun now(): Long? = null
}
