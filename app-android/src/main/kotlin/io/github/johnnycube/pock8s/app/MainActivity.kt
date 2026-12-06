package io.github.johnnycube.pock8s.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity

/**
 * The single activity. A `FragmentActivity` because BiometricPrompt hosts its UI in fragments. Everything it shows sits
 * behind the lock gate of [Pock8sApp]: the first frame of every process is the lock screen.
 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge to edge: the dock and the rail pad themselves for the system bars.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // FLAG_SECURE and overlay hiding come from SecureWindowPolicy, registered in Pock8sApplication.
        val graph = (application as Pock8sApplication).graph
        // Before the activity starts: result launchers must be registered on every creation, rotation included.
        graph.kubeconfigPickers.attach(this)
        graph.localNetworkAccess.attach(this)
        setContent { Pock8sApp(graph) }
    }
}
