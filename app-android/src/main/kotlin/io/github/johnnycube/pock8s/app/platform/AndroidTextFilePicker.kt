package io.github.johnnycube.pock8s.app.platform

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.johnnycube.pock8s.ui.input.FilePick
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.LocalTextFilePicker
import io.github.johnnycube.pock8s.ui.input.TextCheck
import io.github.johnnycube.pock8s.ui.input.TextFilePicker
import io.github.johnnycube.pock8s.ui.input.TextIntake
import io.github.johnnycube.pock8s.ui.input.TextRefusal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.nio.CharBuffer

/**
 * The manifest's Open file (M4-8 A4a): the system document picker for one file, read once through the shared
 * [DocumentReader] and checked by [TextIntake].
 *
 * The picker is another app, and with the lock timeout "Immediately" pock8s locks 700 ms after it leaves the front, so
 * a pick often returns to a locked app. Only the picked document's address is kept across the
 * lock: the document is opened once [unlocked] says so, and its text handed over only if the app is still unlocked when
 * the read ends. A caller that is gone by then (the screen left, its coroutine cancelled) reads nothing. [unlocked]
 * gives its current value first (the app lock's state, mapped).
 *
 * App-scoped like the kubeconfig pickers: [attach] registers the result launcher in every new activity, so a result
 * that arrives after a rotation reaches the same waiting coroutine. No persisted URI permission is taken, nothing is
 * copied, nothing is logged.
 */
class AndroidTextFilePicker(internal val reader: DocumentReader, private val unlocked: Flow<Boolean>) : TextFilePicker {
    private var openDocument: ActivityResultLauncher<Array<String>>? = null
    private var pending: CompletableDeferred<Uri?>? = null

    /** Call from the activity's `onCreate`, before it is started. */
    fun attach(activity: ComponentActivity) {
        openDocument = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pending?.complete(uri) }
    }

    override suspend fun pick(reading: () -> Unit): FilePick {
        val uri = withContext(Dispatchers.Main) {
            val launcher = openDocument ?: return@withContext null to FilePick.Failed(FilePickFailure.UNAVAILABLE)
            val result = CompletableDeferred<Uri?>()
            pending?.cancel()
            pending = result
            try {
                // YAML has no type every provider knows; JSON and text files are manifests too.
                launcher.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
                pending = null
                return@withContext null to FilePick.Failed(FilePickFailure.UNAVAILABLE)
            }
            // Delivered: the next pick starts clean, and a late result has nothing to complete.
            try {
                result.await() to FilePick.Cancelled
            } finally {
                if (pending === result) pending = null
            }
        }
        val picked = uri.first ?: return uri.second
        return read(picked, reading)
    }

    /**
     * Reads the document at [uri] once the app is unlocked, and hands it over only if the app is still unlocked then;
     * [reading] runs when the read begins.
     */
    internal suspend fun read(uri: Uri, reading: () -> Unit = {}): FilePick =
        when (val read = reader.read(uri, TextIntake.MAX_BYTES + TextIntake.BOM_BYTES, unlocked, reading)) {
            DocumentReader.Read.Unreadable -> FilePick.Failed(FilePickFailure.UNREADABLE)
            DocumentReader.Read.TimedOut -> FilePick.Failed(FilePickFailure.TIMED_OUT)
            DocumentReader.Read.Busy -> FilePick.Failed(FilePickFailure.BUSY)
            // Read across a lock: zeroed by the reader. The screen says so after the unlock, never what was read.
            DocumentReader.Read.Locked -> FilePick.Failed(FilePickFailure.INTERRUPTED)
            is DocumentReader.Read.Bytes -> manifestFromBytes(read.bytes)
        }
}

/**
 * A picked manifest's bytes: bounded before they are decoded, decoded as strict UTF-8, then [TextIntake.check]ed as
 * text, as `TextIntake.check(bytes)` does, but through [DocumentReader.strictUtf8], whose characters are zeroed (the
 * common decoder's are not). It takes the bytes over and zeroes them whatever it gives; [chars] is a parameter for the
 * tests, which hold the very buffer. The String handed to the editor cannot be zeroed.
 */
internal fun manifestFromBytes(bytes: ByteArray, chars: CharBuffer? = null): FilePick {
    try {
        if (bytes.size > TextIntake.MAX_BYTES + TextIntake.BOM_BYTES) return FilePick.Refused(TextRefusal.TOO_LARGE)
        val text =
            DocumentReader.strictUtf8(bytes, chars ?: CharBuffer.allocate(bytes.size)) ?: return FilePick.Refused(TextRefusal.NOT_UTF8)
        return when (val check = TextIntake.check(text)) {
            is TextCheck.Accepted -> FilePick.Picked(check.text)
            is TextCheck.Refused -> FilePick.Refused(check.reason)
        }
    } finally {
        bytes.fill(0)
    }
}

/** Gives every screen below [content] the app's [picker] (M4-8): the root provides it, as it does the keyboard privacy. */
@Composable
fun ProvideTextFilePicker(picker: TextFilePicker, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTextFilePicker provides picker, content = content)
}
