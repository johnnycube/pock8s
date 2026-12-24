package io.github.johnnycube.pock8s.ui.guard

/** There is no desktop app; the desktop tests give their own flags. */
internal actual fun platformObscuredTouches(): ObscuredTouches = ObscuredTouches { false }
