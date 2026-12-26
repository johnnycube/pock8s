package io.github.johnnycube.pock8s.app.settings

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.feature.settings.SaveResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The action log's export on Android and the lock: a place picked while the app is locked is opened, and the CSV made,
 * only after the unlock, and not at all when the caller is gone by then.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class ActionLogFilesTest {
    @get:Rule
    val outside = TemporaryFolder()

    private val resolver = ApplicationProvider.getApplicationContext<Application>().contentResolver
    private val uri: Uri = Uri.parse("content://documents/pock8s-actions.csv")
    private val unlocked = MutableStateFlow(false)
    private val opens = AtomicInteger()
    private val made = AtomicInteger()
    private val written = ByteArrayOutputStream()

    /** The export with a provider that hands out [stream] and counts the opens. */
    private fun files(stream: () -> OutputStream? = { written }): AndroidActionLogFiles {
        shadowOf(resolver).registerOutputStreamSupplier(uri) {
            opens.incrementAndGet()
            stream()
        }
        return AndroidActionLogFiles(resolver, unlocked)
    }

    private fun csv(): String {
        made.incrementAndGet()
        return CSV
    }

    /** In real time: the write waits on the lock in the caller's coroutine and opens the stream on the IO dispatcher. */
    @Test
    fun aPlacePickedWhileLockedIsWrittenOnlyAfterTheUnlock() = runBlocking {
        val files = files()
        val write = async(Dispatchers.Default) { files.write(uri, ::csv) }
        delay(300)
        assertEquals(0, made.get(), "the log is not read while the app is locked")
        assertEquals(0, opens.get(), "the document is not opened while the app is locked")
        assertFalse(write.isCompleted)

        unlocked.value = true

        assertEquals(SaveResult.SAVED, withTimeout(10_000) { write.await() })
        assertEquals(1, made.get())
        assertEquals(CSV, written.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun withTheCallerGoneNothingIsWritten() = runBlocking {
        val files = files()
        val write = async(Dispatchers.Default) { files.write(uri, ::csv) }
        delay(300)
        write.cancelAndJoin()

        unlocked.value = true
        delay(300)

        assertEquals(0, made.get())
        assertEquals(0, opens.get())
    }

    /** A provider that is slow to open the document, and a lock meanwhile: the log waits for the next unlock. */
    @Test
    fun aLockWhileTheDocumentOpensHoldsTheLogBack() = runBlocking {
        unlocked.value = true
        val files = files { written.also { unlocked.value = false } }
        val write = async(Dispatchers.Default) { files.write(uri, ::csv) }
        withTimeout(10_000) { unlocked.first { !it } }
        assertEquals(1, opens.get())
        delay(300)
        assertEquals(0, made.get(), "the log is not read while the app is locked")

        unlocked.value = true

        assertEquals(SaveResult.SAVED, withTimeout(10_000) { write.await() })
        assertEquals(CSV, written.toString(Charsets.UTF_8.name()))
    }

    /** The app locked while the log was read: that text is dropped and made again after the unlock. */
    @Test
    fun aLogReadAcrossALockIsDroppedAndReadAgain() = runBlocking {
        unlocked.value = true
        val files = files()
        val write = async(Dispatchers.Default) {
            files.write(uri) {
                val first = made.get() == 0
                csv().also { if (first) unlocked.value = false }
            }
        }
        withTimeout(10_000) { unlocked.first { !it } }
        assertEquals(1, made.get())
        delay(300)
        assertEquals(0, written.size(), "nothing written while the app is locked")
        assertFalse(write.isCompleted)

        unlocked.value = true

        assertEquals(SaveResult.SAVED, withTimeout(10_000) { write.await() })
        assertEquals(2, made.get())
        assertEquals(CSV, written.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun aPlaceThatCannotBeWrittenFails() = runBlocking {
        unlocked.value = true
        listOf<() -> OutputStream?>({ null }, { throw IOException() }, { throw SecurityException() }).forEach { stream ->
            assertEquals(SaveResult.FAILED, files(stream).write(uri, ::csv))
        }
        assertEquals(3, opens.get())
        assertEquals(0, made.get())
    }

    /** Through the real content resolver: a longer file is replaced whole, and no permission is persisted. */
    @Test
    fun anExistingLongerFileIsReplaced() = runBlocking {
        val file = File(outside.root, "log.csv").apply { writeText("old row\r\n".repeat(100)) }
        assertEquals(SaveResult.SAVED, AndroidActionLogFiles(resolver, flowOf(true)).write(Uri.fromFile(file), ::csv))
        assertEquals(CSV, file.readText())
        assertTrue(resolver.persistedUriPermissions.isEmpty(), "no persisted permission")
    }

    private companion object {
        const val CSV = "\"time\",\"attempt\"\r\n"
    }
}
