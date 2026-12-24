package io.github.johnnycube.pock8s.app.security

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.Window
import android.view.WindowManager

/**
 * Window protection for every activity of the app (security review, finding 15), registered once in the
 * [Application] so a new activity cannot forget it. Setting the flags per activity is how the first version missed
 * every screen but the launcher.
 *
 * - `FLAG_SECURE` blocks screenshots, screen recording, casting to non-secure displays and the recents preview.
 * - On API 31 and newer, overlays of other apps are hidden while a pock8s window is shown, so a tapjacking overlay
 *   cannot sit over a confirmation. API 30 has no such switch; there the controls that change or reveal something
 *   refuse obscured touches (`ObscuredTouchGuard` in `ui-kit`, built into the confirmations).
 * - The window is hidden from the autofill service (review M4), a password manager of the user's choice: nothing in the
 *   app is a login it could fill, and it would ask to save a cluster's token typed into a masked field.
 *
 * The flags are applied in [onActivityPreCreated], before the activity's `onCreate` sets any content, so not even
 * the first frame can be captured.
 */
class SecureWindowPolicy : Application.ActivityLifecycleCallbacks {
    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
        harden(activity.window)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityStarted(activity: Activity) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        /**
         * Also for windows that are not activities, such as dialogs built on a raw [android.app.Dialog]. Compose
         * dialogs and popups inherit `FLAG_SECURE` from their owner window, not the autofill setting: the fields for secrets
         * refuse autofill themselves (`SecretFormField`), and none of them is in a dialog. Needs the `HIDE_OVERLAY_WINDOWS`
         * permission in the manifest on API 31+; without it the platform throws, which tests catch at once.
         */
        fun harden(window: Window) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                window.setHideOverlayWindows(true)
            }
        }
    }
}
