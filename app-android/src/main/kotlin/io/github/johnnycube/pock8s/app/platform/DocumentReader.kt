package io.github.johnnycube.pock8s.app.platform

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The one read of a document the user picked with the system's document picker, for the kubeconfig import and the
 * manifest's Open file (M4-8 A4a): opened read-only through [open] (the content resolver), read once into memory up to
 * one byte past the caller's limit, so the caller can tell a file at the limit from a longer one, and closed. No copy in
 * app storage or a cache file, no persisted URI permission, no log line.
 *
 * [gate] runs before the document is opened: the manifest's picker waits there for the app to be unlocked, so nothing
 * of a file is in memory while the app is locked, and a caller that is gone by then (its coroutine cancelled) reads
 * nothing. The kubeconfig import passes none and reads at once, as before; the step that changes it (S5b) passes the
 * same gate here.
 */
class DocumentReader(private val open: (Uri) -> InputStream?) {
    constructor(resolver: ContentResolver) : this({ uri -> resolver.openInputStream(uri) })

    sealed interface Read {
        /** At most the limit plus one byte. */
        class Bytes(val bytes: ByteArray) : Read {
            override fun toString(): String = "Bytes(${bytes.size})"
        }

        data object Unreadable : Read
    }

    suspend fun read(uri: Uri, limit: Int, gate: suspend () -> Unit = {}): Read {
        gate()
        return withContext(Dispatchers.IO) {
            try {
                val stream = open(uri) ?: return@withContext Read.Unreadable
                Read.Bytes(stream.use { it.readAtMost(limit + 1) })
            } catch (_: SecurityException) {
                Read.Unreadable
            } catch (_: IOException) {
                Read.Unreadable
            }
        }
    }

    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER)
        while (out.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        private const val BUFFER = 8 * 1024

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
