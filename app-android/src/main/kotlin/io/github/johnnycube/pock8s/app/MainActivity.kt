package io.github.johnnycube.pock8s.app

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.toArgb
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import io.github.johnnycube.pock8s.ui.theme.themeVariantOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The single activity. A `FragmentActivity` because BiometricPrompt hosts its UI in fragments. Everything it shows sits
 * behind the lock gate of [Pock8sApp]: the first frame of every process is the lock screen.
 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val graph = (application as Pock8sApplication).graph
        // Edge to edge: the dock and the rail pad themselves for the system bars. The bars and the window background
        // follow the chosen theme from the first frame, not only Android's dark theme setting.
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        applyWindowColors(Pock8sColors.of(themeVariantOf(graph.appSettings().value.theme, systemDark)))
        super.onCreate(savedInstanceState)
        // FLAG_SECURE and overlay hiding come from SecureWindowPolicy, registered in Pock8sApplication.
        // Before the activity starts: result launchers must be registered on every creation, rotation included.
        graph.kubeconfigPickers.attach(this)
        graph.textFilePicker.attach(this)
        graph.actionLogFiles.attach(this)
        graph.localNetworkAccess.attach(this)
        graph.notificationAccess.attach(this)
        setContent { Pock8sApp(graph, onWindowColors = ::applyWindowColors) }
        // For the splash screen of the next start, which Android draws before any of this runs.
        lifecycleScope.launch {
            graph.appSettings().map { it.theme }.distinctUntilChanged().collect { syncApplicationNightMode(this@MainActivity, it) }
        }
    }

    /**
     * The window has focus: only now does Android let the app read the clipboard and see whether a sensitive copy is still
     * its own, so a clear that had to wait (its 60 seconds ran out or the app locked while another window had focus, or
     * while Android froze the app in the background) runs here, first, locked or not. Not `onResume` or `onStart`: the
     * app may be resumed behind the system's prompt or another window that holds the focus. The lock screen asks for its
     * prompt only after this ran (`LockGate`): Android delivers a gain of the focus quickly followed by its loss as the
     * loss alone, so a prompt asked for at the resume could take the focus before this read (third device walk, S9).
     *
     * A focus lost goes to the clipboard too: with the screen going off, it is the last moment the app knows its copy is
     * still on the clipboard, and the copy goes now (`SensitiveClipboard.onFocusLost`). The callback arrives at once:
     * the app is in front, so Android does not freeze it.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        val clipboard = (application as Pock8sApplication).graph.clipboard
        if (hasFocus) clipboard.onReadable() else clipboard.onFocusLost()
        super.onWindowFocusChanged(hasFocus)
    }

    /** The system bar icons in the theme's contrast, with the platform's default scrims, and the window background. */
    private fun applyWindowColors(colors: Pock8sColors) {
        val dark = colors.isDark
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
            navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
        )
        window.setBackgroundDrawable(ColorDrawable(colors.canvas.toArgb()))
    }

    private companion object {
        // The scrims enableEdgeToEdge uses by default for three-button navigation.
        val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
