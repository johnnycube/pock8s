package io.github.johnnycube.pock8s.app.clusters

import android.Manifest
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.Pock8sApplication
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

/**
 * The scanner reaches the import through the application ([QrScanHost]): what it asks and what it delivers must be the
 * graph's one `AndroidKubeconfigPickers`, the object the add flow waits on. The app starts locked, as after process
 * death, so the delivered code is dropped there; what the pickers do with a code is `ScanHoldTest`'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Pock8sApplication::class)
class ScanHostWiringTest {
    private val application = ApplicationProvider.getApplicationContext<Pock8sApplication>().also {
        // SecureWindowPolicy hides overlays for every window; the manifest grants it at install.
        shadowOf(it).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @Test
    fun `the application hands the scanner's code to the import's pickers`() {
        val host: QrScanHost = application
        val pickers = application.graph.kubeconfigPickers
        assertSame(pickers.scanWanted, host.scanWanted)
        assertFalse(host.scanWanted.value, "no import waits in a locked app")

        host.deliverScan(QrDecoded.Text("apiVersion: v1\nkind: Config\n"))
        assertEquals(1, pickers.deliveries)
        assertFalse(pickers.holdsScan, "kept in the locked app")
    }
}
