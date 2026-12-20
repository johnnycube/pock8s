package io.github.johnnycube.pock8s.app.clusters

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.lock.LockState
import io.github.johnnycube.pock8s.app.platform.DocumentReader
import io.github.johnnycube.pock8s.feature.clusters.PickFailure
import io.github.johnnycube.pock8s.feature.clusters.PickResult
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The file picker is another app: while it is in front, pock8s is in the background and may lock, with the lock time
 * "Immediately" 700 ms after it came to the front. Only the picked document's address waits across the lock; the
 * document is opened after the unlock, once, through the shared [DocumentReader], as the manifest's Open file does
 * (`TextFilePickerTest`). Nothing of it is read while the app is locked, nothing when the caller is gone, and nothing
 * after the process died.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class FilePickTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
    private val lock = MutableStateFlow<LockState>(LockState.Unlocked)
    private val file: Uri = Uri.parse("content://documents/kubeconfig")
    private val text = "apiVersion: v1\nkind: Config\n"
    private var opens = 0

    /** What the provider does while it opens the document: the test can lock the app there. */
    private var whileOpening: () -> Unit = {}

    /** The arrays each opened stream was given to fill, so a test sees that the very bytes read are zero afterwards. */
    private val given = mutableListOf<MutableList<ByteArray>>()

    /** What escaped a read into the reader's scope; on a phone that ends the app. */
    private val uncaught = mutableListOf<Throwable>()
    private val reader = DocumentReader(
        context = Dispatchers.IO + CoroutineExceptionHandler { _, failure -> synchronized(uncaught) { uncaught += failure } },
    ) { _: Uri ->
        opens++
        whileOpening()
        val arrays = mutableListOf<ByteArray>().also { synchronized(given) { given += it } }
        object : ByteArrayInputStream(text.encodeToByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                synchronized(arrays) { if (arrays.none { it === b }) arrays += b }
                return super.read(b, off, len)
            }
        } as InputStream
    }
    private val pickers = AndroidKubeconfigPickers(application, lock, reader).also { it.attach(controller.get()) }
    private val scope = CoroutineScope(Dispatchers.Main)

    init {
        controller.start().resume()
    }

    @After
    fun stop() = scope.cancel()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** The read hops to the IO dispatcher and back to the main thread: run the main looper until [done] or a bound. */
    private fun idleUntil(done: () -> Boolean) {
        repeat(500) {
            idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun pick(): Deferred<PickResult> = scope.async { pickers.pickFile() }.also { idle() }

    private fun answer(uri: Uri?) {
        val started = assertNotNull(shadowOf(controller.get()).nextStartedActivityForResult, "no picker")
        shadowOf(controller.get()).receiveResult(started.intent, Activity.RESULT_OK, uri?.let { Intent().setData(it) })
        idle()
    }

    @Test
    fun `a file picked while unlocked is read once and handed over`() {
        val result = pick()
        answer(file)
        idleUntil { result.isCompleted }
        assertEquals(text, assertIs<PickResult.Picked>(result.getCompleted()).content.reveal())
        assertEquals(1, opens)
    }

    /** "Immediately": the app locked behind the picker. The file waits, unread, and is read after the unlock. */
    @Test
    fun `a file picked across a lock is read only after the unlock`() {
        val result = pick()
        lock.value = LockState.Locked()
        answer(file)
        Thread.sleep(200)
        idle()
        assertEquals(0, opens, "the file was opened behind the lock screen")
        assertFalse(result.isCompleted)

        lock.value = LockState.Unlocking
        idle()
        // Long enough for a read the gate let through to reach the provider on the IO dispatcher.
        Thread.sleep(200)
        idle()
        assertEquals(0, opens, "the prompt is not the unlock")
        assertFalse(result.isCompleted)

        lock.value = LockState.Unlocked
        idleUntil { result.isCompleted }
        assertEquals(text, assertIs<PickResult.Picked>(result.getCompleted()).content.reveal())
        assertEquals(1, opens)
    }

    /**
     * The gate passed, then the app locked while the provider was still delivering (the breach the reviews planted: a
     * read that finished behind the lock was handed over). Nothing reaches the locked app, what was read is zero, and the
     * import is told that a lock cut the read off, which it says after the unlock.
     */
    @Test
    fun `a file whose read ends after a lock is not handed over, and its bytes are zeroed`() {
        whileOpening = { lock.value = LockState.Locked() }
        val result = pick()
        answer(file)
        idleUntil { result.isCompleted }
        assertEquals(PickResult.Failed(PickFailure.INTERRUPTED), result.getCompleted())
        assertEquals(1, opens)
        // The lock may win before the provider's thread is done: the read is abandoned, and zeroes what it finishes.
        val arrays = synchronized(given) { given.single() }
        idleUntil { synchronized(arrays) { arrays.all { array -> array.all { it == 0.toByte() } } } }
        synchronized(arrays) { arrays.toList() }.forEach { array ->
            assertTrue(array.all { it == 0.toByte() }, "the read kept the kubeconfig behind the lock")
        }
    }

    /** A provider that throws across Binder is a file that cannot be read, not a crash of the app: nothing escapes. */
    @Test
    fun `a provider that throws gives an unreadable file`() {
        whileOpening = { throw IllegalStateException() }
        val result = pick()
        answer(file)
        idleUntil { result.isCompleted }
        assertEquals(PickResult.Failed(PickFailure.UNREADABLE), result.getCompleted())
        runBlocking { withTimeout(10_000) { reader.settle() } }
        assertEquals(emptyList(), synchronized(uncaught) { uncaught.toList() }, "escaped the read")
    }

    /** "Reading" shows from the moment the document is opened, after the unlock, not while the app is locked. */
    @Test
    fun `the read is announced after the unlock`() {
        var announced = 0
        val result = scope.async { pickers.pickFile(reading = { announced++ }) }.also { idle() }
        lock.value = LockState.Locked()
        answer(file)
        Thread.sleep(100)
        idle()
        assertEquals(0, announced)
        lock.value = LockState.Unlocked
        idleUntil { result.isCompleted }
        assertEquals(1, announced)
        assertIs<PickResult.Picked>(result.getCompleted())
    }

    /** The route left while the app was locked: its ViewModel's coroutine is cancelled, and nothing is read. */
    @Test
    fun `with the caller gone nothing is read`() {
        val result = pick()
        lock.value = LockState.Locked()
        answer(file)
        result.cancel()
        idle()
        lock.value = LockState.Unlocked
        idle()
        Thread.sleep(200)
        idle()
        assertEquals(0, opens)
    }

    @Test
    fun `a cancelled pick reads nothing`() {
        val result = pick()
        answer(null)
        assertEquals(PickResult.Cancelled, result.getCompleted())
        assertEquals(0, opens)
    }

    /**
     * Process death with the picker open: Android hands the pick to a new process, whose new pickers wait for nothing.
     * The result is dropped unread, also after the unlock; only the activity's request codes were in its saved state.
     */
    @Test
    fun `a pick that comes back to a new process reads nothing`() {
        pick()
        val started = assertNotNull(shadowOf(controller.get()).nextStartedActivityForResult)
        val saved = Bundle()
        controller.saveInstanceState(saved)

        val restored = Robolectric.buildActivity(ComponentActivity::class.java).create(saved)
        val freshLock = MutableStateFlow<LockState>(LockState.Locked())
        val fresh = AndroidKubeconfigPickers(application, freshLock, reader)
        fresh.attach(restored.get())
        restored.start().resume()
        restored.get().activityResultRegistry.dispatchResult(started.requestCode, Activity.RESULT_OK, Intent().setData(file))
        idle()
        freshLock.value = LockState.Unlocked
        idle()
        Thread.sleep(200)
        idle()
        assertEquals(0, opens)
    }
}
