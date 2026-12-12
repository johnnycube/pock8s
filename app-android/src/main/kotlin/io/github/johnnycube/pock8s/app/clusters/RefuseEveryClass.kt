package io.github.johnnycube.pock8s.app.clusters

import android.os.Bundle

/**
 * Has this bundle build no object of a class when it reads another app's extras: every Serializable and Parcelable in
 * them fails to load instead of being built (S5 review L1). On Android 12 and older a bundle reads all its values on the
 * first access, so a foreign Serializable under any key would run its own deserialisation code in pock8s, and a nested
 * HashSet holds `onCreate` for minutes; from Android 13 on only the value of the key read is built. With this loader the
 * read fails, the catch in [OpenClusterIntents] turns it into no request, and a string array, which needs no class, still
 * reads. The one class loader of main code; `WriteGateArchitectureTest` allows exactly these lines.
 */
internal fun Bundle.refusingEveryClass(): Bundle = apply { classLoader = NoClasses }

/** Loads no class, not even the platform's: its parent is none and it finds nothing itself. */
private object NoClasses : ClassLoader(null) {
    override fun loadClass(name: String?, resolve: Boolean): Class<*> = throw ClassNotFoundException()
}
