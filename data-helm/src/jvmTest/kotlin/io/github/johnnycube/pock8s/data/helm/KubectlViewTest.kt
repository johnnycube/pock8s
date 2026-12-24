package io.github.johnnycube.pock8s.data.helm

import io.github.johnnycube.pock8s.domain.testing.LiveClusterGuard
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Helm live test's cluster as kubectl prints its kubeconfig: only a throwaway one on this computer is taken. */
class KubectlViewTest {
    private fun view(server: String = "https://127.0.0.1:6550", cluster: String = "", user: String = "", userName: String = "admin") = """
        {"kind": "Config", "apiVersion": "v1", "preferences": {}, "current-context": "$CONTEXT",
         "clusters": [{"name": "test", "cluster": {"server": "$server", "certificate-authority-data": "DATA+OMITTED"$cluster}}],
         "users": [{"name": "admin", "user": {"client-certificate-data": "DATA+OMITTED"$user}}],
         "contexts": [{"name": "$CONTEXT", "context": {"cluster": "test", "user": "$userName"}}]}
    """.trimIndent()

    private fun refusal(json: String, context: String = CONTEXT) = LiveClusterGuard.refusal(context, KubectlView.target(json, context))

    @Test
    fun aThrowawayClusterOnThisComputerIsTaken() = assertNull(refusal(view()))

    @Test
    fun everythingElseIsRefused() {
        assertTrue("loopback" in refusal(view(server = "https://192.0.2.10:6443")).orEmpty())
        assertTrue("proxy-url" in refusal(view(cluster = ", \"proxy-url\": \"http://192.0.2.9:3128\"")).orEmpty())
        assertTrue("plugin" in refusal(view(user = ", \"exec\": {\"command\": \"login\"}")).orEmpty())
        assertTrue("plugin" in refusal(view(user = ", \"auth-provider\": {\"name\": \"oidc\"}")).orEmpty())
        assertNotNull(refusal(view(userName = "nobody")))
        assertNotNull(refusal(view(), "k3d-pock8s-other"))
        // What kubectl prints for an empty file.
        assertNotNull(refusal("""{"kind":"Config","apiVersion":"v1","clusters":null,"users":null,"contexts":null,"current-context":""}"""))
        assertFails { KubectlView.target("error: no such file", CONTEXT) }
    }

    /** kubectl warns on its error stream, of a kubeconfig others can read for example; the cluster is taken all the same. */
    @Test
    fun aWarningOfKubectlIsNoPartOfItsAnswer() {
        val folder = Files.createTempDirectory("pock8s-kubectl").toFile()
        try {
            folder.resolve("view.json").writeText(view())
            val kubectl = folder.resolve("kubectl.sh").apply {
                writeText("echo 'WARNING: the file is group-readable' >&2\ncat '${folder.path}/view.json'\n")
            }
            assertNull(refusal(KubectlView.json("unused", listOf("sh", kubectl.path))))
            kubectl.writeText("cat '${folder.path}/view.json'\nexit 1\n")
            assertFails { KubectlView.json("unused", listOf("sh", kubectl.path)) }
        } finally {
            folder.deleteRecursively()
        }
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
    }
}
