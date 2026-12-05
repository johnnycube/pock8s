package io.github.johnnycube.pock8s.app

import android.app.Application
import dev.zacsweers.metro.createGraph
import io.github.johnnycube.pock8s.app.security.SecureWindowPolicy

class Pock8sApplication : Application() {
    /** The compile-time checked dependency graph of the app. */
    val graph: AppGraph by lazy { createGraph<AppGraph>() }

    override fun onCreate() {
        super.onCreate()
        // Before any activity exists, so every window of the app is protected from its first frame.
        registerActivityLifecycleCallbacks(SecureWindowPolicy())
    }
}
