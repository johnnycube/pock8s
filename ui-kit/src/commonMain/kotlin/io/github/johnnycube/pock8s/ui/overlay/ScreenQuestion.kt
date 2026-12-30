package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import io.github.johnnycube.pock8s.ui.keys.quietFocus

/**
 * A question that a screen shows in its own layout, over something that is typed into: no sheet, but the keyboard is the
 * question's as in one ([Overlay]). The focus comes into it when it opens, without a ring on a button, Tab goes round in it and
 * the arrows stop at its edge, and of the shell's keys only Esc acts ([HoldsKeys]). Esc and the system's Back are its [onDismiss]
 * and leave the screen where it is. A screen reader is brought to its [sheetTitle]. When it closes, the focus and the reader are
 * back where they were. After a sheet over it the focus comes into it again.
 */
@Composable
fun ScreenQuestion(onDismiss: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val focusAfter = LocalFocusAfterOverlay.current
    val focus = rememberOverlayFocus()
    val steppedBack = rememberSteppedBack()
    HoldsKeys()
    LocalSystemBack.current(onDismiss)
    DisposableEffect(focusAfter) {
        // The focus moves in a frame from now, so this is still the control that had it.
        val question = focusAfter?.opened()
        onDispose { if (question != null) focusAfter.closed(question) }
    }
    Column(modifier.escDismisses(onDismiss).overlayFocus(focus)) {
        Box(Modifier.quietFocus(focus.start))
        CompositionLocalProvider(LocalOverlayFocus provides focus, content = content)
        Box(Modifier.quietFocus(focus.end))
    }
    if (!steppedBack()) ComesInto(focus)
}
