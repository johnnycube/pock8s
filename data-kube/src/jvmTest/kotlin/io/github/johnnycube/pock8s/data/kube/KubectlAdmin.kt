package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.Patch
import io.github.johnnycube.kubekmp.core.CollectionRef
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ObjectRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assume.assumeTrue
import java.io.IOException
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
        val ran = kubectl(listOf("delete", typeOf(target.resource.resource), target.name, "--ignore-not-found", "--wait=false") + namespaceOf(target))
        check(ran.exit == 0) { "kubectl delete ${typeOf(target.resource.resource)} ${target.name} failed: ${ran.error}" }
    }

    suspend fun patch(target: ObjectRef, patch: Patch) {
        val type = when (patch.contentType) {
            "application/strategic-merge-patch+json" -> "strategic"
            "application/merge-patch+json" -> "merge"
            "application/json-patch+json" -> "json"
            else -> error("kubectl patch has no type for ${patch.contentType}")
        }
        val ran = kubectl(listOf("patch", typeOf(target.resource.resource), target.name, "--type", type, "-p", patch.body) + namespaceOf(target))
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

    private fun namespaceOf(target: ObjectRef) = target.namespace?.let { listOf("--namespace", it) }.orEmpty()

    /** `configmaps`, `deployments.apps`: the resource kubectl resolves to the server's preferred version. */
    private fun typeOf(resource: GroupVersionResource) = if (resource.group.isEmpty()) resource.resource else "${resource.resource}.${resource.group}"

    class Ran(val exit: Int, val error: String, val output: String = "")

    private suspend fun kubectl(arguments: List<String>, input: String? = null): Ran = withContext(Dispatchers.IO) {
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

    private companion object {
        const val TIMEOUT_SECONDS = 60L
    }
}
