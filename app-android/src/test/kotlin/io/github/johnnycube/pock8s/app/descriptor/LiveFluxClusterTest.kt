package io.github.johnnycube.pock8s.app.descriptor

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertContains
import kotlin.test.assertFailsWith

/**
 * The live pack tests' cluster is refused by the server its kubeconfig names before kubectl runs (A5 review, F1): a
 * context called `k3d-...` in a copied or edited kubeconfig may still point at one of the owner's clusters.
 */
class LiveFluxClusterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun kubeconfig(server: String) = folder.newFile().apply {
        writeText(
            """
            apiVersion: v1
            kind: Config
            clusters:
            - name: scratch
              cluster: {server: "$server", insecure-skip-tls-verify: true}
            users:
            - name: scratch
              user: {token: not-a-token}
            contexts:
            - name: k3d-pock8s-scratch
              context: {cluster: scratch, user: scratch}
            current-context: k3d-pock8s-scratch

            """.trimIndent(),
        )
    }

    @Test
    fun aK3dNameOnTheOwnersServerIsRefusedBeforeKubectlRuns() = runBlocking {
        for (server in listOf("https://192.168.11.10:6443", "https://192.168.10.20:6443")) {
            val cluster = LiveFluxCluster(kubeconfig(server).path, "k3d-pock8s-scratch")
            val refused = assertFailsWith<IllegalStateException>(server) { cluster.assumeCluster() }
            assertContains(refused.message.orEmpty(), "on the owner's network", message = server)
            // Neither kubectl nor the gateway runs on a cluster the guard did not take.
            assertFailsWith<IllegalStateException>(server) { cluster.kubectl("delete", "namespace", "-l", "pock8s-it=packs") }
            assertFailsWith<IllegalStateException>(server) { cluster.withSession { _, _, _ -> } }
        }
    }

    @Test
    fun aThrowawayK3dServerIsTaken() = runBlocking {
        LiveFluxCluster(kubeconfig("https://0.0.0.0:6550").path, "k3d-pock8s-scratch").assumeCluster()
    }
}
