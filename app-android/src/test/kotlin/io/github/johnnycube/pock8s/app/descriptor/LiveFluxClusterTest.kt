package io.github.johnnycube.pock8s.app.descriptor

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertContains
import kotlin.test.assertFailsWith

/**
 * The live tests' cluster is refused by what its kubeconfig says before kubectl or the gateway runs: a context called
 * `k3d-pock8s-...` in a copied or edited kubeconfig may still point anywhere.
 */
class LiveFluxClusterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun kubeconfig(
        server: String = "https://127.0.0.1:6550",
        context: String = CONTEXT,
        cluster: String = "",
        user: String = "token: not-a-token",
    ) = folder.newFile().apply {
        writeText(
            """
            apiVersion: v1
            kind: Config
            clusters:
            - name: scratch
              cluster: {server: "$server", insecure-skip-tls-verify: true$cluster}
            users:
            - name: scratch
              user: {$user}
            contexts:
            - name: $context
              context: {cluster: scratch, user: scratch}
            current-context: $context

            """.trimIndent(),
        )
    }.path

    private fun refused(path: String, why: String, context: String = CONTEXT) = runBlocking {
        val cluster = LiveFluxCluster(path, context)
        val refusal = assertFailsWith<IllegalStateException>(why) { cluster.assumeCluster() }
        assertContains(refusal.message.orEmpty(), why)
        // Neither kubectl nor the gateway runs on a cluster the guard did not take.
        assertFailsWith<IllegalStateException>(why) { cluster.kubectl("version", "--client") }
        assertFailsWith<IllegalStateException>(why) { cluster.withSession { _, _, _ -> } }
        Unit
    }

    @Test
    fun aThrowawayClusterOnThisComputerIsTaken() = runBlocking {
        LiveFluxCluster(kubeconfig(), CONTEXT).assumeCluster()
        LiveFluxCluster(kubeconfig(server = "https://[::1]:6550"), CONTEXT).assumeCluster()
    }

    @Test
    fun aMatchingNameOnAnotherServerIsRefused() {
        for (server in listOf("https://192.0.2.10:6443", "https://198.51.100.20:6443", "https://k8s.example.com", "not a server")) {
            refused(kubeconfig(server = server), "loopback")
        }
    }

    /** The app's reader gives the address it understood, so what only looks like loopback must not become it on the way. */
    @Test
    fun aServerThatOnlyLooksLikeLoopbackIsRefused() {
        val servers = listOf(
            "https://127.0.0.1:6550@192.0.2.10", "https://127.0.0.1@192.0.2.10:6443", "https://127.0.0.1.example.com:6443",
            "https://192.0.2.10/127.0.0.1", "https://192.0.2.10#https://127.0.0.1:6550", "https://192.0.2.10?https://127.0.0.1:6550",
            "https://localhost:6550", "https://0.0.0.0:6550", "http://127.0.0.1:6550",
            "https://0x7f.1", "https://127.1:6550", "https://0177.0.0.1", "https://127.0.0.01", "https://2130706433:6550",
        )
        for (server in servers) refused(kubeconfig(server = server), "loopback")
    }

    @Test
    fun anotherContextIsRefusedOnThisComputerToo() {
        for (context in listOf("prod-eu-1", "k3d-other")) refused(kubeconfig(context = context), "k3d-pock8s-", context)
    }

    @Test
    fun aProxyUrlIsRefused() = refused(kubeconfig(cluster = ", proxy-url: \"http://192.0.2.9:3128\""), "proxy-url")

    @Test
    fun aPluginIsRefused() {
        val exec = "exec: {apiVersion: client.authentication.k8s.io/v1, command: pock8s-no-such-plugin, " +
            "args: [\"--server=https://198.51.100.7\"]}"
        refused(kubeconfig(user = exec), "plugin")
        refused(kubeconfig(user = "token: not-a-token, $exec"), "plugin")
        val login = "idp-issuer-url: \"https://login.example.com\", client-id: pock8s"
        for (provider in listOf("name: oidc", "name: gcp", "name: other", "name: oidc, config: {$login}")) {
            refused(kubeconfig(user = "auth-provider: {$provider}"), "plugin")
            refused(kubeconfig(user = "token: not-a-token, auth-provider: {$provider}"), "plugin")
        }
    }

    @Test
    fun aKubeconfigThatCannotBeReadOrIsNotThereIsRefused() {
        refused(folder.newFile().apply { writeText("not: [a kubeconfig") }.path, "kubeconfig")
        refused(folder.newFile().path, "kubeconfig")
        refused(kubeconfig(context = "k3d-pock8s-other"), "kubeconfig")
        refused(folder.root.resolve("gone").path, "kubeconfig")
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-scratch"
    }
}
