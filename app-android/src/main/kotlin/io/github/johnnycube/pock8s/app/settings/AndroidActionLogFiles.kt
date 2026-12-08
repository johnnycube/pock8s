package io.github.johnnycube.pock8s.app.settings

import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import io.github.johnnycube.pock8s.feature.settings.ActionLogFiles
import io.github.johnnycube.pock8s.feature.settings.SaveResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The export of the action log through the system's "create document" dialog. The user picks the place; the app writes
 * the CSV there once, through the content resolver, and takes no persisted permission, so it cannot reach the file
 * again. Nothing is written to the app's own storage or cache on the way.
 *
 * App-scoped like the kubeconfig picker: [attach] registers the launcher in every new activity, so a result that
 * arrives after a rotation reaches the waiting coroutine.
 */
class AndroidActionLogFiles(private val application: Application) : ActionLogFiles {
    private var createDocument: ActivityResultLauncher<String>? = null
    private var pending: CompletableDeferred<Uri?>? = null

    /** Call from the activity's `onCreate`, before it is started. */
    fun attach(activity: ComponentActivity) {
        createDocument = activity.registerForActivityResult(ActivityResultContracts.CreateDocument(MIME_TYPE)) { uri ->
            pending?.complete(uri)
        }
    }

    override suspend fun save(suggestedName: String, csv: String): SaveResult = withContext(Dispatchers.Main) {
        val launcher = createDocument ?: return@withContext SaveResult.FAILED
        val result = CompletableDeferred<Uri?>()
        pending?.cancel()
        pending = result
        try {
            launcher.launch(suggestedName)
        } catch (_: ActivityNotFoundException) {
            return@withContext SaveResult.FAILED
        }
        val uri = result.await() ?: return@withContext SaveResult.CANCELLED
        write(uri, csv)
    }

    private suspend fun write(uri: Uri, csv: String): SaveResult = withContext(Dispatchers.IO) {
        try {
            // "wt": truncate, so choosing an existing, longer file leaves no old rows behind.
            val stream = application.contentResolver.openOutputStream(uri, "wt") ?: return@withContext SaveResult.FAILED
            stream.use { it.write(csv.encodeToByteArray()) }
            SaveResult.SAVED
        } catch (_: SecurityException) {
            SaveResult.FAILED
        } catch (_: IOException) {
            SaveResult.FAILED
        }
    }

    private companion object {
        const val MIME_TYPE = "text/csv"
    }
}
