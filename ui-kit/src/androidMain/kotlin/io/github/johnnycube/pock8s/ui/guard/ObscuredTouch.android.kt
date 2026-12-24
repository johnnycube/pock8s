package io.github.johnnycube.pock8s.ui.guard

import android.view.MotionEvent

/** Flags the platform sets when another app's window covered all or part of this window during the touch. */
private const val OBSCURED_FLAGS = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED

/** True when another window was drawn over the touched window, the signature of a tapjacking attempt. */
fun MotionEvent.isObscured(): Boolean = flags and OBSCURED_FLAGS != 0

internal actual fun platformObscuredTouches(): ObscuredTouches = ObscuredTouches { it.motionEvent?.isObscured() == true }
