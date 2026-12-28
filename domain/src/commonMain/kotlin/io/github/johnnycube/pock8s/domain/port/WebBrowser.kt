package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.WebLink

/** The browser of the device, for the app's own links. pock8s itself requests nothing of a [WebLink]. */
fun interface WebBrowser {
    /** Hands [link]'s address over and nothing else. False when no app of the device takes it, or Android refuses the start. */
    fun open(link: WebLink): Boolean
}
