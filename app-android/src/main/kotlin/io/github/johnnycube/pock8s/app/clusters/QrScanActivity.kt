package io.github.johnnycube.pock8s.app.clusters

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.johnnycube.pock8s.R
import io.github.johnnycube.pock8s.app.Pock8sApplication
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Scans one QR code that holds a kubeconfig. Not exported; only the add flow starts it.
 *
 * The camera permission is asked here and nowhere else, so a user who never scans never sees the prompt. Frames are
 * decoded on the device with ZXing and never stored; the first decoded text goes to the app-scoped
 * [AndroidKubeconfigPickers] in memory, never into the result intent, so it cannot reach another app or the saved
 * instance state. The window is `FLAG_SECURE` like every other window of the app.
 */
class QrScanActivity : ComponentActivity() {
    private val done = AtomicBoolean(false)
    private lateinit var analysis: ExecutorService

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else finishWith(RESULT_CAMERA_DENIED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        analysis = Executors.newSingleThreadExecutor()
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            finishWith(RESULT_NO_CAMERA)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onDestroy() {
        analysis.shutdown()
        super.onDestroy()
    }

    private fun startCamera() {
        val preview = PreviewView(this)
        val hint = TextView(this).apply {
            setText(R.string.qr_scan_hint)
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(HINT_BACKGROUND)
        }
        // Windows are edge to edge: keep the hint clear of the status bar and the camera cutout.
        ViewCompat.setOnApplyWindowInsetsListener(hint) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left + PADDING, bars.top + PADDING, bars.right + PADDING, PADDING)
            insets
        }
        setContentView(
            FrameLayout(this).apply {
                addView(preview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            },
        )
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = try {
                future.get()
            } catch (_: Exception) {
                finishWith(RESULT_NO_CAMERA)
                return@addListener
            }
            val previewUse = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
            val analysisUse = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { it.setAnalyzer(analysis, ::analyse) }
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, previewUse, analysisUse)
            } catch (_: IllegalArgumentException) {
                finishWith(RESULT_NO_CAMERA)
            } catch (_: IllegalStateException) {
                finishWith(RESULT_NO_CAMERA)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyse(image: ImageProxy) {
        image.use {
            if (done.get()) return
            val plane = it.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val data = ByteArray(buffer.remaining()).also(buffer::get)
            val source = PlanarYUVLuminanceSource(data, plane.rowStride, it.height, 0, 0, it.width, it.height, false)
            val text = try {
                QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), HINTS).text
            } catch (_: NotFoundException) {
                null
            } catch (_: ReaderException) {
                null
            }
            if (text != null && done.compareAndSet(false, true)) {
                runOnUiThread {
                    (application as Pock8sApplication).graph.kubeconfigPickers.deliverScan(text)
                    finishWith(RESULT_OK)
                }
            }
        }
    }

    private fun finishWith(code: Int) {
        setResult(code)
        finish()
    }

    companion object {
        const val RESULT_CAMERA_DENIED = RESULT_FIRST_USER + 1
        const val RESULT_NO_CAMERA = RESULT_FIRST_USER + 2
        private const val PADDING = 48
        private const val HINT_BACKGROUND = 0x99000000.toInt()
        private val HINTS = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8",
        )
    }
}
