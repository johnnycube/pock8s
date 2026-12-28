package io.github.johnnycube.pock8s.data.demo

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel

/** Listeners without a socket: a test connects to them itself. */
internal class MemoryListeners : LoopbackListeners {
    val opened = mutableListOf<MemoryListener>()

    /** The answer instead of a listener. */
    var refusal: LoopbackListeners.Listening? = null

    /** Runs right after a port listens. */
    var atListening: () -> Unit = {}

    fun last(): MemoryListener = opened.last()

    override fun listen(port: Int): LoopbackListeners.Listening {
        refusal?.let { return it }
        val listener = MemoryListener(if (port == 0) 40_000 + opened.size else port)
        opened += listener
        atListening()
        return LoopbackListeners.Listening.Started(listener)
    }
}

internal class MemoryListener(override val port: Int) : LoopbackListener {
    private val waiting = Channel<MemoryConnection>(Channel.UNLIMITED)
    var isClosed = false
        private set

    /** A program connects; [stalls] when it never takes an answer. */
    fun connect(stalls: Boolean = false): MemoryConnection {
        check(!isClosed) { "refused: nothing listens on $port" }
        return MemoryConnection(stalls).also { waiting.trySend(it) }
    }

    /** The system takes the listener away. */
    fun breakDown() {
        waiting.close()
    }

    override suspend fun accept(): LoopbackConnection? = waiting.receiveCatching().getOrNull()

    override fun close() {
        isClosed = true
        waiting.close()
    }
}

/** Both ends of one connection: what the program sends, and what it got when the connection closed. */
internal class MemoryConnection(private val stalls: Boolean) : LoopbackConnection {
    private val sent = Channel<ByteArray>(Channel.UNLIMITED)
    private val received = StringBuilder()
    private val closed = CompletableDeferred<Unit>()
    val isClosed: Boolean get() = closed.isCompleted

    fun send(text: String) {
        text.encodeToByteArray().toList().chunked(1000).forEach { sent.trySend(it.toByteArray()) }
    }

    /** The program sends nothing more. */
    fun sendEnd() {
        sent.close()
    }

    /** All that came until the connection was closed. */
    suspend fun receivedToTheEnd(): String {
        closed.await()
        return received.toString()
    }

    override suspend fun read(buffer: ByteArray): Int {
        val bytes = sent.receiveCatching().getOrNull() ?: return -1
        bytes.copyInto(buffer)
        return bytes.size
    }

    override suspend fun write(bytes: ByteArray): Boolean {
        if (stalls) awaitCancellation()
        received.append(bytes.decodeToString())
        return true
    }

    override fun close() {
        closed.complete(Unit)
    }
}
