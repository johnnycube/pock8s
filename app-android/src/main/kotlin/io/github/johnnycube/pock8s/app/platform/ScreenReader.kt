package io.github.johnnycube.pock8s.app.platform

import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AndroidComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.LocalScreenReader
import io.github.johnnycube.pock8s.ui.keys.ReaderMark
import io.github.johnnycube.pock8s.ui.keys.ReaderMarked
import io.github.johnnycube.pock8s.ui.keys.ReaderPlace

/**
 * Leaves a screen reader where it is when something scrolls. In keyboard mode, which a typed PIN is enough for, Compose
 * reports after every scroll that the screen reader went to the control that has the keyboard's focus, so that its frame
 * follows that control. The reader is seldom there: the system then takes its focus away from where it is, and TalkBack
 * starts the screen again, in a followed log at every line. For the whole process, before the first composition.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun leaveScreenReaderInPlace() {
    AndroidComposeUiFlags.isScrollAccessibilityFocusEventEnabled = false
}

/**
 * Tells [content] whether a screen reader that moves by touch is on (TalkBack), and which control it is on
 * ([LocalReaderPlace]). A screen reader gives a control its own focus, not the keyboard's, and Compose offers no way to
 * see it: the events the app itself sends to the service are read on their way out, and of the control only its test tag,
 * which is its resource id. Nothing is kept of what is read.
 */
@Composable
fun ProvideScreenReader(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    val place = remember { ReaderPlace() }
    var on by remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        manager.addTouchExplorationStateChangeListener(listener)
        on = manager.isTouchExplorationEnabled
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    val compose = LocalView.current
    DisposableEffect(compose, place, on) {
        // The parent of the view Compose draws into: every event of the app's controls passes it.
        val parent = compose.parent as? ViewGroup
        if (on) {
            parent?.accessibilityDelegate = ReaderFocus(compose, place)
            place.mark = { readControl(compose) }
            place.bring = { mark -> bringReader(compose, mark) }
        }
        // Without asking [on], which is false already when this runs because the screen reader went.
        onDispose {
            parent?.accessibilityDelegate = null
            place.mark = { null }
            place.bring = { false }
            place.left()
        }
    }
    CompositionLocalProvider(LocalScreenReader provides on, LocalReaderPlace provides place, content = content)
}

/** The id of the control the reader is on. Android's node does not tell its id, so the controls are asked one by one. */
private fun readControl(compose: View): Int? {
    val nodes = compose.accessibilityNodeProvider ?: return null
    if (nodes.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) == null) return null
    return (compose as? RootForTest)?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = false).orEmpty()
        .firstOrNull { nodes.createAccessibilityNodeInfo(it.id)?.isAccessibilityFocused == true }?.id
}

private fun bringReader(compose: View, mark: Any): Boolean {
    val nodes = compose.accessibilityNodeProvider ?: return false
    val id = when (mark) {
        is ReaderMark -> (compose as? RootForTest)?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = false).orEmpty()
            .lastOrNull { it.config.getOrNull(ReaderMarked) === mark }?.id
        else -> mark as? Int
    } ?: return false
    val control = nodes.createAccessibilityNodeInfo(id) ?: return false
    // Asked for a control that has the reader already, Android answers false.
    return control.isAccessibilityFocused || nodes.performAction(id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
}

private class ReaderFocus(private val compose: View, private val place: ReaderPlace) : View.AccessibilityDelegate() {
    override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent): Boolean {
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> read()
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED -> place.left()
            // Of a control that goes with the reader on it Compose reports only that the content changed.
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> if (place.tag != null) read()
        }
        return super.onRequestSendAccessibilityEvent(host, child, event)
    }

    private fun read() {
        val node = compose.accessibilityNodeProvider?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        place.at(node?.viewIdResourceName)
    }
}
