package io.github.johnnycube.pock8s.domain.model

/**
 * Every web page the app links to, and there is no other way to name one: an address from a cluster, a kubeconfig, another
 * app or a saved state never becomes one of these (spec, "Links to the web"). No query and no fragment, so nothing is sent
 * along.
 */
enum class WebLink(val url: String) {
    PRIVACY("https://pock8s.johanneskueber.com/privacy/"),
    ;

    /** As the screen shows it: the whole address but for the scheme, which is always https. */
    val address: String get() = url.removePrefix("https://")
}
