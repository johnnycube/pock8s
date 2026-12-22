package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.ui.input.key.KeyEvent

/** There is no desktop app; the desktop tests give their own stamps. Without them no hold by a key confirms. */
internal actual fun platformKeyStamps(): KeyStamps = object : KeyStamps {
    override fun of(event: KeyEvent) = KeyStamp(time = null, repeat = false, canceled = false)

    override fun now(): Long? = null
}
