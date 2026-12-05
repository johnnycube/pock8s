// NOT COMPILED YET. Placeholder screen that shows the context dock.
package io.github.johnnycube.pock8s.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.johnnycube.pock8s.ui.dock.ContextDock
import io.github.johnnycube.pock8s.ui.dock.DockActions
import io.github.johnnycube.pock8s.ui.dock.DockState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Secure by default: no screenshots and no content in the recents preview.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        val noop = {}
        val actions = DockActions(noop, noop, noop, noop, noop, noop, noop, noop, noop)
        val demo = DockState(
            clusterCode = "PRD",
            environmentColor = Color(0xFFD32F2F),
            readOnly = true,
            writeWindowSeconds = 0,
            namespace = "payments",
            kind = "po",
            activityCount = 2,
        )

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Scaffold(bottomBar = { ContextDock(demo, actions) }) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                        Text("pock8s")
                    }
                }
            }
        }
    }
}
