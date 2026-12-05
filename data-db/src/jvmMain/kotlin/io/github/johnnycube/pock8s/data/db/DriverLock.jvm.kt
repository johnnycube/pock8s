package io.github.johnnycube.pock8s.data.db

internal actual class DriverLock {
    private val monitor = Any()

    actual fun <T> withLock(block: () -> T): T = synchronized(monitor, block)
}
