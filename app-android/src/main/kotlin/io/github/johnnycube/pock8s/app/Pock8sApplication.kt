package io.github.johnnycube.pock8s.app

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.clipboard.keepSelectionsInTheApp
import io.github.johnnycube.pock8s.app.clusters.LoginLinkReceiver
import io.github.johnnycube.pock8s.app.clusters.OpenClusterReceiver
import io.github.johnnycube.pock8s.app.clusters.QrDecoded
import io.github.johnnycube.pock8s.app.clusters.QrScanHost
import io.github.johnnycube.pock8s.app.lock.LockTriggers
import io.github.johnnycube.pock8s.app.platform.PortForwardHost
import io.github.johnnycube.pock8s.app.platform.clusterCodes
import io.github.johnnycube.pock8s.app.platform.leaveScreenReaderInPlace
import io.github.johnnycube.pock8s.app.security.SecureWindowPolicy
import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import kotlinx.coroutines.flow.StateFlow

open class Pock8sApplication :
    Application(),
    LoginLinkReceiver,
    OpenClusterReceiver,
    QrScanHost {
    /** The compile-time checked dependency graph of the app. A test of the whole app hands in its own. */
    open val graph: AppGraph by lazy { createGraphFactory<AppGraph.Factory>().create(this) }

    /** The forwards' tie to the platform, which the forwards' service asks about the screen and the clusters' codes. */
    lateinit var forwardHost: PortForwardHost
        internal set

    override fun onCreate() {
        super.onCreate()
        // Before any activity exists, so every window of the app is protected from its first frame.
        registerActivityLifecycleCallbacks(SecureWindowPolicy())
        // Before the first composition, so no selection ever offers another app the text.
        keepSelectionsInTheApp()
        leaveScreenReaderInPlace()
        // The vault's prompt needs the resumed activity; the lock needs to hear about background, screen off and keyguard.
        registerActivityLifecycleCallbacks(graph.foregroundActivities)
        // The clipboard hears the screen-off first: a copy of the app it knows to be its own goes before the lock begins.
        LockTriggers(this, graph.appLock, onScreenOff = graph.clipboard::onScreenOff).register()
        // The clipboard's backstop for a focus loss that never came. Here, not in a composition: a finished activity's
        // composition is gone before the process's stop arrives, 700 ms after its last activity stopped.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) graph.clipboard.onBackground() },
        )
        // After the lock's triggers: on the way to the background the window closes first, then forwards nobody sees stop.
        forwardHost = PortForwardHost(
            this,
            graph.portForwards,
            graph.notificationAccess,
            clusterCodes { graph.clusterRepository },
            granted = graph.notificationAccess.granted,
        )
        forwardHost.register()
        // Off the main thread. The user's trusted files follow the open of the database, and the shell waits for them.
        graph.descriptorStartup.start()
    }

    override fun receiveLoginLink(url: String): Boolean = graph.kubeGateway.receiveLoginRedirect(url)

    // The scanner's way to the import, in memory: the pickers keep a code only while a scan waits and the app is unlocked.
    override val scanWanted: StateFlow<Boolean> get() = graph.kubeconfigPickers.scanWanted

    override fun deliverScan(decoded: QrDecoded) = graph.kubeconfigPickers.deliverScan(decoded)

    // Checked here, kept in memory; the shell matches it after the unlock (spec, "Open from another app"). The process is
    // started only while an activity of the app is on the screen: the entry itself finishes in onCreate, before its start.
    override fun receiveOpenCluster(servers: List<String?>) = graph.clusterOpenRequests.offer(
        OpenClusterRequest.of(servers),
        inFront = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
    )
}
