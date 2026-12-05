package io.github.johnnycube.pock8s.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.fragment.app.FragmentActivity
import io.github.johnnycube.pock8s.app.lock.LockGate
import io.github.johnnycube.pock8s.data.vault.KeySecurityLevel
import io.github.johnnycube.pock8s.ui.dock.ContextDock
import io.github.johnnycube.pock8s.ui.dock.DockActions
import io.github.johnnycube.pock8s.ui.dock.DockState
import kotlinx.coroutines.launch

/**
 * The single activity. A `FragmentActivity` because BiometricPrompt hosts its UI in fragments. Everything it shows sits
 * behind [LockGate]: the first frame of every process is the lock screen.
 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // FLAG_SECURE and overlay hiding come from SecureWindowPolicy, registered in Pock8sApplication.
        val graph = (application as Pock8sApplication).graph
        val lock = graph.appLock

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val state by lock.state.collectAsState()
                val keyLevel by graph.credentialVault.securityLevel.collectAsState()
                val scope = rememberCoroutineScope()
                LockGate(
                    state = state,
                    softwareKeys = keyLevel == KeySecurityLevel.SOFTWARE,
                    onUnlock = lock::unlock,
                    onResume = lock::unlockOnResume,
                    onResetVault = {
                        scope.launch {
                            graph.credentialVault.reset()
                            lock.unlock()
                        }
                    },
                ) {
                    AppContent()
                }
            }
        }
    }
}

/** Placeholder content until the shell lands: the context dock over an empty screen. */
@Composable
private fun AppContent() {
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
    Scaffold(modifier = Modifier.testTag(APP_CONTENT_TAG), bottomBar = { ContextDock(demo, actions) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            Text("pock8s")
        }
    }
}

const val APP_CONTENT_TAG: String = "app-content"
