package io.github.johnnycube.pock8s.app.descriptor

/**
 * What a live test of the app may run against: a throwaway k3d cluster only (A4b re-review). Its context starts with
 * `k3d-`, and it is none of the owner's clusters by name, nor any server on the owner's networks, whatever a kubeconfig
 * names it. The default kubeconfig is refused by the test itself.
 */
internal object LiveClusterGuard {
    private val refusedContexts = setOf("admin@prod", "branch", "oidc@prod", "oidc@branch", "k3d-other", "other")
    private val refusedHosts = setOf("192.168.11.10")
    private const val REFUSED_NETWORK = "192.168."

    /** Why [context] on [serverHost] is not a cluster a live test may touch, or null when it may. */
    fun refusal(context: String, serverHost: String): String? {
        val host = serverHost.trim().removePrefix("[").removeSuffix("]").lowercase()
        return when {
            context in refusedContexts -> "the context $context is one of the owner's clusters"
            !context.startsWith("k3d-pock8s-") -> "the context $context is no throwaway k3d cluster"
            host in refusedHosts || host.startsWith(REFUSED_NETWORK) -> "the server $host is on the owner's network"
            else -> null
        }
    }
}
