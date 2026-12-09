package io.github.johnnycube.pock8s.app

import android.app.Application
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.clipboard.keepSelectionsInTheApp
import io.github.johnnycube.pock8s.app.clusters.LoginLinkReceiver
import io.github.johnnycube.pock8s.app.lock.LockTriggers
import io.github.johnnycube.pock8s.app.platform.PortForwardHost
import io.github.johnnycube.pock8s.app.platform.clusterCodes
import io.github.johnnycube.pock8s.app.security.SecureWindowPolicy

class Pock8sApplication :
    Application(),
    LoginLinkReceiver {
    /** The compile-time checked dependency graph of the app. */
    val graph: AppGraph by lazy { createGraphFactory<AppGraph.Factory>().create(this) }

    /** The forwards' tie to the platform, which the forwards' service asks about the screen and the clusters' codes. */
    lateinit var forwardHost: PortForwardHost
        internal set

    override fun onCreate() {
        super.onCreate()
        // Before any activity exists, so every window of the app is protected from its first frame.
        registerActivityLifecycleCallbacks(SecureWindowPolicy())
        // Before the first composition, so no selection ever offers another app the text.
        keepSelectionsInTheApp()
        // The vault's prompt needs the resumed activity; the lock needs to hear about background, screen off and keyguard.
        registerActivityLifecycleCallbacks(graph.foregroundActivities)
        LockTriggers(this, graph.appLock).register()
        // After the lock's triggers: on the way to the background the window closes first, then forwards nobody sees stop.
        forwardHost = PortForwardHost(this, graph.portForwards, graph.notificationAccess, clusterCodes { graph.clusterRepository })
        forwardHost.register()
        BuildVariant.onCreate(this)
    }

    override fun receiveLoginLink(url: String): Boolean = graph.kubeGateway.receiveLoginRedirect(url)
}
