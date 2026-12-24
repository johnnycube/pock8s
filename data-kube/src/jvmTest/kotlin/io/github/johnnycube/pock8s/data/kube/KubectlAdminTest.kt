package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.testing.LiveClusterGuard
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The live tests' admin goes to a throwaway cluster on this computer and nowhere else: before its first kubectl call it
 * reads the kubeconfig and has [LiveClusterGuard] take the context. No cluster and no kubectl are needed: a refused
 * kubeconfig never reaches kubectl. The rule itself is tested beside the guard; here is what a real kubeconfig makes of it.
 */
class KubectlAdminTest {
    private val files = mutableListOf<File>()

    private fun file(text: String): File = File.createTempFile("pock8s-it-kubeconfig", ".yaml").also {
        files += it
        it.writeText(text)
    }

    @AfterTest
    fun tearDown() {
        files.forEach { it.delete() }
    }

    private fun kubeconfig(
        server: String,
        context: String = CONTEXT,
        cluster: String = "",
        user: String = "token: not-a-token",
        userName: String = "admin",
    ) = """
        apiVersion: v1
        kind: Config
        clusters:
        - name: test
          cluster: {server: "$server"$cluster}
        users:
        - name: admin
          user: {$user}
        contexts:
        - name: $context
          context: {cluster: test, user: $userName}
        current-context: $context
    """.trimIndent()

    /** Refused at the admin's first call, which never reaches kubectl. */
    private fun refused(text: String, context: String = CONTEXT): String {
        val admin = KubectlAdmin(file(text).path, context)
        val refusal = assertFailsWith<IllegalStateException>(text) { runBlocking { admin.run("version", "--client") } }
        return refusal.message.orEmpty().also { assertTrue(it.startsWith("refused: "), it) }
    }

    @Test
    fun aThrowawayClusterOnThisComputerIsTaken() {
        for (server in listOf("https://127.0.0.1:6443", "https://[::1]:6443")) {
            for (context in listOf(CONTEXT, "k3d-pock8s-packs")) {
                val text = kubeconfig(server, context)
                assertEquals(text, KubectlAdmin.taken(file(text).path, context))
            }
        }
    }

    @Test
    fun anotherServerIsRefusedWhateverTheContextIsCalled() {
        for (server in listOf("https://192.0.2.10:6443", "https://k8s.example.com:6443", "https://127.0.0.1.example.com:6443")) {
            assertTrue("loopback" in refused(kubeconfig(server)), server)
        }
    }

    @Test
    fun anotherContextIsRefusedOnThisComputerToo() {
        for (context in listOf("prod-eu-1", "k3d-other", "kind-pock8s-test", "admin@k3d-pock8s-test")) {
            refused(kubeconfig("https://127.0.0.1:1", context), context)
        }
    }

    /** kubectl sends through a cluster's `proxy-url` whatever its server, so a loopback server behind one is refused. */
    @Test
    fun aClusterBehindAProxyUrlIsRefused() {
        assertTrue("proxy-url" in refused(kubeconfig("https://127.0.0.1:1", cluster = ", proxy-url: \"http://192.0.2.9:3128\"")))
    }

    /** kubectl runs a user's exec plugin, a program that may log in anywhere, whatever the server. */
    @Test
    fun aUserWithAPluginIsRefused() {
        val exec = "exec: {apiVersion: client.authentication.k8s.io/v1, command: pock8s-no-such-plugin, interactiveMode: Never, " +
            "args: [\"--server=https://198.51.100.7\"]}"
        assertTrue("plugin" in refused(kubeconfig("https://127.0.0.1:1", user = exec)))
        assertTrue("plugin" in refused(kubeconfig("https://127.0.0.1:1", user = "token: not-a-token, $exec")))
        val provider = "auth-provider: {name: oidc, config: {idp-issuer-url: \"https://login.example.com\"}}"
        assertTrue("plugin" in refused(kubeconfig("https://127.0.0.1:1", user = provider)))
    }

    @Test
    fun whatTheKubeconfigDoesNotNameIsRefused() {
        refused(kubeconfig("https://127.0.0.1:1", context = "k3d-pock8s-other"))
        refused(kubeconfig("https://127.0.0.1:1", userName = "nobody"))
        refused("apiVersion: v1\nkind: Config\ncontexts:\n- name: $CONTEXT\n  context: {cluster: gone, user: gone}\n")
        refused("")
    }

    /** The context the test names is judged, whatever the file's `current-context` is: every call names it too. */
    @Test
    fun theCurrentContextOfTheFileCountsForNothing() {
        fun two(server: String, other: String, current: String) = """
            apiVersion: v1
            kind: Config
            clusters:
            - name: test
              cluster: {server: "$server"}
            - name: other
              cluster: {server: "$other"}
            users:
            - name: admin
              user: {token: not-a-token}
            contexts:
            - name: $CONTEXT
              context: {cluster: test, user: admin}
            - name: $current
              context: {cluster: other, user: admin}
            current-context: $current
        """.trimIndent()
        val here = "https://127.0.0.1:1"
        val elsewhere = "https://192.0.2.10:6443"
        assertTrue("loopback" in refused(two(server = elsewhere, other = here, current = "k3d-pock8s-other")))
        val taken = two(server = here, other = elsewhere, current = "prod-eu-1")
        assertEquals(taken, KubectlAdmin.taken(file(taken).path, CONTEXT))
        refused(taken, "prod-eu-1")
    }

    /** Neither the refusal of a file that does not parse nor its cause repeats the file, which holds credentials. */
    @Test
    fun aFileThatDoesNotParseIsRefusedWithoutItsText() {
        assertFalse("hunter2" in refused("token: hunter2\nnot: [a kubeconfig"))
        // Two servers in one cluster: kubectl would take the last one, silently.
        refused(kubeconfig("https://127.0.0.1:1", cluster = ", server: \"https://192.0.2.10:6443\""))
    }

    @Test
    fun aFileThatIsNotThereIsRefused() {
        val gone = file("").also { it.delete() }
        val admin = KubectlAdmin(gone.path, CONTEXT)
        assertFailsWith<IllegalStateException> { runBlocking { admin.run("version", "--client") } }
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
    }
}
