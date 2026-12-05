package io.github.johnnycube.pock8s.app.clusters

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import io.github.johnnycube.pock8s.data.vault.ForegroundActivities
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.LoginBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Opens the OIDC authorization page in a Custom Tab: the user's own browser with its cookies and password manager, never
 * a WebView, so the app never sees the password. The redirect comes back to the gateway's loopback listener.
 *
 * Only `https` pages open, plus `http` on a loopback host for a provider on the same device. Sharing is off and the
 * address bar stays visible, so the user can check the provider's host. The URL carries the login's state and PKCE
 * challenge: it is opened, never logged or stored.
 */
class CustomTabsLoginBrowser(private val application: Application, private val activities: ForegroundActivities) : LoginBrowser {
    override suspend fun open(authorizationUrl: String): Outcome<Unit> = withContext(Dispatchers.Main) {
        val uri = Uri.parse(authorizationUrl)
        if (!isAllowedLoginPage(uri.scheme, uri.host)) {
            return@withContext Outcome.Failure(KubeFailure.Unexpected("The login page is not https"))
        }
        val tab = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setUrlBarHidingEnabled(false)
            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
            .build()
        try {
            val activity = activities.current()
            if (activity != null) {
                tab.launchUrl(activity, uri)
            } else {
                tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                tab.launchUrl(application, uri)
            }
            Outcome.Success(Unit)
        } catch (_: ActivityNotFoundException) {
            Outcome.Failure(KubeFailure.Unexpected("No browser is installed to show the login page"))
        }
    }
}

/** `https` with a host, or `http` to this device's loopback; nothing else opens, whatever the provider's metadata says. */
internal fun isAllowedLoginPage(scheme: String?, host: String?): Boolean = when (scheme?.lowercase()) {
    "https" -> !host.isNullOrEmpty()
    "http" -> host?.lowercase() in LOOPBACK_HOSTS
    else -> false
}

private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "[::1]", "::1")
