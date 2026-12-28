package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.WebLink
import io.github.johnnycube.pock8s.domain.port.WebBrowser

/** A device with a browser, or without one. [opened] holds each address that a browser took. */
class FakeWebBrowser(var installed: Boolean = true) : WebBrowser {
    val opened: MutableList<WebLink> = mutableListOf()

    override fun open(link: WebLink): Boolean {
        if (installed) opened += link
        return installed
    }
}
