package io.github.johnnycube.pock8s.data.demo

/**
 * Where a port-forward of the demo listens: on this device's IPv4 loopback address, and nowhere else. No function here takes or
 * tells an address, so whoever holds one of these can neither name another address nor reach out. The app's is
 * `SystemLoopbackListeners`; most tests use one in memory.
 */
interface LoopbackListeners {
    /** Listens on [port], or on a free one the system chooses when it is 0. */
    fun listen(port: Int): Listening

    sealed interface Listening {
        class Started(val listener: LoopbackListener) : Listening

        data object PortInUse : Listening

        /** The port cannot be had for another reason. */
        data object Unavailable : Listening
    }
}

/** One local port that listens. */
interface LoopbackListener {
    val port: Int

    /**
     * The next connection; null once nothing listens any more, whether by [close] or because the listener failed. A caller that is
     * cancelled meanwhile closes the listener, and with it a connection that came in at that moment.
     */
    suspend fun accept(): LoopbackConnection?

    /** Safe to call more than once. */
    fun close()
}

/** One connection of a program on this device. A caller that is cancelled in [read] or [write] closes it. */
interface LoopbackConnection {
    /** Reads into [buffer] and says how many bytes, at least one; -1 at the end or when the connection broke. */
    suspend fun read(buffer: ByteArray): Int

    /** Whether all of [bytes] went out. */
    suspend fun write(bytes: ByteArray): Boolean

    /** Safe to call more than once. */
    fun close()
}
