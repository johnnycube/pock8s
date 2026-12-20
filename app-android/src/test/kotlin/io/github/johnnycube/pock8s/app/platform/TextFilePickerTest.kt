package io.github.johnnycube.pock8s.app.platform

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.clusters.AndroidKubeconfigPickers
import io.github.johnnycube.pock8s.app.lock.LockState
import io.github.johnnycube.pock8s.feature.clusters.PickFailure
import io.github.johnnycube.pock8s.feature.clusters.PickResult
import io.github.johnnycube.pock8s.ui.input.FilePick
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.TextIntake
import io.github.johnnycube.pock8s.ui.input.TextRefusal
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.CharBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * The manifest's Open file on Android (M4-8 A4a): the bounds and rules of [TextIntake] on a picked document's bytes, the
 * read through the shared [DocumentReader] with no copy and no persisted permission, and the lock: a document picked
 * while the app is locked is opened only after the unlock, and not at all when the screen is gone by then; one whose
 * read ends after a lock is dropped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class TextFilePickerTest {
    @get:Rule
    val outside = TemporaryFolder()

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val uri: Uri = Uri.parse("content://documents/manifest.yaml")

    /** Opens [bytes] for any address and counts the opens and the bytes read. */
    private class Documents(var bytes: ByteArray) {
        var opens = 0
        var read = 0L

        fun open(@Suppress("UNUSED_PARAMETER") uri: Uri): InputStream {
            opens++
            return object : FilterInputStream(ByteArrayInputStream(bytes)) {
                override fun read(): Int = super.read().also { if (it >= 0) read++ }

                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) read += it }

                override fun skip(n: Long): Long = super.skip(n).also { read += it }
            }
        }
    }

    private fun picker(documents: Documents, unlocked: Boolean = true) =
        AndroidTextFilePicker(DocumentReader(open = documents::open), flowOf(unlocked))

    private fun pick(bytes: ByteArray): FilePick = runBlocking { picker(Documents(bytes)).read(uri) }

    @Test
    fun theLimitIsTheGatewaysAndTheByteOrderMarkIsDropped() {
        val text = "a".repeat(TextIntake.MAX_BYTES)
        assertEquals(text, assertIs<FilePick.Picked>(pick(text.encodeToByteArray())).text.value)
        assertEquals(FilePick.Refused(TextRefusal.TOO_LARGE), pick((text + "a").encodeToByteArray()))
        val marked = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.encodeToByteArray()
        assertEquals(text, assertIs<FilePick.Picked>(pick(marked)).text.value)
        // Far past the bound: read up to one byte past it, never the whole file.
        val documents = Documents(ByteArray(8 * TextIntake.MAX_BYTES) { 'a'.code.toByte() })
        assertEquals(FilePick.Refused(TextRefusal.TOO_LARGE), runBlocking { picker(documents).read(uri) })
        assertEquals(TextIntake.MAX_BYTES + TextIntake.BOM_BYTES + 1L, documents.read, "one byte past the bound, no more")
    }

    @Test
    fun strictUtf8AndNoControlCharacters() {
        assertEquals(FilePick.Refused(TextRefusal.NOT_UTF8), pick(byteArrayOf(0x61, 0xC3.toByte(), 0x28)))
        assertEquals(FilePick.Refused(TextRefusal.NOT_UTF8), pick(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0xFF.toByte())))
        assertEquals(FilePick.Refused(TextRefusal.CONTROL_CHARACTER), pick("kind: ConfigMap\u0000\n".encodeToByteArray()))
        val text = "apiVersion: v1\r\nkind: ConfigMap\n\tdata: {}\n# Grüße\n"
        val picked = assertIs<FilePick.Picked>(pick(text.encodeToByteArray()))
        assertEquals(text, picked.text.value)
        assertFalse("ConfigMap" in picked.toString(), "never printed")
    }

    @Test
    fun anUnreadableDocumentFailsWithoutAText() {
        val reader = DocumentReader { null }
        assertEquals(
            FilePick.Failed(FilePickFailure.UNREADABLE),
            runBlocking { AndroidTextFilePicker(reader, flowOf(true)).read(uri) },
        )
    }

    /**
     * A provider that throws, in opening or in reading, is a file that cannot be read, not a crash: nothing escapes the
     * read into the reader's scope, where on a phone it ends the app (U1 review: without the handler this test passed
     * with the catch removed).
     */
    @Test
    fun aProviderThatThrowsIsUnreadableAndNothingEscapes() = runBlocking {
        val escaped = mutableListOf<Throwable>()
        val watched = Dispatchers.IO + CoroutineExceptionHandler { _, failure -> synchronized(escaped) { escaped += failure } }
        listOf<() -> RuntimeException>({
            SecurityException()
        }, { IllegalStateException() }, { NullPointerException() }).forEach { failure ->
            val opening = DocumentReader(context = watched) { throw failure() }
            val reading = DocumentReader(context = watched) {
                object : InputStream() {
                    override fun read(): Int = throw failure()
                }
            }
            listOf(opening, reading).forEach { reader ->
                assertEquals(
                    FilePick.Failed(FilePickFailure.UNREADABLE),
                    withTimeout(10_000) {
                        AndroidTextFilePicker(reader, flowOf(true)).read(uri)
                    },
                )
                withTimeout(10_000) { reader.settle() }
            }
        }
        assertEquals(emptyList(), synchronized(escaped) { escaped.toList() }, "escaped the read")
    }

    /**
     * The cap of reads at once is the app's: two reads of the import that hang leave the manifest's Open file busy, and
     * the other way round (U1 review: the graph built a reader per picker, four hanging reads in all).
     */
    @Test
    fun theReadsAtOnceAreCountedAcrossBothPickers() = runBlocking {
        val release = CountDownLatch(1)
        val opening = AtomicInteger()
        val reader = DocumentReader(10.minutes) { _ ->
            opening.incrementAndGet()
            release.await()
            null
        }
        val manifest = AndroidTextFilePicker(reader, flowOf(true))
        val kubeconfig = AndroidKubeconfigPickers(application, MutableStateFlow<LockState>(LockState.Unlocked), reader)
        try {
            val hanging = List(DocumentReader.READS_AT_ONCE) { async(Dispatchers.Default) { kubeconfig.read(uri) } }
            withTimeout(10_000) {
                while (opening.get() < DocumentReader.READS_AT_ONCE) delay(10)
            }
            assertEquals(FilePick.Failed(FilePickFailure.BUSY), withTimeout(10_000) { manifest.read(uri) })
            assertEquals(PickResult.Failed(PickFailure.BUSY), withTimeout(10_000) { kubeconfig.read(uri) })
            hanging.forEach { it.cancelAndJoin() }
        } finally {
            release.countDown()
        }
        withTimeout(10_000) { reader.settle() }
    }

    /** The manifest's Open file gets the reader's own answers: no answer in time, and too many reads that hang. */
    @Test
    fun aProviderThatHangsTimesOutAndTooManyAreBusy() = runBlocking {
        val release = CountDownLatch(1)
        val reader = DocumentReader(100.milliseconds) { _ ->
            release.await()
            null
        }
        val picker = AndroidTextFilePicker(reader, flowOf(true))
        try {
            repeat(DocumentReader.READS_AT_ONCE) {
                assertEquals(FilePick.Failed(FilePickFailure.TIMED_OUT), withTimeout(10_000) { picker.read(uri) })
            }
            assertEquals(FilePick.Failed(FilePickFailure.BUSY), withTimeout(10_000) { picker.read(uri) })
        } finally {
            release.countDown()
        }
    }

    /** Whatever the check gives, the bytes it was handed and the decoder's characters are zeroed. */
    @Test
    fun theBytesAndTheCharactersOfAManifestAreZeroedOnceDecoded() {
        val secret = "kind: Secret\nstringData:\n  password: c2VjcmV0LXZhbHVl\n".encodeToByteArray()
        listOf(
            secret to true,
            secret + byteArrayOf(0xC3.toByte(), 0x28) to false,
            secret + byteArrayOf(0x00) to false,
            ByteArray(TextIntake.MAX_BYTES + TextIntake.BOM_BYTES + 1) { 'a'.code.toByte() } to false,
        ).forEach { (bytes, accepted) ->
            val chars = CharBuffer.allocate(bytes.size)
            assertEquals(accepted, manifestFromBytes(bytes, chars) is FilePick.Picked, "result of ${bytes.size} bytes")
            assertTrue(bytes.all { it == 0.toByte() }, "bytes of ${bytes.size} left after decoding")
            assertTrue(chars.array().all { it == Char(0) }, "the characters of ${bytes.size} bytes kept the text")
        }
    }

    /** Read through the real content resolver: nothing copied into the app's storage, no permission persisted. */
    @Test
    fun noCopyAndNoPersistedPermission() {
        val file = File(outside.root, "manifest.yaml").apply { writeText("apiVersion: v1\nkind: ConfigMap\n") }
        val before = appFiles()
        val reader = DocumentReader(application.contentResolver)
        val picked = runBlocking { AndroidTextFilePicker(reader, flowOf(true)).read(Uri.fromFile(file)) }
        assertEquals("apiVersion: v1\nkind: ConfigMap\n", assertIs<FilePick.Picked>(picked).text.value)
        assertEquals(before, appFiles(), "no copy in the app's storage")
        assertTrue(application.contentResolver.persistedUriPermissions.isEmpty(), "no persisted permission")
    }

    /** In real time: the read waits on the lock in the caller's coroutine and opens the stream on the IO dispatcher. */
    @Test
    fun aDocumentPickedWhileLockedIsOpenedOnlyAfterTheUnlock() = runBlocking {
        val documents = Documents("kind: ConfigMap\n".encodeToByteArray())
        val unlocked = MutableStateFlow(false)
        val picker = AndroidTextFilePicker(DocumentReader(open = documents::open), unlocked)
        val read = async(Dispatchers.Default) { picker.read(uri) }
        delay(300)
        assertEquals(0, documents.opens, "nothing of the file while the app is locked")
        assertFalse(read.isCompleted)

        unlocked.value = true
        val picked = withTimeout(10_000) { read.await() }

        assertEquals(1, documents.opens)
        assertEquals("kind: ConfigMap\n", assertIs<FilePick.Picked>(picked).text.value)
    }

    @Test
    fun withTheScreenGoneNothingIsRead() = runBlocking {
        val documents = Documents("kind: ConfigMap\n".encodeToByteArray())
        val unlocked = MutableStateFlow(false)
        val picker = AndroidTextFilePicker(DocumentReader(open = documents::open), unlocked)
        val read = async(Dispatchers.Default) { picker.read(uri) }
        delay(300)
        read.cancelAndJoin()

        unlocked.value = true
        delay(300)

        assertEquals(0, documents.opens)
    }

    /**
     * The gate passed, then the app locked while the provider delivered: the text is dropped, not handed to the locked
     * app, and the screen is told that a lock cut the read off.
     */
    @Test
    fun aDocumentWhoseReadEndsAfterALockIsNotHandedOver() = runBlocking {
        val unlocked = MutableStateFlow(true)
        val reader = DocumentReader { _ ->
            unlocked.value = false
            ByteArrayInputStream("kind: ConfigMap\n".encodeToByteArray())
        }
        assertEquals(
            FilePick.Failed(FilePickFailure.INTERRUPTED),
            withTimeout(10_000) {
                AndroidTextFilePicker(reader, unlocked).read(uri)
            },
        )
    }

    private fun appFiles(): Set<String> = listOfNotNull(application.filesDir, application.cacheDir, application.noBackupFilesDir)
        .flatMap { dir -> dir.walkTopDown().filter { it.isFile }.map { it.path }.toList() }
        .toSet()
}
