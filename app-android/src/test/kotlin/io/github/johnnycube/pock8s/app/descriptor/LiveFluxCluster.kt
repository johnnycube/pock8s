package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.data.kube.ClientKeyManager
import io.github.johnnycube.pock8s.data.kube.EditMasking
import io.github.johnnycube.pock8s.data.kube.GatewayPorts
import io.github.johnnycube.pock8s.data.kube.KubeGateway
import io.github.johnnycube.pock8s.data.kube.create
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.data.vault.PemKeys
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.SecureRandomBytes
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.delay
import org.junit.Assume.assumeTrue
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.X509KeyManager
import kotlin.test.fail

/**
 * A throwaway k3d cluster with Flux, for the live tests of the app's packs ([LivePackActionTest], [LivePacksTest]): the real
 * gateway with its write channel, a [TestWriteAuthority] over it, and `kubectl` on the same kubeconfig and context only.
 *
 * `POCK8S_IT_KUBECONFIG` names the kubeconfig (never the default one), `POCK8S_IT_FLUX_CONTEXT` its context; a test is
 * skipped when either is unset. [assumeCluster] has [LiveClusterGuard] refuse the context by its name and by the server
 * the kubeconfig names for it, before kubectl or the gateway ever contacts it: [kubectl] and [withSession] refuse to run
 * until [assumeCluster] took the cluster.
 */
internal class LiveFluxCluster(
    val path: String = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty(),
    val context: String = System.getenv("POCK8S_IT_FLUX_CONTEXT").orEmpty(),
) {
    val sha256 = Sha256 { MessageDigest.getInstance("SHA-256").digest(it) }
    private var keyManager: X509KeyManager? = null
    private var taken = false

    /**
     * Skips the test without a cluster, and refuses one a live test may not touch: by the context's name, then by the
     * server the kubeconfig names for it, read from the file only. A `k3d-` name on a copied or edited kubeconfig proves
     * nothing, so nothing is sent to any server before both checks passed.
     */
    suspend fun assumeCluster() {
        assumeTrue("POCK8S_IT_KUBECONFIG or the context of the pack's live test is not set", path.isNotBlank() && context.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        // By name before the file is even read.
        LiveClusterGuard.refusal(context, "")?.let { error("refused: $it") }
        val gateway = gateway(TestWriteAuthority(sha256 = sha256))
        val host = try {
            requireNotNull(preview(gateway, file.readText()).serverAddress) { "$context names no server" }.origin.host
        } finally {
            gateway.close()
        }
        LiveClusterGuard.refusal(context, host)?.let { error("refused: $it") }
        taken = true
    }

    /**
     * Runs [block] with a session of the real gateway on the cluster, as a lab cluster whose writes are open, and the
     * [TestWriteAuthority] that guards them. The session and the gateway are closed after.
     */
    suspend fun <T> withSession(block: suspend (TestWriteAuthority, ClusterSession, ClusterId) -> T): T {
        check(taken) { NOT_TAKEN }
        val authority = TestWriteAuthority(sha256 = sha256)
        val gateway = gateway(authority)
        try {
            val preview = preview(gateway, File(path).readText())
            // Again, by the server the context names now, whatever its name says.
            LiveClusterGuard.refusal(context, requireNotNull(preview.serverAddress).origin.host)?.let { error("refused: $it") }
            val credential = preview.credential as? ImportedCredential.ClientCertificate ?: fail("no client certificate in $context")
            keyManager = keyManagerOf(credential)
            val cluster = Fixtures.cluster(
                id = "it",
                name = "lab-it",
                code = "LAB",
                environment = Environment.LAB,
                writePolicy = WritePolicy.OPEN,
                endpoint = pinnedEndpoint(gateway, preview),
                auth = AuthRef.ClientCertificate(VaultRef.forCluster(ClusterId("it"), VaultRef.Purpose.CLIENT_CERTIFICATE)),
            )
            val session = gateway.sessionFactory.create(cluster)
            try {
                authority.clusters.save(cluster)
                return block(authority, session, cluster.id)
            } finally {
                session.close()
            }
        } finally {
            gateway.close()
        }
    }

    /** `kubectl` on the test's kubeconfig and context only, never another. */
    fun kubectl(vararg args: String, input: String? = null): String {
        check(taken) { NOT_TAKEN }
        val process = ProcessBuilder(listOf("kubectl", "--kubeconfig", path, "--context", context) + args)
            .redirectErrorStream(false)
            .start()
        process.outputStream.use { stream -> input?.let { stream.write(it.encodeToByteArray()) } }
        val out = process.inputStream.bufferedReader().readText()
        val err = process.errorStream.bufferedReader().readText()
        check(process.waitFor(KUBECTL_SECONDS, TimeUnit.SECONDS)) { "kubectl ${args.first()} did not finish" }
        check(process.exitValue() == 0) { "kubectl ${args.joinToString(" ")} failed: $err" }
        return out.trim()
    }

    private fun gateway(authority: TestWriteAuthority): KubeGateway {
        val random = SecureRandomBytes { count -> ByteArray(count).also(java.security.SecureRandom()::nextBytes) }
        return KubeGateway.create(
            GatewayPorts(
                FakeCredentialVault(),
                FakeIdentityRepository(),
                FakeIdentityConsentStore(),
                FakeClusterRepository(),
                FakeLoginBrowser(),
            ),
            clientKeys = { _ -> keyManager?.let { Outcome.Success(ClientKeyManager("pock8s-it", it)) } ?: Outcome.Failure(MISSING) },
            channels = KubeWriteChannels.forTests(authority.guard),
            masking = EditMasking(MaskFingerprints(sha256, random), random),
            reveals = authority.secretReveals,
        )
    }

    private suspend fun preview(gateway: KubeGateway, text: String): ContextPreview {
        val read = (gateway.kubeconfigReader.read(KubeconfigSource(SecretValue(text))) as Outcome.Success).value
        return read.contexts.single { it.contextName == context }
    }

    private suspend fun pinnedEndpoint(gateway: KubeGateway, context: ContextPreview): Endpoint {
        val address = requireNotNull(context.serverAddress)
        val local = (ServerAddress.parse("https://127.0.0.1:${address.origin.port}") as ServerAddress.Parsed.Valid).address
        val endpoint = Endpoint(local, TlsMode.Verified(TrustRoots.CustomCa(requireNotNull(context.tls.caPem))))
        val probed = when (val result = gateway.connectionProbe.probe(endpoint)) {
            is Outcome.Success -> result.value
            is Outcome.Failure -> fail("probe failed: ${result.failure}")
        }
        return endpoint.withPin(probed.caFingerprint)
    }

    private fun keyManagerOf(credential: ImportedCredential.ClientCertificate): X509KeyManager {
        val chain = PemKeys.certificates(credential.certificatePem)
        val key = PemKeys.privateKey(credential.privateKeyPem.reveal())
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("client", key, CharArray(0), chain.toTypedArray())
        }
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        return factory.keyManagers.filterIsInstance<X509KeyManager>().single()
    }

    companion object {
        private const val KUBECTL_SECONDS = 60L
        private const val POLL_MILLIS = 500L
        private val MISSING = KubeFailure.Unexpected("no client key")
        private const val NOT_TAKEN = "assumeCluster first: nothing runs on a cluster the guard has not taken"

        /** [probe] until it gives a value, at most [attempts] times half a second apart. */
        suspend fun <T : Any> eventually(what: String, attempts: Int = 40, probe: suspend () -> T?): T {
            repeat(attempts) {
                probe()?.let { return it }
                delay(POLL_MILLIS)
            }
            fail("not seen: $what")
        }
    }
}
