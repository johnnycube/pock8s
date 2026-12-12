package io.github.johnnycube.pock8s.app.platform

import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * The shared read of a picked document against a provider that never delivers, and against a lock that comes while it
 * delivers. The provider is another app: neither the import nor the manifest may wait on it without a bound, and the
 * screen that is left must not keep a read running.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class DocumentReaderTest {
    private val uri: Uri = Uri.parse("content://documents/kubeconfig")

    /** A stream whose read blocks until it is closed, as a pipe from a provider that hangs. */
    private class Hanging : InputStream() {
        val closed = CountDownLatch(1)
        val reading = CountDownLatch(1)

        override fun read(): Int {
            reading.countDown()
            closed.await()
            throw IOException("closed")
        }

        override fun close() = closed.countDown()
    }

    @Test
    fun `a provider that never delivers is unreadable after the timeout, and its stream is closed`() = runBlocking {
        val stream = Hanging()
        val reader = DocumentReader(200.milliseconds) { stream }
        val read = withTimeout(10_000) { reader.read(uri, LIMIT, flowOf(true)) }
        assertEquals(DocumentReader.Read.Unreadable, read)
        assertTrue(stream.closed.await(5, TimeUnit.SECONDS), "the blocked read was not ended")
    }

    /** The screen left: its coroutine is cancelled, and the read ends with it, without waiting for the provider. */
    @Test
    fun `a caller that is gone ends the read`() = runBlocking {
        val stream = Hanging()
        val reader = DocumentReader(10.minutes) { stream }
        val read = async(Dispatchers.Default) { reader.read(uri, LIMIT, flowOf(true)) }
        assertTrue(stream.reading.await(5, TimeUnit.SECONDS), "the read did not start")
        withTimeout(10_000) { read.cancelAndJoin() }
        assertTrue(stream.closed.await(5, TimeUnit.SECONDS), "the blocked read was not ended")
    }

    /** The reader tells the caller when it opens the document, after the unlock, so the screen can say that it reads. */
    @Test
    fun `reading is announced after the unlock and before the read`() = runBlocking {
        val unlocked = MutableStateFlow(false)
        val events = mutableListOf<String>()
        val reader = DocumentReader { _ ->
            synchronized(events) { events += "open" }
            ByteArrayInputStream("kind: Config\n".encodeToByteArray())
        }
        val announce = { synchronized(events) { events += "reading" } }
        val read = async(Dispatchers.Default) { reader.read(uri, LIMIT, unlocked, reading = { announce() }) }
        delay(200)
        assertEquals(emptyList<String>(), synchronized(events) { events.toList() })
        unlocked.value = true
        assertIs<DocumentReader.Read.Bytes>(withTimeout(10_000) { read.await() })
        assertEquals(listOf("reading", "open"), events)
    }

    @Test
    fun `a read that ends after a lock hands nothing over`() = runBlocking {
        val unlocked = MutableStateFlow(true)
        val reader = DocumentReader { _ ->
            unlocked.value = false
            ByteArrayInputStream("kind: Config\n".encodeToByteArray())
        }
        assertEquals(DocumentReader.Read.Locked, withTimeout(10_000) { reader.read(uri, LIMIT, unlocked) })
    }

    @Test
    fun `it reads one byte past the limit, across buffers`() = runBlocking {
        val bytes = ByteArray(3 * LIMIT) { (it % 251).toByte() }
        val read = assertIs<DocumentReader.Read.Bytes>(DocumentReader { _ -> ByteArrayInputStream(bytes) }.read(uri, LIMIT, flowOf(true)))
        assertEquals(bytes.copyOf(LIMIT + 1).toList(), read.bytes.toList())
        val shortReader = DocumentReader { _ -> ByteArrayInputStream(bytes, 0, 10) }
        val short = assertIs<DocumentReader.Read.Bytes>(shortReader.read(uri, LIMIT, flowOf(true)))
        assertEquals(bytes.copyOf(10).toList(), short.bytes.toList())
    }

    private companion object {
        /** Larger than one buffer, so the read grows its array. */
        const val LIMIT = 20_000
    }
}
