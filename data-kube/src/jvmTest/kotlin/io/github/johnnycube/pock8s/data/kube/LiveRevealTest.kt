package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealSecretValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetAddress
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The reveal of a Secret's value (M4-12 step R2) against the throwaway k3d cluster `pock8s-test` named by
 * `POCK8S_IT_KUBECONFIG`, as [LiveManifestTest] reaches it: skipped when the variable is unset, never the default
 * kubeconfig, only the context of that cluster, kubectl on the path for the setup ([KubectlAdmin], which refuses a
 * context whose server is not on this computer). Each test works in a namespace of its own, `POCK8S_IT_NAMESPACE_PREFIX`
 * (default `pock8s-it-`) plus `rv-` and its subject, labelled `pock8s-it=<suite>` and deleted at the end; the first test
 * of a run sweeps what a killed run left ([KubectlAdmin.sweep]). Leak checks read the texts ([textsOf]), never
 * `toString`, which hides the server's words.
 *
 * The pipeline is the app's: a passed prompt's proof ([FakeReauthProofVerifier], the one fake: the system's prompt needs a
 * device), the reveal authority's `OpenSecretReveal`, `RevealSecretValue` and the gateway's session with its
 * `SecretValuePort` on kube-kmp's client, through a [CapturingProxy] in front of the cluster that records every request.
 * Every value is fake test data.
 */
class LiveRevealTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val prefix = "$SUITE-"

    private val admin = KubectlAdmin(path, CONTEXT)
    private val vault = FakeCredentialVault()
    private val closing = Collections.synchronizedList(mutableListOf<suspend () -> Unit>())

    @AfterTest
    fun tearDown() {
        runBlocking {
            for (step in closing.toList().asReversed()) {
                try {
                    step()
                } catch (_: Exception) {
                    // Best effort: the next step still runs.
                }
            }
        }
    }

    private fun live(block: suspend CoroutineScope.() -> Unit) = runBlocking<Unit> { withTimeout(4.minutes) { block() } }

    private suspend fun cluster(): Pair<String, String> {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        val reader = gatewayFor(TestWriteAuthority(sha256 = SHA256)).kubeconfigReader
        val preview = (reader.read(KubeconfigSource(SecretValue(file.readText()))) as Outcome.Success).value
        val context = preview.contexts.single { it.contextName == CONTEXT }
        return "https://127.0.0.1:${requireNotNull(context.serverAddress).origin.port}" to requireNotNull(context.tls.caPem)
    }

    private fun gatewayFor(authority: TestWriteAuthority): KubeGateway = KubeGateway.create(
        GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
        clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
        channels = KubeWriteChannels.forTests(authority.guard),
        masking = KubeFixtures.editMasking(),
        reveals = authority.secretReveals,
    ).also { gateway -> closing += { gateway.close() } }

    /** One namespace, the proxy in front of the cluster, and the reveal's pipeline on the gateway of [authority]. */
    private inner class Rig(val namespace: String) {
        val verifier = FakeReauthProofVerifier()
        val authority = TestWriteAuthority(verifier = verifier, sha256 = SHA256)
        val gateway = gatewayFor(authority)
        val sessions = LiveSessions()
        val log = FakeSecurityLog()
        val reveal: RevealSecretValue = authority.revealSecretValue(sessions, log, Clock.System)
        lateinit var proxy: CapturingProxy
        private lateinit var endpoint: Endpoint

        suspend fun start(): Rig {
            val (origin, caPem) = cluster()
            if (swept.compareAndSet(false, true)) admin.sweep(SUITE)
            admin.applyAny(
                """{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace","labels":{${KubectlAdmin.itLabel(SUITE)}}}}""",
            )
            closing += { admin.run("delete", "namespace", namespace, "--ignore-not-found", "--wait=false") }
            proxy = CapturingProxy(origin, caPem)
            val root = HeldCertificate.Builder().certificateAuthority(0).commonName("pock8s-r2-proxy-ca").ecdsa256().build()
            val leaf = HeldCertificate.Builder().commonName("127.0.0.1").addSubjectAlternativeName("127.0.0.1")
                .signedBy(root).ecdsa256().build()
            val server = MockWebServer().apply {
                useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, root.certificate).build().sslSocketFactory())
                dispatcher = proxy
                start(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0)
            }
            closing += {
                server.close()
                proxy.close()
            }
            endpoint = Endpoint(address("https://127.0.0.1:${server.port}"), TlsMode.Verified(TrustRoots.CustomCa(root.certificatePem())))
            return this
        }

        /** A service account of this namespace with [rules] in a Role of its own, and a token of it. */
        suspend fun account(name: String, rules: String): String {
            admin.applyAny("""{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"$name","namespace":"$namespace"}}""")
            admin.applyAny(
                """{"apiVersion":"$RBAC/v1","kind":"Role","metadata":{"name":"$name","namespace":"$namespace"},"rules":$rules}""",
            )
            admin.applyAny(
                """{"apiVersion":"$RBAC/v1","kind":"RoleBinding","metadata":{"name":"$name","namespace":"$namespace"},""" +
                    """"roleRef":{"apiGroup":"$RBAC","kind":"Role","name":"$name"},""" +
                    """"subjects":[{"kind":"ServiceAccount","name":"$name","namespace":"$namespace"}]}""",
            )
            return admin.token(namespace, name)
        }

        /** A Lab registration of the proxied server with [token], saved and with a live session. */
        suspend fun register(id: String, token: String): ClusterConfig {
            val tokenRef = VaultRef.forCluster(ClusterId(id), VaultRef.Purpose.TOKEN)
            vault.entries[tokenRef] = VaultSecret.BearerToken(SecretValue(token))
            val config = Fixtures.cluster(id, "lab-$id", "LAB", Environment.LAB, WritePolicy.OPEN, endpoint, AuthRef.Token(tokenRef))
            authority.clusters.save(config)
            val session = gateway.sessionFactory.create(config)
            closing += { session.close() }
            sessions.put(config.id, session)
            return config
        }

        /** The Secret [name] with [password] under `data.password`, made by kubectl; its uid. */
        suspend fun secret(name: String, password: String): String {
            admin.applyAny(
                """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"$name","namespace":"$namespace"},"type":"Opaque",""" +
                    """"data":{"password":"${b64(password)}"}}""",
            )
            return uid(name)
        }

        suspend fun uid(name: String): String = admin.run("get", "secret", name, "--namespace", namespace, "-o", "jsonpath={.metadata.uid}")
            .also { check(it.exit == 0) { "kubectl get secret failed" } }.output.trim()

        /** `data.password` as kubectl reads it, as stored (base64). */
        suspend fun kubectlPassword(name: String): String =
            admin.run("get", "secret", name, "--namespace", namespace, "-o", "jsonpath={.data.password}")
                .also { check(it.exit == 0) { "kubectl get secret failed" } }.output.trim()

        fun ref(name: String) = ObjectRef(GroupKind.SECRET, namespace = namespace, name = name)

        /** A passed prompt for [name] with [uid] on [cluster], and the grant the authority opens on it. */
        suspend fun open(cluster: ClusterConfig, name: String, uid: String, on: TestWriteAuthority = authority): RevealGrant {
            val verifier = on.verifier as FakeReauthProofVerifier
            val proof = verifier.issue(ReauthPurpose.RevealSecretValues(cluster.id, ref(name), uid))
            return assertIs<RevealOpening.Opened>(on.openSecretReveal(cluster.id, ref(name), uid, proof), "open").grant
        }

        /** Requests for the Secret [name] that reached the proxy (and so the cluster). */
        fun secretGets(name: String): List<String> = proxy.requests().filter { it == "GET /api/v1/namespaces/$namespace/secrets/$name" }
    }

    private fun shown(read: SecretValueRead, rig: Rig): SecretValueRead.Shown =
        assertIs<SecretValueRead.Shown>(read, "$read after ${rig.proxy.requests()}")

    private suspend fun rig(subject: String): Rig = Rig(prefix + subject).start()

    /** Design 12 R2 live 1: the value through the real gateway is the one kubectl reads, once logged, and Hide ends it. */
    @Test
    fun theValueShownIsTheOneKubectlReads() = live {
        val rig = rig("value")
        val cluster = rig.register("rv-value", rig.account("reader", READ_SECRETS))
        val uid = rig.secret("db", "FAKE-live-reveal-one")
        val grant = rig.open(cluster, "db", uid)

        val read = shown(rig.reveal(grant, PASSWORD), rig)
        assertEquals(rig.kubectlPassword("db"), read.value.text(), "the value as stored, as kubectl reads it")
        assertEquals("FAKE-live-reveal-one", read.value.utf8())
        assertEquals(1, rig.secretGets("db").size, "one GET of the Secret for one tap")
        assertEquals(listOf(SecurityEventKind.SECRET_VALUES_SHOWN), rig.log.events.map { it.kind })
        assertEquals("${rig.namespace}/db", rig.log.events.single().detail)
        assertTrue(rig.log.events.flatMap(::textsOf).none { "FAKE-live-reveal-one" in it }, "no value in the security log")

        grant.end()
        assertEquals(null, read.value.text(), "gone at Hide")
        assertIs<SecretValueRead.Ended>(rig.reveal(grant, PASSWORD))
        assertEquals(1, rig.secretGets("db").size, "nothing sent after Hide")
    }

    /** Design 12 R2 live 2: a grant of a second authority reaches no GET, through either use case. */
    @Test
    fun aSecondAuthoritysGrantSendsNoRequest() = live {
        val rig = rig("second")
        val cluster = rig.register("rv-second", rig.account("reader", READ_SECRETS))
        val uid = rig.secret("db", "FAKE-live-reveal-two")
        val other = TestWriteAuthority(verifier = FakeReauthProofVerifier(), sha256 = SHA256)
        other.clusters.save(cluster)
        val foreign = rig.open(cluster, "db", uid, on = other)

        assertIs<SecretValueRead.Refused>(rig.reveal(foreign, PASSWORD), "this authority's use case")
        assertIs<SecretValueRead.Refused>(
            other.revealSecretValue(rig.sessions, FakeSecurityLog(), Clock.System)(foreign, PASSWORD),
            "the gateway",
        )
        assertTrue(rig.secretGets("db").isEmpty(), "no GET of the Secret reached the cluster: ${rig.proxy.requests()}")
    }

    /** Design 12 R2 live 3: a value rotated by kubectl is read new on the next tap, and differs from the page's mask. */
    @Test
    fun aRotatedValueShowsAsChanged() = live {
        val rig = rig("rotated")
        val cluster = rig.register("rv-rotated", rig.account("reader", READ_SECRETS))
        val uid = rig.secret("db", "FAKE-live-reveal-before")
        val session = rig.sessions.managed(cluster.id)
        val base = session.edits.open(rig.ref("db"), rig.authority.edits).let { assertIs<Outcome.Success<EditBase>>(it, "$it") }.value
        val mask = assertNotNull(maskAt(base.content, PASSWORD), "the page's mask, with its fingerprint")
        val grant = rig.open(cluster, "db", uid)

        val before = shown(rig.reveal(grant, PASSWORD), rig).value
        assertFalse(before.differsFrom(mask), "the value the page masks")

        admin.patchMerge(SECRETS.obj("db", rig.namespace), """{"data":{"password":"${b64("FAKE-live-reveal-after")}"}}""")
        val after = shown(rig.reveal(grant, PASSWORD), rig).value
        assertEquals("FAKE-live-reveal-after", after.utf8())
        assertEquals(rig.kubectlPassword("db"), after.text())
        assertTrue(after.differsFrom(mask), "changed since the page was read")
        assertEquals(uid, rig.uid("db"), "the same object")
    }

    /** Design 12 R2 live 4: the Secret deleted and made again under its name is another object: Replaced, no value. */
    @Test
    fun aRecreatedSecretIsReplaced() = live {
        val rig = rig("recreated")
        val cluster = rig.register("rv-recreated", rig.account("reader", READ_SECRETS))
        val uid = rig.secret("db", "FAKE-live-reveal-old")
        val grant = rig.open(cluster, "db", uid)

        check(admin.run("delete", "secret", "db", "--namespace", rig.namespace, "--wait=true").exit == 0)
        val newUid = rig.secret("db", "FAKE-live-reveal-new")
        assertTrue(newUid != uid)

        rig.reveal(grant, PASSWORD).let { assertIs<SecretValueRead.Replaced>(it, "$it ${rig.proxy.requests()}") }
        assertTrue(rig.log.events.isEmpty(), "nothing shown, nothing logged")
    }

    /**
     * Design 12 R2 live 5: an account that may list Secrets but not get one is refused by the API server; the app shows
     * the refusal as its own words (the verb, the resource, the namespace), none of the server's text.
     */
    @Test
    fun anAccountWithoutGetIsRefusedWithoutTheServersText() = live {
        val rig = rig("readonly")
        val cluster = rig.register("rv-readonly", rig.account("lister", LIST_SECRETS))
        val uid = rig.secret("db", "FAKE-live-reveal-forbidden")
        val grant = rig.open(cluster, "db", uid)

        val failed = rig.reveal(grant, PASSWORD).let { assertIs<SecretValueRead.Failed>(it, "$it ${rig.proxy.requests()}") }
        val forbidden = assertIs<KubeFailure.Forbidden>(failed.failure)
        assertEquals("get", forbidden.query.verb)
        assertEquals(1, rig.secretGets("db").size, "the API server decided: ${rig.proxy.requests()}")
        val said = textsOf(failed)
        assertTrue(said.none { "FAKE-live-reveal-forbidden" in it }, "no value")
        assertTrue(said.none { "is forbidden" in it || "cannot get resource" in it }, "no server text: $said")
        assertTrue(rig.log.events.isEmpty(), "nothing shown, nothing logged")
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
        val SUITE = KubectlAdmin.suiteOf(System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "rv-")

        /** Whether this run swept what an earlier one left ([KubectlAdmin.sweep]), once, before its first namespace. */
        val swept = AtomicBoolean()
        const val RBAC = "rbac.authorization.k8s.io"
        const val READ_SECRETS = """[{"apiGroups":[""],"resources":["secrets"],"verbs":["get","list","watch"]}]"""
        const val LIST_SECRETS = """[{"apiGroups":[""],"resources":["secrets"],"verbs":["list","watch"]}]"""
        val PASSWORD = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("password")))
        val SHA256: (ByteArray) -> ByteArray = { MessageDigest.getInstance("SHA-256").digest(it) }
        val SECRETS = ResourceRef(GroupVersionResource("", "v1", "secrets"), namespaced = true)

        fun b64(text: String): String = Base64.encode(text.encodeToByteArray())

        fun address(url: String): ServerAddress = (ServerAddress.parse(url) as ServerAddress.Parsed.Valid).address

        fun maskAt(content: FieldNode.Fields, path: ObjectPath): FieldNode.Masked? {
            var node: FieldNode = content
            path.steps.forEach { step ->
                node = (node as? FieldNode.Fields)?.get((step as ObjectPath.Step.Key).name) ?: return null
            }
            return node as? FieldNode.Masked
        }
    }
}
