package io.github.johnnycube.pock8s.app.settings

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import io.github.johnnycube.pock8s.feature.settings.ActionLogFiles
import io.github.johnnycube.pock8s.feature.settings.SaveResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The export of the action log through the system's "create document" dialog. The user picks the place; the app writes
 * the CSV there once, through the content resolver, and takes no persisted permission, so it cannot reach the file
 * again. Nothing is written to the app's own storage or cache on the way.
 *
 * The dialog is another app, and with the lock timeout "Immediately" pock8s locks 700 ms after it leaves the front, so
 * a pick often returns to a locked app. Only the picked document's address is kept across the lock: the document is
 * opened and the CSV made once [unlocked] says so. A caller that is gone by then (its coroutine cancelled) writes
 * nothing. [unlocked] gives its current value first (the app lock's state, mapped).
 *
 * App-scoped like the kubeconfig picker: [attach] registers the launcher in every new activity, so a result that
 * arrives after a rotation reaches the waiting coroutine.
 */
class AndroidActionLogFiles(private val resolver: ContentResolver, private val unlocked: Flow<Boolean>) : ActionLogFiles {
    private var createDocument: ActivityResultLauncher<String>? = null
    private var pending: CompletableDeferred<Uri?>? = null

    /** Call from the activity's `onCreate`, before it is started. */
    fun attach(activity: ComponentActivity) {
        createDocument = activity.registerForActivityResult(ActivityResultContracts.CreateDocument(MIME_TYPE)) { uri ->
            pending?.complete(uri)
        }
    }

    override suspend fun save(suggestedName: String, csv: suspend () -> String): SaveResult = withContext(Dispatchers.Main) {
        val launcher = createDocument ?: return@withContext SaveResult.FAILED
        val result = CompletableDeferred<Uri?>()
        pending?.cancel()
        pending = result
        // Delivered or given up: a late result has nothing to complete.
        val uri = try {
            launcher.launch(suggestedName)
            result.await()
        } catch (_: ActivityNotFoundException) {
            return@withContext SaveResult.FAILED
        } finally {
            if (pending === result) pending = null
        }
        if (uri == null) SaveResult.CANCELLED else write(uri, csv)
    }

    /**
     * Opens the document at [uri], makes the [csv] and writes it, each only while the app is unlocked. The document is
     * opened first: its provider may take its time, and the log is not to be held meanwhile.
     *
     * Opening empties a file the user chose to replace. If the app locks before the log is read and the caller is gone by
     * the unlock, or reading the log fails, that file stays empty.
     */
    internal suspend fun write(uri: Uri, csv: suspend () -> String): SaveResult = withContext(Dispatchers.IO) {
        try {
            unlocked.firstOrNull { it } ?: return@withContext SaveResult.FAILED
            // "wt": truncate, so choosing an existing, longer file leaves no old rows behind.
            val stream = resolver.openOutputStream(uri, "wt") ?: return@withContext SaveResult.FAILED
            stream.use {
                val text = whileUnlocked(csv) ?: return@withContext SaveResult.FAILED
                ensureActive()
                it.write(text.encodeToByteArray())
            }
            SaveResult.SAVED
        } catch (_: SecurityException) {
            SaveResult.FAILED
        } catch (_: IOException) {
            SaveResult.FAILED
        }
    }

    /** The [csv], made while the app is unlocked; one that a lock overtook is dropped and made again after the unlock. */
    private suspend fun whileUnlocked(csv: suspend () -> String): String? {
        while (unlocked.firstOrNull { it } != null) {
            val text = csv()
            if (unlocked.first()) return text
        }
        return null
    }

    private companion object {
        const val MIME_TYPE = "text/csv"
    }
}
