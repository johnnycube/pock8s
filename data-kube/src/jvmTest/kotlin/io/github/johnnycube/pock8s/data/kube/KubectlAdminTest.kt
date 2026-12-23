package io.github.johnnycube.pock8s.data.kube

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The live tests' admin writes only to a cluster on this computer (B1 review): before its first kubectl call it reads the
 * kubeconfig and refuses a context whose server is not a loopback address (or 0.0.0.0 as k3d writes it). No cluster and
 * no kubectl are needed: a refused kubeconfig never reaches kubectl.
 */
class KubectlAdminTest {
    private fun kubeconfig(server: String, context: String = CONTEXT, proxy: String? = null) = """
        apiVersion: v1
        kind: Config
        clusters:
        - name: test
          cluster:
            server: $server${proxy?.let { "\n            proxy-url: $it" }.orEmpty()}
        users:
        - name: admin
          user:
            token: not-a-token
        contexts:
        - name: $context
          context:
            cluster: test
            user: admin
        current-context: $context
    """.trimIndent()

    @Test
    fun aClusterOnThisComputerPasses() {
        for (server in listOf("https://127.0.0.1:6443", "https://0.0.0.0:41234", "https://localhost:6443", "https://[::1]:6443")) {
            KubectlAdmin.requireLoopback(kubeconfig(server), CONTEXT)
        }
    }

    @Test
    fun anotherHostIsRefusedBeforeAnyKubectlCall() {
        val elsewhere = listOf(
            "https://10.0.0.5:6443",
            "https://k8s.example.com:6443",
            "https://127.0.0.1.example.com:6443",
            "https://192.168.1.10",
        )
        for (server in elsewhere) {
            val refused = assertFailsWith<IllegalStateException>(server) { KubectlAdmin.requireLoopback(kubeconfig(server), CONTEXT) }
            assertTrue("not on this computer" in refused.message.orEmpty(), refused.message)
        }
        val file = File.createTempFile("pock8s-it-kubeconfig", ".yaml").apply { deleteOnExit() }
        file.writeText(kubeconfig("https://10.0.0.5:6443"))
        // The admin refuses at its first call, before kubectl runs (none needs to be installed for this test).
        val admin = KubectlAdmin(file.path, CONTEXT)
        assertFailsWith<IllegalStateException> { runBlocking { admin.run("get", "namespaces") } }
        file.delete()
    }

    /** kubectl sends through a cluster's `proxy-url` whatever its server, so a loopback server behind one is refused. */
    @Test
    fun aClusterBehindAProxyUrlIsRefused() {
        val refused = assertFailsWith<IllegalStateException> {
            KubectlAdmin.requireLoopback(kubeconfig("https://127.0.0.1:6443", proxy = "http://10.0.0.9:3128"), CONTEXT)
        }
        assertTrue("proxy-url" in refused.message.orEmpty(), refused.message)
    }

    @Test
    fun aMissingContextOrServerIsRefused() {
        val other = assertFailsWith<IllegalStateException> {
            KubectlAdmin.requireLoopback(kubeconfig("https://127.0.0.1:6443", "other"), CONTEXT)
        }
        assertEquals("the kubeconfig has no context $CONTEXT", other.message)
        assertFailsWith<Exception> { KubectlAdmin.requireLoopback("not: [a kubeconfig", CONTEXT) }
    }

    /**
     * The owner's own clusters are refused by name before any kubectl call (review F3): `k3d-other` runs on this
     * computer too, so the loopback check alone lets it through.
     */
    @Test
    fun theOwnersClustersAreRefusedByName() {
        for (context in listOf("admin@prod", "branch", "oidc@prod", "oidc@branch", "k3d-other", "other")) {
            val refused = assertFailsWith<IllegalStateException>(context) { KubectlAdmin.requireThrowaway(context) }
            assertTrue("owner" in refused.message.orEmpty(), refused.message)
        }
        KubectlAdmin.requireThrowaway(CONTEXT)
        val file = File.createTempFile("pock8s-it-kubeconfig", ".yaml").apply { deleteOnExit() }
        file.writeText(kubeconfig("https://0.0.0.0:41234", "k3d-other"))
        val admin = KubectlAdmin(file.path, "k3d-other")
        assertFailsWith<IllegalStateException> { runBlocking { admin.run("get", "namespaces") } }
        file.delete()
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
    }
}
