package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.data.demo.LoopbackListeners.Listening
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * The one place where the demo opens a socket: a TCP listener on the IPv4 loopback address, for a port-forward the user confirmed.
 * Only programs on this device reach it. It never opens a way out, looks up a name or speaks TLS; `DemoSourcesTest` holds this file
 * to a literal list of what it may name, and lets no other file of the demo name a class of Java at all.
 */
object SystemLoopbackListeners : LoopbackListeners {
    /** From its bytes: no name lookup. */
    private val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    /** The connections the system keeps waiting while the forward has as many as it takes. */
    private const val BACKLOG = 16

    override fun listen(port: Int): Listening {
        require(port == 0 || port in 1024..65535) { "local port $port" }
        return try {
            Listening.Started(SystemListener(ServerSocket(port, BACKLOG, LOOPBACK)))
        } catch (refused: IOException) {
            // The system's words, the same on Linux and Android.
            if (refused.message.orEmpty().contains("in use", ignoreCase = true)) Listening.PortInUse else Listening.Unavailable
        }
    }

    /** Whether an accepted connection was made on this device to the loopback address: what it says itself, not what was asked for. */
    internal fun isLocal(accepted: Socket): Boolean =
        accepted.localAddress == LOOPBACK && accepted.inetAddress?.isLoopbackAddress == true
}

/** Accepts on [server]. A connection that is not local closes the listener, too: then it does not listen where it should. */
internal class SystemListener(private val server: ServerSocket) : LoopbackListener {
    /** One thread to accept, and one for each connection the forward takes. */
    private val io = Dispatchers.IO.limitedParallelism(THREADS)

    override val port: Int = server.localPort

    override suspend fun accept(): LoopbackConnection? {
        var accepted: Socket? = null
        // detekt: the cancellation goes on, after what came in meanwhile is closed.
        @Suppress("SuspendFunSwallowedCancellation")
        try {
            blocking(io, ::close, otherwise = Unit) { accepted = server.accept() }
        } catch (cancelled: CancellationException) {
            accepted?.let { quietly(it::close) }
            throw cancelled
        }
        val socket = accepted ?: return null.also { close() }
        if (SystemLoopbackListeners.isLocal(socket)) return SystemConnection(socket, io)
        quietly(socket::close)
        close()
        return null
    }

    override fun close() = quietly(server::close)

    private companion object {
        const val THREADS = 17
    }
}

private class SystemConnection(private val socket: Socket, private val io: CoroutineDispatcher) : LoopbackConnection {
    override suspend fun read(buffer: ByteArray): Int = blocking(io, ::close, otherwise = -1) { socket.getInputStream().read(buffer) }

    override suspend fun write(bytes: ByteArray): Boolean = blocking(io, ::close, otherwise = false) {
        socket.getOutputStream().write(bytes)
        true
    }

    override fun close() = quietly(socket::close)
}

/**
 * [call] on [io], or [otherwise] when it fails. A thread that waits in a socket cannot be interrupted, so a caller that is cancelled
 * closes the socket with [close], which ends the call; only then does this return.
 */
private suspend fun <T> blocking(io: CoroutineDispatcher, close: () -> Unit, otherwise: T, call: () -> T): T = coroutineScope {
    val result = async(io) {
        try {
            call()
        } catch (_: IOException) {
            otherwise
        }
    }
    // detekt: the cancellation goes on, after the socket is closed.
    @Suppress("SuspendFunSwallowedCancellation")
    try {
        result.await()
    } catch (cancelled: CancellationException) {
        close()
        throw cancelled
    }
}

private fun quietly(close: () -> Unit) {
    try {
        close()
    } catch (_: IOException) {
        // Closed already.
    }
}
