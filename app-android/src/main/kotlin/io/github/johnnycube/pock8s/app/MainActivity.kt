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
