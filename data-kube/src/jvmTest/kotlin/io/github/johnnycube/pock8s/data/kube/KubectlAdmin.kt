package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.Patch
import io.github.johnnycube.kubekmp.config.Kubeconfig
import io.github.johnnycube.kubekmp.core.CollectionRef
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ObjectRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assume.assumeTrue
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * The cluster admin's writes in the live tests' setup and cleanup, through `kubectl`. Since M4-5 step A3 only the write
 * channel compiles against kube-kmp's writes artifact, data-kube's tests included (`checkCompileClasspaths`), so the
 * tests' admin writes as `LiveAccessTest` already reads: with kubectl, always with the test's kubeconfig and the k3d
 * context, so no other cluster is written to by mistake. A test without kubectl on the path is skipped, as one without
 * `POCK8S_IT_KUBECONFIG` is.
 */
internal class KubectlAdmin(private val kubeconfig: String, private val context: String) {
    /** Creates [obj] in [target]; one that exists already is left as it is, as the tests' `ignoreConflict` did. */
    suspend fun create(target: CollectionRef, obj: KubeObject) {
        val namespace = target.namespace?.let { listOf("--namespace", it) }.orEmpty()
        val ran = kubectl(listOf("create", "-f", "-") + namespace, input = obj.raw.toString())
        check(ran.exit == 0 || "AlreadyExists" in ran.error) { "kubectl create ${typeOf(target.resource.resource)} failed: ${ran.error}" }
    }

    /** Deletes [target] without waiting; one that is gone already is no failure. */
    suspend fun delete(target: ObjectRef) {
        val ran =
            kubectl(
                listOf("delete", typeOf(target.resource.resource), target.name, "--ignore-not-found", "--wait=false") + namespaceOf(target),
            )
        check(ran.exit == 0) { "kubectl delete ${typeOf(target.resource.resource)} ${target.name} failed: ${ran.error}" }
    }

    suspend fun patch(target: ObjectRef, patch: Patch) {
        val type = when (patch.contentType) {
            "application/strategic-merge-patch+json" -> "strategic"
            "application/merge-patch+json" -> "merge"
            "application/json-patch+json" -> "json"
            else -> error("kubectl patch has no type for ${patch.contentType}")
        }
        val ran =
            kubectl(listOf("patch", typeOf(target.resource.resource), target.name, "--type", type, "-p", patch.body) + namespaceOf(target))
        check(ran.exit == 0) { "kubectl patch ${typeOf(target.resource.resource)} ${target.name} failed: ${ran.error}" }
    }

    /** A JSON merge patch of [target] as `kubectl patch` sends it: its field manager is `kubectl-patch`. */
    suspend fun patchMerge(target: ObjectRef, body: String) {
        val type = typeOf(target.resource.resource)
        val ran = kubectl(listOf("patch", type, target.name, "--type", "merge", "-p", body) + namespaceOf(target))
        check(ran.exit == 0) { "kubectl patch ${target.name} failed: ${ran.error}" }
    }

    /** A client-side `kubectl apply` of [json] in [namespace], which records `last-applied-configuration`. */
    suspend fun apply(namespace: String, json: String) {
        val ran = kubectl(listOf("apply", "-f", "-", "--namespace", namespace), input = json)
        check(ran.exit == 0) { "kubectl apply failed: ${ran.error}" }
    }

    /** A server-side apply of [json] in [namespace] by the field manager [manager]. */
    suspend fun serverSideApply(namespace: String, json: String, manager: String) {
        val ran = kubectl(listOf("apply", "--server-side", "--field-manager", manager, "-f", "-", "--namespace", namespace), input = json)
        check(ran.exit == 0) { "kubectl apply --server-side failed: ${ran.error}" }
    }

    /** [target] as `kubectl get -o json` prints it. */
    suspend fun json(target: ObjectRef): KubeObject {
        val ran = kubectl(listOf("get", typeOf(target.resource.resource), target.name, "-o", "json") + namespaceOf(target))
        check(ran.exit == 0) { "kubectl get ${target.name} failed: ${ran.error}" }
        return KubeObject.parse(ran.output)
    }

    /**
     * A short-lived token of the service account [serviceAccount] in [namespace] (`kubectl create token`, the TokenRequest
     * API), for a test's token session. Never logged.
     */
    suspend fun token(namespace: String, serviceAccount: String): String {
        val ran = kubectl(listOf("create", "token", serviceAccount, "--namespace", namespace, "--duration", "1h"))
        check(ran.exit == 0 && ran.output.isNotBlank()) { "kubectl create token $serviceAccount failed: ${ran.error}" }
        return ran.output.trim()
    }

    /**
     * `kubectl` with [arguments] as they are, for a step no other function here takes, or for a text the test records
     * (a refusal kubectl prints). Never fails by itself: the caller reads [Ran.exit].
     */
    suspend fun run(vararg arguments: String, input: String? = null): Ran = kubectl(arguments.toList(), input)

    /** A client-side `kubectl apply` of [json], cluster-scoped or naming its own namespace; fails on a refusal. */
    suspend fun applyAny(json: String) {
        val ran = kubectl(listOf("apply", "-f", "-"), input = json)
        check(ran.exit == 0) { "kubectl apply failed: ${ran.error}" }
    }

    /**
     * Removes what an earlier run of the suite labelled [IT_LABEL]=[suite] left on the cluster, as a run killed before its
     * cleanup does: first the cluster-scoped kinds the live tests make (webhook configurations and admission policies,
     * which refuse writes; cluster role bindings, which grant cluster-admin, and cluster roles; CRDs), then each labelled namespace, after
     * the finalizers of its ConfigMaps and Secrets (a test's finalizer holds a namespace in Terminating for good). Only
     * objects with the label are touched, and only on the test's cluster.
     */
    suspend fun sweep(suite: String) {
        val selector = "$IT_LABEL=$suite"
        val kinds = "validatingwebhookconfigurations,validatingadmissionpolicybindings,validatingadmissionpolicies," +
            "clusterrolebindings,clusterroles,customresourcedefinitions"
        val swept = kubectl(listOf("delete", kinds, "-l", selector, "--ignore-not-found", "--wait=false"))
        check(swept.exit == 0) { "kubectl delete -l $selector failed: ${swept.error}" }
        val namespaces = kubectl(listOf("get", "namespaces", "-l", selector, "-o", "name"))
        check(namespaces.exit == 0) { "kubectl get namespaces -l $selector failed: ${namespaces.error}" }
        for (namespace in namespaces.output.lines().map { it.removePrefix("namespace/").trim() }.filter { it.isNotEmpty() }) {
            val held = kubectl(listOf("get", "configmaps,secrets", "--namespace", namespace, "-o", "json"))
            val items = if (held.exit == 0) KubeObject.parse(held.output).raw["items"] as? JsonArray else null
            for (item in items.orEmpty().map { KubeObject(it.jsonObject) }.filter { it.finalizers.isNotEmpty() }) {
                kubectl(
                    listOf("patch", "${item.kind.orEmpty().lowercase()}/${item.name}", "--namespace", namespace, "--type", "merge", "-p") +
                        """{"metadata":{"finalizers":null}}""",
                )
            }
            kubectl(listOf("delete", "namespace", namespace, "--ignore-not-found", "--wait=false"))
        }
        val left = (swept.output.lines() + namespaces.output.lines()).filter { it.isNotBlank() && !it.startsWith("No resources found") }
        if (left.isNotEmpty()) println("Swept what a run left ($selector): ${left.joinToString()}")
    }

    private fun namespaceOf(target: ObjectRef) = target.namespace?.let { listOf("--namespace", it) }.orEmpty()

    /** `configmaps`, `deployments.apps`: the resource kubectl resolves to the server's preferred version. */
    private fun typeOf(
        resource: GroupVersionResource,
    ) = if (resource.group.isEmpty()) resource.resource else "${resource.resource}.${resource.group}"

    class Ran(val exit: Int, val error: String, val output: String = "")

    /**
     * Checked once, before the first kubectl call: the context must not be one of the owner's clusters ([requireThrowaway])
     * and must name a cluster on this computer ([requireLoopback]).
     */
    private val onThisComputer: Unit by lazy {
        requireThrowaway(context)
        requireLoopback(File(kubeconfig).readText(), context)
    }

    private suspend fun kubectl(arguments: List<String>, input: String? = null): Ran = withContext(Dispatchers.IO) {
        onThisComputer
        try {
            val process = ProcessBuilder(listOf("kubectl", "--kubeconfig", kubeconfig, "--context", context) + arguments).start()
            process.outputStream.use { out -> input?.let { out.write(it.encodeToByteArray()) } }
            val output = process.inputStream.bufferedReader().readText()
            val error = process.errorStream.bufferedReader().readText()
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly()
            Ran(process.exitValue(), error, output)
        } catch (missing: IOException) {
            assumeTrue("kubectl is not on the path: ${missing.message}", false)
            Ran(-1, missing.message.orEmpty())
        }
    }

    companion object {
        private const val TIMEOUT_SECONDS = 60L

        /** The label of everything a live suite makes on the cluster, with the suite's namespace prefix as its value. */
        const val IT_LABEL = "pock8s-it"

        /** [IT_LABEL] as a JSON member, `"pock8s-it":"<suite>"`, for the tests' JSON objects. */
        fun itLabel(suite: String): String = "\"$IT_LABEL\":\"$suite\""

        /** The owner's own clusters, never a test's: `k3d-other` runs on this computer too, so only its name tells it. */
        private val OWNERS = setOf("admin@prod", "branch", "oidc@prod", "oidc@branch", "k3d-other", "other")

        /** Fails for a [context] of the owner's own clusters, whatever its server. */
        fun requireThrowaway(context: String) {
            check(context !in OWNERS && context.startsWith("k3d-pock8s-")) {
                "the context $context is one of the owner's clusters, never a test's"
            }
        }

        /** The hosts k3d writes for a cluster on this computer: k3d publishes the API on 0.0.0.0 by default. */
        private val LOOPBACK = setOf("127.0.0.1", "::1", "localhost", "0.0.0.0")

        /**
         * Fails unless [context] of the kubeconfig [text] names a cluster whose server is on this computer (a loopback
         * address, or 0.0.0.0 as k3d writes it): the live tests write cluster-wide objects and sweep by label, which must
         * never reach another cluster, even through a kubeconfig that was edited or swapped. A cluster entry with a
         * `proxy-url` fails, since kubectl would send through that proxy whatever the server; a missing context, cluster
         * or server fails too. (An `HTTPS_PROXY` of the environment does not apply: kubectl never proxies a loopback
         * address.)
         */
        fun requireLoopback(text: String, context: String) {
            val config = Kubeconfig.fromYaml(text)
            val entry = checkNotNull(config.contexts.singleOrNull { it.name == context }) { "the kubeconfig has no context $context" }
            val cluster = checkNotNull(config.cluster(entry.cluster)) { "the context $context names no cluster" }
            check(!cluster.hasProxyUrl) { "the context $context names a cluster reached through a proxy-url" }
            val server = cluster.server
            val host = URI(server).host?.removePrefix("[")?.removeSuffix("]")
            check(host in LOOPBACK) { "the context $context names a server that is not on this computer: $host" }
        }

        /** The suite's label value for a namespace prefix such as `pock8s-it-mf-`: the prefix without its last hyphen. */
        fun suiteOf(prefix: String): String = prefix.trimEnd('-').also {
            require(it.length <= 63 && Regex("[a-z0-9]([-a-z0-9.]*[a-z0-9])?").matches(it)) { "not a label value: $it" }
        }
    }
}
