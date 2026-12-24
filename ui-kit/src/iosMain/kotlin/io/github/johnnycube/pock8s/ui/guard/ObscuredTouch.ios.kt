package io.github.johnnycube.pock8s.ui.guard

/** iOS draws no other app's window over this one. */
internal actual fun platformObscuredTouches(): ObscuredTouches = ObscuredTouches { false }
