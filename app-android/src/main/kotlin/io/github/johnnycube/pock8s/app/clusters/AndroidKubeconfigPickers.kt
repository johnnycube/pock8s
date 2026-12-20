package io.github.johnnycube.pock8s.app.clusters

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import io.github.johnnycube.pock8s.app.lock.LockState
import io.github.johnnycube.pock8s.app.platform.DocumentReader
import io.github.johnnycube.pock8s.app.platform.openAppSettings
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigLimits
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigPickers
import io.github.johnnycube.pock8s.feature.clusters.PickFailure
import io.github.johnnycube.pock8s.feature.clusters.PickResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.nio.CharBuffer

/** What the camera permission request gave. The same four answers as poctos's. */
enum class CameraAnswer {
    GRANTED,

    /** The dialog was closed without an answer: nothing to say. */
    DISMISSED,

    /** Refused; Android asks again next time. */
    DENIED,

    /** Refused for good: Android no longer asks, only the app's settings can allow it. */
    DENIED_FOR_GOOD,
}

/**
 * Android does not report "don't ask again". `shouldShowRequestPermissionRationale` is true after one refusal only, and
 * false both before the first and after the last; so the first time it is seen true is remembered ([deniedBefore]), and
 * false after that means Android no longer asks. Since Android 11 (pock8s's minimum) the second refusal is the last.
 */
internal fun cameraAnswer(granted: Boolean, rationale: Boolean, deniedBefore: Boolean): CameraAnswer = when {
    granted -> CameraAnswer.GRANTED
    rationale -> CameraAnswer.DENIED
    deniedBefore -> CameraAnswer.DENIED_FOR_GOOD
    else -> CameraAnswer.DISMISSED
}

/**
 * The platform sources of the add flow: the system document picker and the QR scanner.
 *
 * App-scoped, because the ViewModel that waits for a result outlives the activity: [attach] registers the result
 * launchers in every new [MainActivity][io.github.johnnycube.pock8s.app.MainActivity], so a result that arrives after a
 * rotation reaches the same waiting coroutine. After process death no pick or scan waits, so a result that arrives then
 * finds nothing to complete and is dropped unread.
 *
 * The lock ([lockState]) decides what is handed over:
 * - A picked file is read only while the app is unlocked. The picker is another app, and with the lock time
 *   "Immediately" pock8s locks 700 ms after it comes to the front, so only the document's address waits across a
 *   lock, and the document is opened after the unlock, once, bounded and strict ([DocumentReader], shared with the
 *   manifest's Open file). A caller that is gone by then (the route left, its coroutine cancelled) reads nothing.
 * - The scanner opens only while the app is unlocked, and ends when the app locks ([QrScanHost.scanWanted]). A code
 *   is kept only when it arrives while a scan waits and the app is unlocked ([deliverScan], on the main thread, where
 *   the lock flips), and is handed on only if the app is still unlocked when the scanner's result comes back. A code
 *   decoded at or after a lock is dropped; a lock cancels the wait and forgets the scan (poctos's review finding M1).
 *
 * The file is opened read-only through the content resolver and read into memory, never copied: no persisted URI
 * permission, no cache file. The scanned text goes from [QrScanActivity] straight to this object in memory, never
 * through an intent extra. Neither is logged.
 *
 * The camera permission is asked here, when the user chose the QR code, over the import screen, and nowhere else.
 * "Asked before" is a flag in private, non-backed-up preferences (no secret), as for the local network permission.
 */
class AndroidKubeconfigPickers(
    private val application: Application,
    private val lockState: StateFlow<LockState>,
    /** The app's one reader, shared with the manifest's Open file, so its cap holds for the app. */
    internal val reader: DocumentReader,
    /** The platform's answer; a parameter because Robolectric answers it from its own permission state, not the test's. */
    private val askAgain: (Activity) -> Boolean = { it.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) },
) : KubeconfigPickers,
    QrScanHost {
    private val preferences = application.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private var activity: WeakReference<ComponentActivity>? = null
    private var openDocument: ActivityResultLauncher<Array<String>>? = null
    private var requestCamera: ActivityResultLauncher<String>? = null
    private var scanQr: ActivityResultLauncher<Intent>? = null
    private var pendingFile: CompletableDeferred<Uri?>? = null
    private var pendingCamera: CompletableDeferred<Boolean>? = null
    private var pendingScan: CompletableDeferred<Int>? = null
    private var scanned: QrDecoded? = null
    private val wanted = MutableStateFlow(false)

    private val unlocked: Boolean get() = lockState.value == LockState.Unlocked

    override val scanWanted: StateFlow<Boolean> = wanted.asStateFlow()

    /** Call from the activity's `onCreate`, before it is started. */
    fun attach(activity: ComponentActivity) {
        this.activity = WeakReference(activity)
        openDocument = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pendingFile?.complete(uri) }
        requestCamera = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            pendingCamera?.complete(granted)
        }
        scanQr = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            pendingScan?.complete(result.resultCode)
        }
    }

    override suspend fun pickFile(reading: () -> Unit): PickResult {
        val uri = withContext(Dispatchers.Main) {
            val launcher = openDocument ?: return@withContext null to PickResult.Failed(PickFailure.UNAVAILABLE)
            val result = CompletableDeferred<Uri?>()
            pendingFile?.cancel()
            pendingFile = result
            try {
                // Kubeconfigs have no registered type and usually no extension.
                launcher.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
                pendingFile = null
                return@withContext null to PickResult.Failed(PickFailure.UNAVAILABLE)
            }
            // Delivered: the next pick starts clean, and a late result has nothing to complete.
            try {
                result.await() to PickResult.Cancelled
            } finally {
                if (pendingFile === result) pendingFile = null
            }
        }
        val picked = uri.first ?: return uri.second
        return read(picked, reading)
    }

    /**
     * Reads the document at [uri] once the app is unlocked, and hands it over only if the app is still unlocked when the
     * read ends: the shared read, with the same lock rules as the manifest's. The bytes are zeroed once decoded, whatever
     * the decoding gave ([kubeconfigFromBytes]).
     */
    internal suspend fun read(uri: Uri, reading: () -> Unit = {}): PickResult =
        when (val read = reader.read(uri, MAX_BYTES, lockState.map { it == LockState.Unlocked }, reading)) {
            DocumentReader.Read.Unreadable -> PickResult.Failed(PickFailure.UNREADABLE)
            DocumentReader.Read.TimedOut -> PickResult.Failed(PickFailure.TIMED_OUT)
            DocumentReader.Read.Busy -> PickResult.Failed(PickFailure.BUSY)
            // Read across a lock: zeroed by the reader. The import says so after the unlock, never what was read.
            DocumentReader.Read.Locked -> PickResult.Failed(PickFailure.INTERRUPTED)
            is DocumentReader.Read.Bytes -> kubeconfigFromBytes(read.bytes)
        }

    /**
     * Asks for the camera, then runs the scanner and returns what it read, through the same text rules as a paste.
     * Without a camera it says so before it asks; closed without a code, or ended by a lock, it gives nothing.
     */
    override suspend fun scanQr(): PickResult = withContext(Dispatchers.Main) {
        if (!application.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            return@withContext PickResult.Failed(PickFailure.CAMERA_UNAVAILABLE)
        }
        val refusal = when (askCamera()) {
            CameraAnswer.GRANTED -> null
            CameraAnswer.DISMISSED -> PickResult.Cancelled
            CameraAnswer.DENIED -> PickResult.Failed(PickFailure.CAMERA_DENIED)
            CameraAnswer.DENIED_FOR_GOOD -> PickResult.Failed(PickFailure.CAMERA_SETTINGS)
        }
        when {
            // The question can outlast a lock (the screen went off while it showed): no scanner opens over the locked
            // app, and nothing is said to it.
            !unlocked -> PickResult.Cancelled
            refusal != null -> refusal
            else -> scan()
        }
    }

    /** Opens the app's settings and returns, once the user is back, whether the camera is allowed now. */
    override suspend fun openCameraSettings(): Boolean {
        openAppSettings(application, activity?.get())
        return cameraGranted().also { if (it) forgetRefusal() }
    }

    /** Asks for the camera unless it is allowed already. Called only when the user chose the QR code. */
    private suspend fun askCamera(): CameraAnswer {
        if (cameraGranted()) return CameraAnswer.GRANTED.also { forgetRefusal() }
        val launcher = requestCamera ?: return CameraAnswer.DISMISSED
        val answer = CompletableDeferred<Boolean>()
        pendingCamera?.cancel()
        pendingCamera = answer
        val granted = try {
            launcher.launch(Manifest.permission.CAMERA)
            answer.await()
        } finally {
            if (pendingCamera === answer) pendingCamera = null
        }
        val host = activity?.get()?.takeUnless { it.isDestroyed }
        if (granted) return CameraAnswer.GRANTED.also { forgetRefusal() }
        val rationale = host?.let(askAgain) == true
        if (rationale) preferences.edit().putBoolean(DENIED_ONCE, true).apply()
        return cameraAnswer(granted, rationale, preferences.getBoolean(DENIED_ONCE, false))
    }

    /**
     * Allowed now: an earlier refusal no longer counts. Android asks again after the permission is revoked or a one-time
     * grant expired, and a refusal then is a first one again, not "no longer asks".
     */
    private fun forgetRefusal() {
        if (preferences.getBoolean(DENIED_ONCE, false)) preferences.edit().remove(DENIED_ONCE).apply()
    }

    private fun cameraGranted(): Boolean =
        application.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private suspend fun scan(): PickResult {
        val launcher = scanQr ?: return PickResult.Failed(PickFailure.CAMERA_UNAVAILABLE)
        val result = CompletableDeferred<Int>()
        pendingScan?.cancel()
        pendingScan = result
        scanned = null
        wanted.value = true
        return try {
            launcher.launch(Intent(application, QrScanActivity::class.java))
            val code = untilLocked(result)
            val decoded = scanned
            when {
                // Ended by a lock, or back after one: what the scanner read is dropped below.
                code == null || !unlocked -> PickResult.Cancelled
                code == Activity.RESULT_OK && decoded != null -> kubeconfigFromScan(decoded)
                code == QrScanActivity.RESULT_CAMERA_DENIED -> PickResult.Failed(PickFailure.CAMERA_DENIED)
                code == QrScanActivity.RESULT_NO_CAMERA -> PickResult.Failed(PickFailure.CAMERA_UNAVAILABLE)
                else -> PickResult.Cancelled
            }
        } catch (_: ActivityNotFoundException) {
            PickResult.Failed(PickFailure.CAMERA_UNAVAILABLE)
        } finally {
            // Handed on once, or dropped with a wait the lock ended. A lock ends the await, not the deferred: cancel and
            // forget it too, so a delivery posted in that instant finds no scan waiting and keeps nothing (poctos M1).
            wanted.value = false
            result.cancel()
            if (pendingScan === result) pendingScan = null
            scanned = null
        }
    }

    /** The scanner's result code, or null when the app locks first. */
    private suspend fun untilLocked(result: Deferred<Int>): Int? = coroutineScope {
        val locked = async { lockState.first { it != LockState.Unlocked } }
        try {
            select {
                result.onAwait { it }
                locked.onAwait { null }
            }
        } finally {
            locked.cancel()
        }
    }

    /**
     * Called by [QrScanActivity] on the main thread with the first code it decoded. Kept only while a scan waits and the
     * app is unlocked; at or after a lock, or with no scan waiting (a late delivery, a scanner restored after the process
     * died), it is dropped.
     */
    override fun deliverScan(decoded: QrDecoded) {
        deliveries++
        if (pendingScan?.isActive == true && unlocked) scanned = decoded
    }

    /** For the wiring test: how many codes reached this object, kept or dropped. A count, never the code. */
    internal var deliveries: Int = 0
        private set

    /** For the tests: whether a decoded code is held between the scanner's delivery and [scanQr]'s return. */
    internal val holdsScan: Boolean get() = scanned != null

    private companion object {
        const val PREFERENCES = "camera"
        const val DENIED_ONCE = "denied_once"
    }
}

/** A kubeconfig is ASCII in practice; four bytes per character is the most UTF-8 can need. */
internal const val MAX_BYTES = KubeconfigLimits.MAX_CHARS * 4

/**
 * The bytes of a picked file: at most [MAX_BYTES], strict UTF-8, then the text rules. It takes the bytes over and zeroes
 * them whatever it gives, so no caller can forget to; the decoder zeroes its own characters ([chars], a parameter for
 * the tests, which hold the very buffer). The String itself cannot be zeroed.
 */
internal fun kubeconfigFromBytes(bytes: ByteArray, chars: CharBuffer? = null): PickResult {
    try {
        if (bytes.size > MAX_BYTES) return PickResult.Failed(PickFailure.TOO_LARGE)
        // Malformed UTF-8 is binary data, not a kubeconfig.
        val text =
            DocumentReader.strictUtf8(bytes, chars ?: CharBuffer.allocate(bytes.size)) ?: return PickResult.Failed(PickFailure.NOT_TEXT)
        return kubeconfigFromText(text)
    } finally {
        bytes.fill(0)
    }
}

/** Scanned or decoded text, held to the same limits as pasted text. */
internal fun kubeconfigFromText(text: String): PickResult = when {
    text.length > KubeconfigLimits.MAX_CHARS -> PickResult.Failed(PickFailure.TOO_LARGE)
    !KubeconfigLimits.isText(text) -> PickResult.Failed(PickFailure.NOT_TEXT)
    else -> PickResult.Picked(SecretValue(text))
}

/**
 * A decoded QR code, held to the rules of a paste, worded as poctos words it. A code of a series is refused as too
 * large (one plain-text code); text that a single code of a kubeconfig cannot be, or that breaks the paste rules, is
 * not a kubeconfig.
 */
internal fun kubeconfigFromScan(decoded: QrDecoded): PickResult = when (decoded) {
    QrDecoded.PartOfSeries -> PickResult.Failed(PickFailure.SCAN_TOO_LARGE)
    QrDecoded.Oversized -> PickResult.Failed(PickFailure.SCAN_NOT_KUBECONFIG)
    is QrDecoded.Text -> when (val result = kubeconfigFromText(decoded.text)) {
        is PickResult.Failed -> PickResult.Failed(PickFailure.SCAN_NOT_KUBECONFIG)
        else -> result
    }
}
