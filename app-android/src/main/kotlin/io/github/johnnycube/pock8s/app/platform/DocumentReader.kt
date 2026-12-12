package io.github.johnnycube.pock8s.app.platform

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The one read of a document the user picked with the system's document picker, for the kubeconfig import and the
 * manifest's Open file (M4-8 A4a): opened read-only through [open] (the content resolver), read once into memory up to
 * one byte past the caller's limit, so the caller can tell a file at the limit from a longer one, and closed. No copy in
 * app storage or a cache file, no persisted URI permission, no log line.
 *
 * The lock decides twice. The document is opened only once `unlocked` says so, so nothing of a file is read while the
 * app is locked, and a caller that is gone by then (its coroutine cancelled) reads nothing. And the bytes are handed over
 * only if the app is still unlocked when the read ends: a lock that comes while the provider delivers (a slow cloud
 * document, the screen turned off) zeroes them and gives [Read.Locked].
 *
 * The provider is another app and may never answer. The read runs on a thread of its own that this function does not
 * wait for: after [timeout], or when the caller is cancelled (the screen left), the stream is closed, which ends a read
 * blocked on it, and whatever arrives later is zeroed. A provider that hangs in opening the document holds that thread
 * until it answers, but never the caller.
 */
class DocumentReader(private val timeout: Duration, private val open: (Uri) -> InputStream?) {
    constructor(open: (Uri) -> InputStream?) : this(TIMEOUT, open)

    constructor(resolver: ContentResolver) : this({ uri -> resolver.openInputStream(uri) })

    sealed interface Read {
        /** At most the limit plus one byte. */
        class Bytes(val bytes: ByteArray) : Read {
            override fun toString(): String = "Bytes(${bytes.size})"
        }

        /** Not readable: no provider, no permission, a failed read, or no answer within the timeout. */
        data object Unreadable : Read

        /** The app locked while the document was read: what was read is zeroed and dropped. */
        data object Locked : Read
    }

    /**
     * Waits until [unlocked] is true, calls [reading] (the caller shows that a read runs), reads, and hands the bytes over
     * if [unlocked] is still true then. [unlocked] must give its current value first, as a state flow does.
     */
    suspend fun read(uri: Uri, limit: Int, unlocked: Flow<Boolean>, reading: () -> Unit = {}): Read {
        unlocked.first { it }
        reading()
        val read = withTimeoutOrNull(timeout) { readApart(uri, limit) } ?: return Read.Unreadable
        if (read is Read.Bytes && !unlocked.first()) {
            read.bytes.fill(0)
            return Read.Locked
        }
        return read
    }

    /** One read on an IO thread that the caller does not wait for when it gives up. */
    private suspend fun readApart(uri: Uri, limit: Int): Read {
        val transfer = Transfer()
        val done = CompletableDeferred<Read>()
        Dispatchers.IO.asExecutor().execute {
            try {
                done.complete(transfer.run(uri, limit))
            } catch (failure: RuntimeException) {
                // A provider's own failure reaches the caller, as it did when the read ran in its coroutine.
                done.completeExceptionally(failure)
            }
        }
        try {
            return done.await()
        } catch (cancelled: CancellationException) {
            // Given up (the timeout, or a caller that is gone): end a blocked read, and zero what it delivers.
            transfer.abandon()
            throw cancelled
        }
    }

    /** The state of one read, shared between the reading thread and the caller that may give it up. */
    private inner class Transfer {
        private var stream: InputStream? = null
        private var bytes: ByteArray? = null
        private var abandoned = false

        fun run(uri: Uri, limit: Int): Read = try {
            val opened = open(uri)
            val keep = synchronized(this) {
                stream = opened
                !abandoned
            }
            when {
                opened == null -> Read.Unreadable
                !keep -> Read.Unreadable.also { opened.close() }
                else -> opened.use { it.readAtMost(limit + 1) }.let { read ->
                    synchronized(this) {
                        if (abandoned) {
                            read.fill(0)
                            Read.Unreadable
                        } else {
                            bytes = read
                            Read.Bytes(read)
                        }
                    }
                }
            }
        } catch (_: SecurityException) {
            Read.Unreadable
        } catch (_: IOException) {
            Read.Unreadable
        }

        fun abandon() {
            val current = synchronized(this) {
                abandoned = true
                bytes?.fill(0)
                stream
            }
            try {
                current?.close()
            } catch (_: IOException) {
                // Closing is only to end a blocked read.
            }
        }
    }

    /** Reads up to [limit] bytes; every buffer it grows out of is zeroed, so only the returned array holds the text. */
    private fun InputStream.readAtMost(limit: Int): ByteArray {
        var held = ByteArray(minOf(limit, BUFFER))
        var size = 0
        while (size < limit) {
            if (size == held.size) {
                val larger = held.copyOf(minOf(limit, held.size * 2))
                held.fill(0)
                held = larger
            }
            val read = read(held, size, held.size - size)
            if (read < 0) break
            size += read
        }
        if (size == held.size) return held
        return held.copyOf(size).also { held.fill(0) }
    }

    companion object {
        private const val BUFFER = 8 * 1024

        /** A provider that has not delivered the document by then is treated as unreadable. */
        val TIMEOUT = 30.seconds

        /** [bytes] as strict UTF-8, or null for a malformed byte: binary data is no text. */
        fun strictUtf8(bytes: ByteArray): String? = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }
}
