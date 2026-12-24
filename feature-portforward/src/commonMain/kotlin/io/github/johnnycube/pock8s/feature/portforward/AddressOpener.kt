package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler

/**
 * Hands a forward's address to the browser. A phone may have none, or a profile that forbids it: Compose then throws,
 * which closed the app. [unopened] is the address of the last try that failed, for the screen to say so beside it.
 */
@Stable
internal class AddressOpener(private val uris: UriHandler) {
    var unopened: String? by mutableStateOf(null)
        private set

    fun open(url: String) {
        unopened = try {
            uris.openUri(url)
            null
        } catch (_: RuntimeException) {
            // IllegalArgumentException for no app, SecurityException for one the profile keeps from pock8s.
            url
        }
    }
}

@Composable
internal fun rememberAddressOpener(): AddressOpener {
    val uris = LocalUriHandler.current
    return remember(uris) { AddressOpener(uris) }
}
