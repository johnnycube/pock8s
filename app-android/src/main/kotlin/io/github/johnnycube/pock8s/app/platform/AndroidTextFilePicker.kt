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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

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
class AndroidTextFilePicker(private val reader: DocumentReader, private val unlocked: Flow<Boolean>) : TextFilePicker {
    private var openDocument: ActivityResultLauncher<Array<String>>? = null
    private var pending: CompletableDeferred<Uri?>? = null

    /** Call from the activity's `onCreate`, before it is started. */
    fun attach(activity: ComponentActivity) {
        openDocument = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pending?.complete(uri) }
    }

    override suspend fun pick(): FilePick {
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
        return read(picked)
    }

    /** Reads the document at [uri] once the app is unlocked, and hands it over only if the app is still unlocked then. */
    internal suspend fun read(uri: Uri): FilePick =
        when (val read = reader.read(uri, TextIntake.MAX_BYTES + TextIntake.BOM_BYTES, unlocked)) {
            DocumentReader.Read.Unreadable -> FilePick.Failed(FilePickFailure.UNREADABLE)
            // Read across a lock: zeroed by the reader, and nothing is said to the locked app.
            DocumentReader.Read.Locked -> FilePick.Cancelled
            is DocumentReader.Read.Bytes -> when (val check = TextIntake.check(read.bytes)) {
                is TextCheck.Accepted -> FilePick.Picked(check.text)
                is TextCheck.Refused -> FilePick.Refused(check.reason)
            }.also { read.bytes.fill(0) }
        }
}

/** Gives every screen below [content] the app's [picker] (M4-8): the root provides it, as it does the keyboard privacy. */
@Composable
fun ProvideTextFilePicker(picker: TextFilePicker, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTextFilePicker provides picker, content = content)
}
