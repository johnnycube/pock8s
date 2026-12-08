package io.github.johnnycube.pock8s.app.clusters

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import io.github.johnnycube.pock8s.app.MainActivity

/**
 * The app link of the OIDC login, `https://pock8s.johanneskueber.com/oidc/callback` (spec, "OIDC session rules", rule 2):
 * Android opens it when the identity provider sends the browser back there, once it has verified the domain's
 * `assetlinks.json`. It hands the URL to the gateway and finishes; it shows nothing and keeps nothing. When a waiting
 * login took the URL as its answer, it brings the app's task to the front over the Custom Tab, so the code is exchanged
 * in the foreground.
 *
 * Exported, because the browser must start it, so any app can start it too, with any URL or none: everything in the
 * intent is untrusted (security review, "OIDC redirect" 2). Only the data string of a `VIEW` intent goes on, and the
 * gateway decides: a URL at another address, without a waiting login, or without the one state of a waiting login,
 * however malformed, neither completes nor ends a login (`AppLinkRedirects`), and then the app does not come to the
 * front either: that would close the Custom Tab while the user types a password. Nothing of the URL is logged or
 * stored. Windows get `FLAG_SECURE` from `SecureWindowPolicy`, as every other.
 */
class LoginLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A restored instance has handed its URL in already; a login never takes the same URL twice anyway.
        val receiver = application as? LoginLinkReceiver
        val taken = savedInstanceState == null && receiver != null && LoginLinkHandoff(receiver::receiveLoginLink).handOff(intent)
        // Only a URL a waiting login took as its answer: anything else must not close the browser tab the user signs in with.
        if (taken) {
            // The app's own task: MainActivity is its root, so this finds it, and CLEAR_TOP closes the Custom Tab above it.
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
        finish()
    }
}

/** Where [LoginLinkActivity] hands the URL: the application, which passes it to the gateway. */
interface LoginLinkReceiver {
    /** True only when a waiting login took [url] as its answer. Never throws. */
    fun receiveLoginLink(url: String): Boolean
}

/** What [LoginLinkActivity] takes from its intent: the URL of a `VIEW` intent, and nothing else. */
internal class LoginLinkHandoff(private val receive: (url: String) -> Boolean) {
    /** True when a waiting login took the URL as its answer. Never throws for any intent. */
    fun handOff(intent: Intent?): Boolean {
        val url = try {
            intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString
        } catch (_: RuntimeException) {
            // A malformed parcel from another app is no callback.
            null
        } ?: return false
        return receive(url)
    }
}
