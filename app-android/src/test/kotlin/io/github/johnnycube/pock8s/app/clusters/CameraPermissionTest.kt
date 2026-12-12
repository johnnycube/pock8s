package io.github.johnnycube.pock8s.app.clusters

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.MainActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertNull

/**
 * The camera is asked for at the tap on "Scan a QR code" and nowhere else (`ScanHoldTest`): not when the app starts,
 * and not by the scanner itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class CameraPermissionTest {
    private val application = ApplicationProvider.getApplicationContext<Application>().also {
        // SecureWindowPolicy hides overlays for every window; the manifest grants it at install.
        shadowOf(it).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        shadowOf(it).denyPermissions(Manifest.permission.CAMERA)
        shadowOf(it.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
    }

    @Test
    fun `the app asks for no permission when it starts`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertNull(shadowOf(activity).lastRequestedPermission, "a permission was asked for at startup")
    }

    @Test
    fun `the scanner asks for nothing itself`() {
        val activity = Robolectric.buildActivity(QrScanActivity::class.java).setup().get()
        assertNull(shadowOf(activity).lastRequestedPermission)
    }
}
