package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetAddress
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The lookup of a detail's relations (M6-2, step A3) against the throwaway k3d cluster `pock8s-test` named by
 * `POCK8S_IT_KUBECONFIG`, reached as [LiveRevealTest] reaches it: skipped when the variable is unset, never the default
 * kubeconfig, only the context of that cluster, kubectl for the setup ([KubectlAdmin]). It works in one namespace,
 * `POCK8S_IT_NAMESPACE_PREFIX` (default `pock8s-it-`) plus `rel`, labelled and deleted at the end.
 *
 * A service account that may list ConfigMaps and nothing else looks up three targets: a ConfigMap that is there (found),
 * one that is not (missing), and a Secret that is there but that it may not list (forbidden, with the permission that
 * `kubectl auth can-i` denies too). A [CapturingProxy] in front of the cluster shows that each was one Table read without objects and
 * that no Secret was ever read. Every value is fake test data.
 */
class LiveRelationsTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "rel"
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

    @Test
    fun foundMissingAndForbiddenAsTheClusterSaysThem() = runBlocking<Unit> {
        withTimeout(4.minutes) {
            val (origin, caPem) = cluster()
            val gateway = KubeGateway.create(
                GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
                clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
                channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
                masking = KubeFixtures.editMasking(),
                reveals = TestWriteAuthority().secretReveals,
            ).also { closing += { it.close() } }
            admin.sweep(SUITE)
            admin.applyAny(
                """{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace","labels":{${KubectlAdmin.itLabel(SUITE)}}}}""",
            )
            closing += { admin.run("delete", "namespace", namespace, "--ignore-not-found", "--wait=false") }
            admin.applyAny("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"$namespace"}}""")
            admin.applyAny(
                """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"token","namespace":"$namespace"},"type":"Opaque",""" +
                    """"data":{"token":"RkFLRS1saXZlLXJlbGF0aW9ucw=="}}""",
            )
            val token = account()
            val proxy = CapturingProxy(origin, caPem)
            val endpoint = proxied(proxy)
            val tokenRef = VaultRef.forCluster(ClusterId("it-relations"), VaultRef.Purpose.TOKEN)
            vault.entries[tokenRef] = VaultSecret.BearerToken(SecretValue(token))
            val session = gateway.sessionFactory.create(
                Fixtures.cluster(id = "it-relations", endpoint = endpoint, auth = AuthRef.Token(tokenRef)),
            )
            closing += { session.close() }

            val settings = ObjectRef(CONFIG_MAP, namespace, "settings")
            val gone = ObjectRef(CONFIG_MAP, namespace, "gone")
            val secret = ObjectRef(GroupKind.SECRET, namespace, "token")
            val answers = session.resources.lookup(listOf(settings, gone, secret))

            assertEquals(LookupAnswer.Found, answers[settings], "$answers")
            assertEquals(LookupAnswer.NotFound, answers[gone], "$answers")
            val forbidden = assertIs<LookupAnswer.Forbidden>(answers[secret], "$answers").failure
            // The gateway's 403 does not know whom it refused; the detail asks the session, as here.
            val subject = assertNotNull(session.access.subject(), "the server names the account")
            assertEquals("system:serviceaccount:$namespace:$ACCOUNT", subject.username)
            assertEquals(AccessQuery("list", "", "secrets"), forbidden.query)
            assertEquals(namespace, forbidden.namespace)
            val missing = MissingPermission(forbidden.query, forbidden.namespace, forbidden.subject ?: subject)
            val command = assertIsCommand(missing.kubectl())
            // The command the detail offers to copy asks the cluster for this account, and the cluster says no.
            val said = admin.run(*command.removePrefix("kubectl ").split(' ').toTypedArray())
            assertEquals("no", said.output.trim().lineSequence().lastOrNull(), "$command: ${said.error}")

            val reads = proxy.targets().filter { "/configmaps" in it || "/secrets" in it }
            assertEquals(2, reads.size, "one list per kind and namespace: $reads")
            assertTrue(reads.all { it.startsWith("GET /api/v1/namespaces/$namespace/") && "includeObject=None" in it }, "$reads")
            assertTrue(proxy.requests().none { it.startsWith("GET /api/v1/namespaces/$namespace/secrets/") }, "no Secret is ever read")
        }
    }

    private fun assertIsCommand(command: String?): String {
        assertTrue(command != null && command.startsWith("kubectl auth can-i list secrets"), "$command")
        return command
    }

    /** A service account of the namespace that may list ConfigMaps there, nothing else; its token. */
    private suspend fun account(): String {
        admin.applyAny("""{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"$ACCOUNT","namespace":"$namespace"}}""")
        admin.applyAny(
            """{"apiVersion":"$RBAC/v1","kind":"Role","metadata":{"name":"$ACCOUNT","namespace":"$namespace"},""" +
                """"rules":[{"apiGroups":[""],"resources":["configmaps"],"verbs":["list"]}]}""",
        )
        admin.applyAny(
            """{"apiVersion":"$RBAC/v1","kind":"RoleBinding","metadata":{"name":"$ACCOUNT","namespace":"$namespace"},""" +
                """"roleRef":{"apiGroup":"$RBAC","kind":"Role","name":"$ACCOUNT"},""" +
                """"subjects":[{"kind":"ServiceAccount","name":"$ACCOUNT","namespace":"$namespace"}]}""",
        )
        return admin.token(namespace, ACCOUNT)
    }

    private suspend fun cluster(): Pair<String, String> {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        val reader = KubeGateway.create(
            GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
            clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
            channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
            masking = KubeFixtures.editMasking(),
            reveals = TestWriteAuthority().secretReveals,
        ).also { closing += { it.close() } }.kubeconfigReader
        val preview = (reader.read(KubeconfigSource(SecretValue(file.readText()))) as Outcome.Success).value
        val context = preview.contexts.single { it.contextName == CONTEXT }
        return "https://127.0.0.1:${requireNotNull(context.serverAddress).origin.port}" to requireNotNull(context.tls.caPem)
    }

    private fun proxied(proxy: CapturingProxy): Endpoint {
        val root = HeldCertificate.Builder().certificateAuthority(0).commonName("pock8s-rel-proxy-ca").ecdsa256().build()
        val leaf = HeldCertificate.Builder().commonName(
            "127.0.0.1",
        ).addSubjectAlternativeName("127.0.0.1").signedBy(root).ecdsa256().build()
        val server = MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, root.certificate).build().sslSocketFactory())
            dispatcher = proxy
            start(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0)
        }
        closing += {
            server.close()
            proxy.close()
        }
        val address = (ServerAddress.parse("https://127.0.0.1:${server.port}") as ServerAddress.Parsed.Valid).address
        return Endpoint(address, TlsMode.Verified(TrustRoots.CustomCa(root.certificatePem())))
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
        const val ACCOUNT = "relations"
        const val RBAC = "rbac.authorization.k8s.io"
        val CONFIG_MAP = GroupKind("", "ConfigMap")
        val SUITE = KubectlAdmin.suiteOf(System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "rel-")
    }
}
