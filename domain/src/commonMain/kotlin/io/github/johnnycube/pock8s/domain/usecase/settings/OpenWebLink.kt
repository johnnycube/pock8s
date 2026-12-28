package io.github.johnnycube.pock8s.domain.usecase.settings

import io.github.johnnycube.pock8s.domain.model.WebLink
import io.github.johnnycube.pock8s.domain.port.WebBrowser

/**
 * Opens a [WebLink] in the browser. Only while pock8s is [unlocked], which is the app lock's own state: a tap that raced the
 * lock brings no other app in front of the lock screen. Null then, else whether the address was opened.
 */
class OpenWebLink(private val browser: WebBrowser, private val unlocked: () -> Boolean) {
    operator fun invoke(link: WebLink): Boolean? = if (unlocked()) browser.open(link) else null
}
