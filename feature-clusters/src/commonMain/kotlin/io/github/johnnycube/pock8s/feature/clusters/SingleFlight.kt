package io.github.johnnycube.pock8s.feature.clusters

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Runs one block at a time. A double tap on "Open a kubeconfig file" or "Scan a QR code" would otherwise open two
 * pickers, ask for the camera twice or open two scanners, the second cancelling the first one's wait. Main thread
 * only, as the taps that call it. The same class as poctos's.
 */
class SingleFlight {
    private var running: Job? = null

    /** Launches [block] in [scope] and returns true, or returns false while the last one still runs. */
    fun start(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit): Boolean {
        if (running?.isActive == true) return false
        running = scope.launch(block = block)
        return true
    }
}
