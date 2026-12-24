package io.github.johnnycube.pock8s.domain.testing

import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * What a live test may run against: a throwaway k3d cluster of pock8s on this computer, and nothing else. It is a list of
 * what is allowed, never of what is not: the context's name is `k3d-pock8s-test` or another that starts with
 * `k3d-pock8s-`, *and* its server is a loopback address. Everything else is refused, and so is whatever cannot be read,
 * since a live test writes cluster-wide objects and sweeps by label.
 *
 * Every live test calls [take] before anything is sent: kubectl, helm and the gateway all follow the kubeconfig, so a
 * matching name in a copied or edited one proves nothing. The modules that read a kubeconfig differ in how (the library,
 * the gateway, kubectl), so each hands over its own reading as a [Target].
 *
 * A refusal says what a target must be and never repeats the name, the server or the file it got.
 */
object LiveClusterGuard {
    /** What the kubeconfig says about the context: what its reader found, no name looked up. */
    class Target(
        /**
         * The cluster's `server` as its reader gives it: as written from kubectl and kube-kmp's kubeconfig, normalised from the
         * app's own reader (lower case, no default port), which gives none for an address it does not take.
         */
        val server: String,
        /** The cluster has a `proxy-url`: kubectl sends through it, whatever the server. */
        val proxied: Boolean,
        /** The user has an exec plugin or an auth provider: a program or an address that is not the server. */
        val plugin: Boolean,
    )

    private val name = Regex("k3d-pock8s-[a-z0-9]([-a-z0-9]*[a-z0-9])?")

    /**
     * `https`, an address of 127.0.0.0/8 or `::1`, and a port. In full, so that no user info, path, or host that only starts
     * like one passes, and no name, which something else may resolve: `localhost` and k3d's default `0.0.0.0` are refused.
     */
    private val loopback = Regex("""https://(127\.$OCTET\.$OCTET\.$OCTET|\[::1\])(:\d{1,5})?/?""")

    /** Why [context] with [target] is no cluster a live test may touch, or null when it is one. A null [target] is refused. */
    fun refusal(context: String, target: Target?): String? = when {
        !name.matches(context) -> "the context must be k3d-pock8s-test, or another throwaway cluster named k3d-pock8s-..."
        target == null -> "the kubeconfig does not name that context with its cluster and its user"
        target.proxied -> "the cluster must have no proxy-url"
        target.plugin -> "the user must have no exec plugin and no auth provider"
        !loopback.matches(target.server) -> "the server must be a loopback address (k3d: --api-port 127.0.0.1:<port>)"
        else -> null
    }

    /**
     * The text of the kubeconfig [path] when [context] in it is a cluster a live test may touch; fails otherwise. [read]
     * finds the context in the text, or null when a part of it is missing; what it throws is a refusal too. The name is
     * judged before the file is opened, and the default kubeconfig is never opened.
     */
    inline fun take(path: String, context: String, read: (text: String) -> Target?): String {
        val text = open(path, context)
        val target = try {
            read(text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Without the cause: a parser may quote the file, which holds credentials.
            error(UNREADABLE)
        }
        refusal(context, target)?.let { error("refused: $it") }
        return text
    }

    /** The first half of [take]: by the context's name alone, then the file. */
    @PublishedApi
    internal fun open(path: String, context: String): String {
        check(name.matches(context)) { "refused: ${refusal(context, null)}" }
        return text(path)
    }

    /** The text of the kubeconfig [path], which is never the default one. It says nothing about a context yet: [take] does. */
    fun text(path: String): String = try {
        val file = File(path).canonicalFile
        check(file != File(System.getProperty("user.home"), ".kube/config").canonicalFile) { "refused: never the default kubeconfig" }
        file.readText()
    } catch (_: IOException) {
        error(UNREADABLE)
    }

    @PublishedApi
    internal const val UNREADABLE = "refused: the kubeconfig is not there or cannot be read"

    private const val OCTET = """(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)"""
}
