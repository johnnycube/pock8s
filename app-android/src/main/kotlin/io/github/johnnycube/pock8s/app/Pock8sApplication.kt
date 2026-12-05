// NOT COMPILED YET.
package io.github.johnnycube.pock8s.app

import android.app.Application
import dev.zacsweers.metro.createGraph

class Pock8sApplication : Application() {
    /** The compile-time checked dependency graph of the app. */
    val graph: AppGraph by lazy { createGraph<AppGraph>() }
}
