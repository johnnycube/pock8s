package io.github.johnnycube.pock8s.app.clusters

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import io.github.johnnycube.pock8s.app.platform.DocumentReader
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigLimits
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigPickers
import io.github.johnnycube.pock8s.feature.clusters.PickFailure
import io.github.johnnycube.pock8s.feature.clusters.PickResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The platform sources of the add flow: the system document picker and the QR scanner.
 *
 * App-scoped, because the ViewModel that waits for a result outlives the activity: [attach] registers the result
 * launchers in every new [MainActivity][io.github.johnnycube.pock8s.app.MainActivity], so a result that arrives after a
 * rotation reaches the same waiting coroutine.
 *
 * The file is opened read-only through the content resolver, read once into memory up to the size limit and never
 * copied: no persisted URI permission, no cache file ([DocumentReader], shared with the manifest's Open file). The
 * scanned text goes from [QrScanActivity] straight to this object in memory, never through an intent extra. Neither is
 * logged.
 */
class AndroidKubeconfigPickers(private val application: Application) : KubeconfigPickers {
    private val reader = DocumentReader(application.contentResolver)
    private var openDocument: ActivityResultLauncher<Array<String>>? = null
    private var scanQr: ActivityResultLauncher<Intent>? = null
    private var pendingFile: CompletableDeferred<Uri?>? = null
    private var pendingScan: CompletableDeferred<Int>? = null
    private var scanned: String? = null

    /** Call from the activity's `onCreate`, before it is started. */
    fun attach(activity: ComponentActivity) {
        openDocument = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pendingFile?.complete(uri) }
        scanQr = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            pendingScan?.complete(result.resultCode)
        }
    }

    override suspend fun pickFile(): PickResult = withContext(Dispatchers.Main) {
        val launcher = openDocument ?: return@withContext PickResult.Failed(PickFailure.UNAVAILABLE)
        val result = CompletableDeferred<Uri?>()
        pendingFile?.cancel()
        pendingFile = result
        try {
            // Kubeconfigs have no registered type and usually no extension.
            launcher.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            return@withContext PickResult.Failed(PickFailure.UNAVAILABLE)
        }
        val uri = result.await() ?: return@withContext PickResult.Cancelled
        read(uri)
    }

    override suspend fun scanQr(): PickResult = withContext(Dispatchers.Main) {
        val launcher = scanQr ?: return@withContext PickResult.Failed(PickFailure.UNAVAILABLE)
        val result = CompletableDeferred<Int>()
        pendingScan?.cancel()
        pendingScan = result
        scanned = null
        launcher.launch(Intent(application, QrScanActivity::class.java))
        val code = result.await()
        val text = scanned
        scanned = null
        when {
            code == Activity.RESULT_OK && text != null -> kubeconfigFromText(text)
            code == QrScanActivity.RESULT_CAMERA_DENIED -> PickResult.Failed(PickFailure.CAMERA_DENIED)
            code == QrScanActivity.RESULT_NO_CAMERA -> PickResult.Failed(PickFailure.CAMERA_UNAVAILABLE)
            else -> PickResult.Cancelled
        }
    }

    /** Called by [QrScanActivity] on the main thread with the first QR code it decoded. */
    internal fun deliverScan(text: String) {
        scanned = text
    }

    /** The shared read of a picked document, at once: the import's lock rule is a later step's (S5b). */
    private suspend fun read(uri: Uri): PickResult = when (val read = reader.read(uri, MAX_BYTES)) {
        DocumentReader.Read.Unreadable -> PickResult.Failed(PickFailure.UNREADABLE)
        is DocumentReader.Read.Bytes -> kubeconfigFromBytes(read.bytes)
    }
}

/** A kubeconfig is ASCII in practice; four bytes per character is the most UTF-8 can need. */
internal const val MAX_BYTES = KubeconfigLimits.MAX_CHARS * 4

/** The bytes of a picked file: at most [MAX_BYTES], strict UTF-8, then the text rules. */
internal fun kubeconfigFromBytes(bytes: ByteArray): PickResult {
    if (bytes.size > MAX_BYTES) return PickResult.Failed(PickFailure.TOO_LARGE)
    // Malformed UTF-8 is binary data, not a kubeconfig.
    val text = DocumentReader.strictUtf8(bytes) ?: return PickResult.Failed(PickFailure.NOT_TEXT)
    return kubeconfigFromText(text)
}

/** Scanned or decoded text, held to the same limits as pasted text. */
internal fun kubeconfigFromText(text: String): PickResult = when {
    text.length > KubeconfigLimits.MAX_CHARS -> PickResult.Failed(PickFailure.TOO_LARGE)
    !KubeconfigLimits.isText(text) -> PickResult.Failed(PickFailure.NOT_TEXT)
    else -> PickResult.Picked(SecretValue(text))
}
