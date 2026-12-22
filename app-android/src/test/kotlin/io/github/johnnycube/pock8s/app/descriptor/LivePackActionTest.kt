package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.data.kube.ClientKeyManager
import io.github.johnnycube.pock8s.data.kube.EditMasking
import io.github.johnnycube.pock8s.data.kube.GatewayPorts
import io.github.johnnycube.pock8s.data.kube.KubeDescriptorTexts
import io.github.johnnycube.pock8s.data.kube.KubeGateway
import io.github.johnnycube.pock8s.data.kube.create
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.data.vault.PemKeys
import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.descriptors.DescriptorsRuntime
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.SecureRandomBytes
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorActionPreview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.X509KeyManager
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The Flux pack's Suspend and Resume of a Kustomization end to end with the real descriptor engine (A4b review, item 1):
 * the embedded pack renders the call, the domain vets, tiers and dry-runs it, the gate sends it through the gateway's
 * write channel, and the cluster holds the change. Only here are the engine and the gateway both on the classpath: data-kube
 * may not depend on `descriptors`.
 *
 * Against a cluster that serves Flux's CRDs and nothing of Flux else: a throwaway k3d with `flux install --export`'s CRDs
 * only, so nothing reconciles. `POCK8S_IT_KUBECONFIG` names its kubeconfig (never the default one) and
 * `POCK8S_IT_FLUX_CONTEXT` its context; skipped when either is unset. `kubectl`, always with both, only arranges, reads
 * back and cleans up the namespace `pock8s-it-flux`.
 */
class LivePackActionTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val context = System.getenv("POCK8S_IT_FLUX_CONTEXT").orEmpty()
    private val namespace = "pock8s-it-flux"
    private val sha256 = Sha256 { MessageDigest.getInstance("SHA-256").digest(it) }
    private var keyManager: X509KeyManager? = null

    @Test
    fun suspendAndResumeAKustomizationWithTheFluxPack() = runBlocking<Unit> {
        assumeTrue("POCK8S_IT_KUBECONFIG and POCK8S_IT_FLUX_CONTEXT are not set", path.isNotBlank() && context.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        // By name before anything is read or run: kubectl is never pointed at one of the owner's clusters.
        LiveClusterGuard.refusal(context, "")?.let { error("refused: $it") }
        val authority = TestWriteAuthority(sha256 = sha256)
        val random = SecureRandomBytes { count -> ByteArray(count).also(java.security.SecureRandom()::nextBytes) }
        val gateway = KubeGateway.create(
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
        try {
            withTimeout(5.minutes) {
                val preview = preview(gateway, file.readText())
                // And by the server the context names, whatever its name says.
                LiveClusterGuard.refusal(context, requireNotNull(preview.serverAddress).origin.host)?.let { error("refused: $it") }
                val credential = assertIs<ImportedCredential.ClientCertificate>(preview.credential)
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
                try {
                    kubectl("create", "namespace", namespace)
                    kubectl("apply", "-f", "-", input = KUSTOMIZATION.replace("NAMESPACE", namespace))
                    val session = gateway.sessionFactory.create(cluster)
                    try {
                        authority.clusters.save(cluster)
                        actions(authority, session, cluster.id)
                    } finally {
                        session.close()
                    }
                } finally {
                    kubectl("delete", "namespace", namespace, "--ignore-not-found", "--wait=false")
                }
            }
        } finally {
            gateway.close()
        }
    }

    private suspend fun actions(authority: TestWriteAuthority, session: ClusterSession, id: ClusterId) {
        val fakes = FakeClusterSessions()
        // The real session for every read and write: discovery, the object, the write channel.
        val sessions = object : ClusterSessions by fakes {
            override suspend fun open(id: ClusterId): Outcome<ClusterSession> = Outcome.Success(session)
        }
        val runtime = DescriptorsRuntime()
        LoadDescriptors(KubeDescriptorTexts(), BuiltInPacks(), runtime)()
        val log = FakeActionLogStore()
        val prepare = PrepareDescriptorAction(sessions, runtime, Clock.System, BuiltInPacks(), sha256)
        val preview = PreviewDescriptorAction(
            authority.previewWrite(authority.clusters, sessions, log, Clock.System, SequentialIds()),
            PlanWrite(authority.clusters, authority.guard),
            authority.guard,
        )
        val run =
            RunDescriptorAction(authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds()), authority.guard)
        val ref = ObjectRef(KIND, namespace, "web")
        val uid = kubectl("get", "kustomizations.kustomize.toolkit.fluxcd.io", "web", "-n", namespace, "-o", "jsonpath={.metadata.uid}")

        for ((action, expected) in listOf("suspend" to "true", "resume" to "false")) {
            // The engine reads the object as the cluster holds it now: Resume is offered once the suspend arrived.
            val prepared = eventually("$action offered") {
                (prepare(id, ref, action) as? DescriptorActionPreparation.Ready)?.action
            }
            val body = checkNotNull(prepared.call.body)
            assertEquals("""{"spec":{"suspend":$expected},"metadata":{"uid":"$uid"}}""", body, "the engine's exact call")
            val ready = assertIs<DescriptorActionPreview.Ready>(preview(id, prepared), action)
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier, "Flux stays T3")
            assertIs<Friction.TypedConfirmation>(ready.friction)
            assertEquals(WriteProgress.Finished(WriteResult.Accepted()), run(id, ready, Confirmation.Typed("web")).last(), action)
            assertEquals(expected, suspendField(), action)
        }
        assertTrue(log.entries.all { it.origin?.startsWith("flux pack: flux-kustomization/") != false })
        assertEquals(setOf("suspend", "resume"), log.entries.mapNotNull { it.origin?.substringAfter('/')?.substringBefore(' ') }.toSet())

        // After a lock the send is refused and the dry run asked again: nothing reaches the server.
        val reconcile = assertIs<DescriptorActionPreparation.Ready>(prepare(id, ref, "reconcile")).action
        val again = assertIs<DescriptorActionPreview.Ready>(preview(id, reconcile))
        authority.window.closeAll()
        assertEquals(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN), run(id, again, Confirmation.Typed("web")).last())
        assertEquals("", kubectl("get", "kustomizations.kustomize.toolkit.fluxcd.io", "web", "-n", namespace, "-o", REQUESTED_AT))
    }

    private fun suspendField() = kubectl(
        "get",
        "kustomizations.kustomize.toolkit.fluxcd.io",
        "web",
        "-n",
        namespace,
        "-o",
        "jsonpath={.spec.suspend}",
    )

    private suspend fun <T : Any> eventually(what: String, probe: suspend () -> T?): T {
        repeat(ATTEMPTS) {
            probe()?.let { return it }
            delay(POLL_MILLIS)
        }
        fail("not seen: $what")
    }

    /** `kubectl` on the test's kubeconfig and context only, never another. */
    private fun kubectl(vararg args: String, input: String? = null): String {
        val process = ProcessBuilder(listOf("kubectl", "--kubeconfig", path, "--context", context) + args)
            .redirectErrorStream(false)
            .start()
        process.outputStream.use { stream -> input?.let { stream.write(it.encodeToByteArray()) } }
        val out = process.inputStream.bufferedReader().readText()
        val err = process.errorStream.bufferedReader().readText()
        check(process.waitFor(60, TimeUnit.SECONDS)) { "kubectl ${args.first()} did not finish" }
        check(process.exitValue() == 0) { "kubectl ${args.joinToString(" ")} failed: $err" }
        return out.trim()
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

    private companion object {
        const val POLL_MILLIS = 500L
        const val ATTEMPTS = 40
        const val REQUESTED_AT = "jsonpath={.metadata.annotations.reconcile\\.fluxcd\\.io/requestedAt}"
        val MISSING = io.github.johnnycube.pock8s.domain.model.KubeFailure.Unexpected("no client key")
        val KIND = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")

        /** Flux's required fields only; no controller runs, so nothing reconciles it. */
        val KUSTOMIZATION = """
            {"apiVersion":"kustomize.toolkit.fluxcd.io/v1","kind":"Kustomization","metadata":{"name":"web","namespace":"NAMESPACE"},
             "spec":{"interval":"10m","path":"./","prune":false,"suspend":false,"sourceRef":{"kind":"GitRepository","name":"web"}}}
        """.trimIndent()
    }
}
