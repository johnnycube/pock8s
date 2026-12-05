package io.github.johnnycube.pock8s.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge to edge: the dock and the rail pad themselves for the system bars.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // FLAG_SECURE and overlay hiding come from SecureWindowPolicy, registered in Pock8sApplication.
        val graph = (application as Pock8sApplication).graph
        setContent { Pock8sApp(graph) }
    }
}
