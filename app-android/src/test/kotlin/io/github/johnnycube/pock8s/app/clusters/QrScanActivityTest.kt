package io.github.johnnycube.pock8s.app.clusters

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.camera.core.AspectRatio
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.R
import io.github.johnnycube.pock8s.app.Pock8sApplication
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The scanner's own decisions that need no camera: the size it asks for, when it ends, and its window. The same shape
 * as poctos's `QrScanActivityTest`, on an application that only hosts the scanner ([ScanHostApplication]), plus the
 * real application where the lock decides.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = ScanHostApplication::class)
class QrScanActivityTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val camera = FakeScanCamera()
    private val realProvider = QrScanActivity.cameraProvider

    /** The camera is handed over a main-thread message later, as CameraX's future hands over its provider. */
    @Before
    fun fakeCamera() {
        QrScanActivity.cameraProvider = { context, ready -> ContextCompat.getMainExecutor(context).execute { ready { camera } } }
    }

    @After
    fun realCamera() {
        QrScanActivity.cameraProvider = realProvider
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** The scanner open, its camera bound to the test's provider. */
    private fun scanning(): ActivityController<QrScanActivity> {
        withCamera()
        val controller = Robolectric.buildActivity(QrScanActivity::class.java).create().start().resume()
        idle()
        assertEquals(listOf("unbindAll", "bind"), camera.calls, "bound")
        return controller
    }

    /**
     * Turns the device to landscape, which recreates the scanner. A bare `configurationChange()` recreates nothing:
     * Robolectric compares the configurations and finds no difference (poctos's fix).
     */
    private fun ActivityController<QrScanActivity>.rotate() {
        RuntimeEnvironment.setQualifiers("+land")
        configurationChange()
        idle()
    }

    private fun withCamera(granted: Boolean = true) {
        shadowOf(application.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        if (granted) {
            shadowOf(application).grantPermissions(Manifest.permission.CAMERA)
        } else {
            shadowOf(application).denyPermissions(Manifest.permission.CAMERA)
        }
    }

    /** pock8s asked for no size and got CameraX's 640x480: too few pixels a module for a kubeconfig's code (QrDecodeTest). */
    @Test
    fun `analysis asks for 1920x1080, else the closest larger size, else the closest smaller`() {
        val selector = QrScanActivity.analysisResolution()
        val strategy = selector.resolutionStrategy!!
        assertEquals(Size(1920, 1080), strategy.boundSize)
        assertEquals(ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER, strategy.fallbackRule)
        assertEquals(AspectRatio.RATIO_16_9, selector.aspectRatioStrategy.preferredAspectRatio)
    }

    @Test
    fun `without a camera it ends at once and says so`() {
        shadowOf(application.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, false)
        val activity = Robolectric.buildActivity(QrScanActivity::class.java).create().get()
        assertTrue(activity.isFinishing)
        assertEquals(QrScanActivity.RESULT_NO_CAMERA, shadowOf(activity).resultCode)
    }

    /** The import asks first; a permission taken back in between ends the scanner without opening the camera. */
    @Test
    fun `without the permission it ends at once and opens no camera`() {
        withCamera(granted = false)
        val activity = Robolectric.buildActivity(QrScanActivity::class.java).create().get()
        assertTrue(activity.isFinishing)
        assertEquals(QrScanActivity.RESULT_CAMERA_DENIED, shadowOf(activity).resultCode)
        assertEquals(Activity.RESULT_FIRST_USER + 1, QrScanActivity.RESULT_CAMERA_DENIED)
    }

    private fun textsOf(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { textsOf(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun ActivityController<QrScanActivity>.shows(text: Int): TextView? =
        textsOf(get().window.decorView).singleOrNull { it.text == application.getString(text) }

    /** The way out on the screen: the same cancel as Back, the camera goes at once, and a late click changes nothing. */
    @Test
    fun `close cancels the scan and releases the camera`() {
        val controller = scanning()
        val close = controller.shows(R.string.qr_scan_close)!!
        assertTrue(close.isClickable && close.isFocusable)
        assertTrue(close.minimumHeight >= 48 * application.resources.displayMetrics.density)
        close.performClick()
        assertTrue(controller.get().isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(controller.get()).resultCode)
        assertEquals(1, camera.releasesAfterBind)

        val other = scanningAgain()
        other.get().analyse(qrFrame("context: pock8s"))
        idle()
        other.shows(R.string.qr_scan_close)!!.performClick()
        assertEquals(Activity.RESULT_OK, shadowOf(other.get()).resultCode, "a code that was read stays read")
    }

    /** A keyboard's focus on Close is seen: the theme's button looks the same with it and without. */
    @Test
    fun `close shows a ring while it has the focus`() {
        val ring = scanning().shows(R.string.qr_scan_close)!!.foreground
        ring.state = intArrayOf()
        assertNull(ring.current)
        ring.state = intArrayOf(android.R.attr.state_focused)
        assertNotNull(ring.current)
    }

    private fun scanningAgain(): ActivityController<QrScanActivity> {
        camera.calls.clear()
        return scanning()
    }

    /** A code that is not read changes nothing on the picture, so the line says what helps, once, also to a screen reader. */
    @Test
    fun `after 15 seconds without a code it says what helps`() {
        val controller = scanning()
        val hint = controller.shows(R.string.qr_scan_hint)!!
        shadowOf(Looper.getMainLooper()).idleFor(14, TimeUnit.SECONDS)
        assertEquals(application.getString(R.string.qr_scan_hint), hint.text)
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        assertEquals(application.getString(R.string.qr_scan_not_read), hint.text)
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, hint.accessibilityLiveRegion)
        assertFalse(controller.get().isFinishing)
    }

    /** Leaving the app or turning the screen off ends the scan: the scanner never stays over an app that locks. */
    @Test
    fun `it ends when it stops`() {
        withCamera()
        val controller = Robolectric.buildActivity(QrScanActivity::class.java).create().start().resume()
        assertFalse(controller.get().isFinishing)
        controller.pause().stop()
        assertTrue(controller.get().isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(controller.get()).resultCode)
    }

    /**
     * Uniformity with poctos (its step B0): the scanner bound its use cases to its own lifecycle, so CameraX let go of the
     * camera only at the activity's stop, and Android may stop a finishing activity seconds after it finished, while the
     * display sleeps. Now the camera is released the moment the scan ends, before Android pauses or stops it, and once:
     * one unbind on the provider after the bind.
     */
    @Test
    fun `the camera is released the moment the import stops waiting, before the activity pauses`() {
        val controller = scanning()
        (application as ScanHostApplication).scanWanted.value = false
        idle()
        assertEquals(1, camera.releasesAfterBind, "at the end of the scan")
        assertEquals(Lifecycle.State.RESUMED, controller.get().lifecycle.currentState, "Android has not paused it yet")

        controller.pause().stop().destroy()
        assertEquals(1, camera.releasesAfterBind, "once")
    }

    /** A decoded code ends the scan and releases the camera there, on the main thread, before the result goes back. */
    @Test
    fun `the decode releases the camera`() {
        val controller = scanning()
        controller.get().analyse(qrFrame("context: pock8s"))
        idle()
        assertEquals(1, camera.releasesAfterBind)
        assertEquals(Activity.RESULT_OK, shadowOf(controller.get()).resultCode)
        assertEquals(1, (application as ScanHostApplication).delivered.size)
        controller.pause().stop()
        assertEquals(1, camera.releasesAfterBind, "once")
    }

    /**
     * The power key: Android pauses the scanner at once and may stop it later. The pause with the screen off ends the scan
     * and releases the camera; the stop that follows has nothing left to do.
     */
    @Test
    fun `the screen going off ends the scan and releases the camera at the pause`() {
        val controller = scanning()
        @Suppress("DEPRECATION")
        shadowOf(application.getSystemService(PowerManager::class.java)).setIsInteractive(false)

        controller.pause()

        assertEquals(1, camera.releasesAfterBind)
        assertTrue(controller.get().isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(controller.get()).resultCode)
        controller.stop()
        assertEquals(1, camera.releasesAfterBind)
    }

    /** A pause with the screen on (the permission dialog, the shade, a rotation) keeps the scan and the camera. */
    @Test
    fun `a pause with the screen on keeps the scan`() {
        val controller = scanning()
        controller.pause()
        assertFalse(controller.get().isFinishing)
        assertEquals(0, camera.releasesAfterBind)
        controller.resume()
        assertFalse(controller.get().isFinishing)
        assertEquals(0, camera.releasesAfterBind)
    }

    /** Home or another app: the stop ends the scan and releases the camera there, not only at the destroy. */
    @Test
    fun `the stop releases the camera`() {
        val controller = scanning()
        controller.pause()
        assertEquals(0, camera.releasesAfterBind)
        controller.stop()
        assertEquals(1, camera.releasesAfterBind)
    }

    /**
     * A rotation pauses and stops with the screen on and keeps the scan: no release, the new activity binds again.
     * Planted: the stop's check of `isChangingConfigurations` dropped.
     */
    @Test
    fun `a rotation releases nothing`() {
        val controller = scanning()
        val before = controller.get()
        controller.rotate()
        assertNotSame(before, controller.get(), "the rotation recreated the scanner")
        assertFalse(before.isFinishing)
        assertFalse(controller.get().isFinishing)
        assertEquals(listOf("unbindAll", "bind", "unbindAll", "bind"), camera.calls, "only the new activity's own bind")
        assertEquals(0, camera.releasesAfterBind)
    }

    /**
     * poctos's L2: a provider that fails after the scan was cancelled (the import stopped waiting first) must not turn the
     * cancel into "no camera".
     */
    @Test
    fun `a provider failing after a cancel keeps the cancel`() {
        val pending = PendingCameraProvider()
        QrScanActivity.cameraProvider = pending.provide
        withCamera()
        val controller = Robolectric.buildActivity(QrScanActivity::class.java).create().start().resume()
        (application as ScanHostApplication).scanWanted.value = false
        idle()
        assertEquals(Activity.RESULT_CANCELED, shadowOf(controller.get()).resultCode)

        pending.fail(IllegalStateException())
        idle()

        assertEquals(Activity.RESULT_CANCELED, shadowOf(controller.get()).resultCode)
    }

    /** A provider ready after a cancel binds nothing: no camera opens for a scan that ended. */
    @Test
    fun `a provider ready after a cancel binds nothing`() {
        val pending = PendingCameraProvider()
        QrScanActivity.cameraProvider = pending.provide
        withCamera()
        Robolectric.buildActivity(QrScanActivity::class.java).create().start().resume()
        (application as ScanHostApplication).scanWanted.value = false
        idle()

        pending.ready(camera)
        idle()

        assertEquals(emptyList(), camera.calls)
    }

    /** A provider that fails while the scan waits still says there is no camera. */
    @Test
    fun `a provider failing while the scan waits says no camera`() {
        val pending = PendingCameraProvider()
        QrScanActivity.cameraProvider = pending.provide
        withCamera()
        val controller = Robolectric.buildActivity(QrScanActivity::class.java).create().start().resume()
        pending.fail(IllegalStateException())
        idle()
        assertTrue(controller.get().isFinishing)
        assertEquals(QrScanActivity.RESULT_NO_CAMERA, shadowOf(controller.get()).resultCode)
    }

    /** A rotation keeps it: the new scanner still scans, and its decode reaches the import that waits. */
    @Test
    fun `a configuration change does not end it`() {
        withCamera()
        val controller = Robolectric.buildActivity(QrScanActivity::class.java).create().start().resume()
        val before = controller.get()
        controller.rotate()
        assertNotSame(before, controller.get(), "the rotation recreated the scanner")
        assertFalse(before.isFinishing)
        assertFalse(controller.get().isFinishing)
        controller.get().analyse(qrFrame("context: pock8s"))
        idle()
        assertEquals(Activity.RESULT_OK, shadowOf(controller.get()).resultCode)
        assertEquals(1, (application as ScanHostApplication).delivered.size)
    }

    /** The app locked while it was open (the import stops waiting then): no camera over the lock screen. */
    @Test
    fun `it ends when the import stops waiting`() {
        withCamera()
        val controller = Robolectric.buildActivity(QrScanActivity::class.java).create().start().resume()
        (application as ScanHostApplication).scanWanted.value = false
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(controller.get().isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(controller.get()).resultCode)
    }

    /** No import waits: the app is locked, or Android restored the scanner after the process died. */
    @Test
    fun `with no scan waiting it ends at once and opens no camera`() {
        withCamera()
        (application as ScanHostApplication).scanWanted.value = false
        val activity = Robolectric.buildActivity(QrScanActivity::class.java).create().get()
        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
    }

    /** It sets the flag itself: the window shows a credential, whatever the application registers. */
    @Test
    fun `its window is secure`() {
        withCamera()
        val activity = Robolectric.buildActivity(QrScanActivity::class.java).create().start().resume().get()
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    /**
     * In the real application, which starts locked as after process death: the scanner Android restores finds no scan
     * waiting and ends, and its window is secure from the start.
     */
    @Test
    @Config(application = Pock8sApplication::class)
    fun `in the locked app it ends at once, with a secure window`() {
        // SecureWindowPolicy hides overlays for every window; the manifest grants it at install.
        shadowOf(application).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        withCamera()
        val activity = Robolectric.buildActivity(QrScanActivity::class.java).create().get()
        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }
}
