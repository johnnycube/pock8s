package io.github.johnnycube.pock8s.app.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.johnnycube.pock8s.domain.model.WebLink
import io.github.johnnycube.pock8s.domain.port.WebBrowser

/**
 * The only code that opens one of the app's own links ([WebLink]; `WebLinkArchitectureTest` lists the other ways to the
 * browser, a login's page and a port-forward's address). The intent carries the address and nothing else: no extra, no
 * referrer, no result asked for. Android picks the browser, or the app that the user lets open such addresses; pock8s asks
 * nothing about it, so the manifest needs no `<queries>` entry.
 */
class AndroidWebBrowser(private val context: Context) : WebBrowser {
    override fun open(link: WebLink): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link.url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            // Something answers web addresses but may not be started by pock8s, a work profile's policy for one.
            false
        }
    }
}
