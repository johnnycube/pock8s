package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.kubekmp.client.platformDefault
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.transport.JvmClientIdentity
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assume.assumeTrue
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.X509KeyManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds

/**
 * The gateway against a real cluster: the throwaway k3d cluster `pock8s-test`, named by `POCK8S_IT_KUBECONFIG`.
 * Skipped when the variable is unset. Only a context named for that cluster is ever used, so a default kubeconfig
 * pointed at by mistake cannot reach another cluster.
 *
 * Covers the import of k3d's kubeconfig, trust on first use, a client certificate session and a token session (a
 * service account with the `view` role, created and removed here), a pod list and a change seen by a live list.
 */
class LiveClusterTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val vault = FakeCredentialVault()
    private var keyManager: X509KeyManager? = null
    private val gateway = KubeGateway.create(
        GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
        clientKeys = { _ -> keyManager?.let { Outcome.Success(ClientKeyManager("pock8s-it", it)) } ?: Outcome.Failure(MISSING) },
    )

    @AfterTest
    fun tearDown() {
        runBlocking { gateway.close() }
    }

    private fun kubeconfig(): String {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        val home = System.getProperty("user.home")
        check(file.canonicalPath != File(home, ".kube/config").canonicalPath) { "never the default kubeconfig" }
        return file.readText()
    }

    private suspend fun context(text: String): ContextPreview {
        val preview = (gateway.kubeconfigReader.read(KubeconfigSource(SecretValue(text))) as Outcome.Success).value
        return preview.contexts.single { it.contextName == CONTEXT }
    }

    /** k3d publishes the API on 0.0.0.0; the computer running the test reaches it on 127.0.0.1, which is in its SANs. */
    private suspend fun pinnedEndpoint(context: ContextPreview): Endpoint {
        val address = requireNotNull(context.serverAddress)
        val local = (ServerAddress.parse("https://127.0.0.1:${address.origin.port}") as ServerAddress.Parsed.Valid).address
        val endpoint = Endpoint(local, TlsMode.Verified(TrustRoots.CustomCa(requireNotNull(context.tls.caPem))))
        val probed = when (val result = gateway.connectionProbe.probe(endpoint)) {
            is Outcome.Success -> result.value
            is Outcome.Failure -> fail("probe failed: ${result.failure}")
        }
        // k3s refuses anonymous /version, so the probe proves the pinned handshake and leaves the version empty.
        assertTrue(probed.serverVersion == null || probed.serverVersion.orEmpty().startsWith("v1."), probed.toString())
        return endpoint.withPin(probed.caFingerprint)
    }

    private fun keyManagerOf(credential: ImportedCredential.ClientCertificate): X509KeyManager {
        val chain = TestPemKeys.certificates(credential.certificatePem)
        val key = TestPemKeys.privateKey(credential.privateKeyPem.reveal())
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("client", key, CharArray(0), chain.toTypedArray())
        }
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        return factory.keyManagers.filterIsInstance<X509KeyManager>().single()
    }

    private fun cluster(endpoint: Endpoint, auth: AuthRef): ClusterConfig = Fixtures.cluster(id = "it", endpoint = endpoint, auth = auth)

    @Test
    fun importsK3dAndListsPodsWithTheClientCertificate() = runBlocking<Unit> {
        val context = context(kubeconfig())
        assertTrue(context.issues.any { it is ImportIssue.LoopbackServer }, "k3d's address is flagged")
        keyManager = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        val ref = VaultRef.forCluster(Fixtures.cluster(id = "it").id, VaultRef.Purpose.CLIENT_CERTIFICATE)
        val session = gateway.sessionFactory.create(cluster(pinnedEndpoint(context), AuthRef.ClientCertificate(ref)))
        try {
            val pods = withTimeout(30.seconds) {
                session.resources.watchTable(PODS, NamespaceScope.Named("kube-system"), Selectors.None).first { it is ListState.Ready }
            }
            assertTrue(assertIs<ListState.Ready>(pods).table.rows.isNotEmpty(), "k3s runs pods in kube-system")
        } finally {
            session.close()
        }
    }

    @Test
    fun aTokenSessionSeesAChangeInALiveList() = runBlocking<Unit> {
        val context = context(kubeconfig())
        val identity = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        val endpoint = pinnedEndpoint(context)
        val engines = KubeEngines.platformDefault()
        val admin = Connections(engines).client(
            endpoint,
            NoCredentialSource,
            identity = object : JvmClientIdentity {
                override val id: String = "pock8s-it-admin"

                override fun keyManager(): X509KeyManager = identity
            },
            pin = endpoint.pin?.let { setOf(Connections.fingerprint(it)) },
        )
        try {
            val token = serviceAccountToken(admin)
            val ref = VaultRef.forCluster(Fixtures.cluster(id = "it").id, VaultRef.Purpose.TOKEN)
            vault.entries[ref] = VaultSecret.BearerToken(SecretValue(token))
            val session = gateway.sessionFactory.create(cluster(endpoint, AuthRef.Token(ref)))
            try {
                assertEquals("user:system:serviceaccount:default:$NAME", session.access.identity().value.substringBefore(";"))
                val states = session.resources.watchTable(CONFIG_MAPS, NamespaceScope.Named("default"), Selectors.None)
                withTimeout(30.seconds) { states.first { it is ListState.Ready } }
                val name = "pock8s-it-${System.nanoTime()}"
                admin.create(CONFIG_MAP_REF.inNamespace("default"), configMap(name))
                try {
                    withTimeout(10.seconds) {
                        states.first { state -> state is ListState.Ready && state.table.rows.any { it.ref.name == name } }
                    }
                } finally {
                    admin.delete(CONFIG_MAP_REF.obj(name, "default"))
                }
            } finally {
                session.close()
            }
        } finally {
            cleanUp(admin)
            admin.close()
            engines.close()
        }
    }

    /** A service account with the `view` role and its long-lived token, created with the admin client. */
    private suspend fun serviceAccountToken(admin: KubeClient): String {
        ignoreConflict { admin.create(SERVICE_ACCOUNTS.inNamespace("default"), objectOf("v1", "ServiceAccount", NAME, "default")) }
        ignoreConflict {
            admin.create(
                CLUSTER_ROLE_BINDINGS.clusterWide(),
                KubeObject(
                    buildJsonObject {
                        put("apiVersion", "rbac.authorization.k8s.io/v1")
                        put("kind", "ClusterRoleBinding")
                        putJsonObject("metadata") { put("name", NAME) }
                        putJsonObject("roleRef") {
                            put("apiGroup", "rbac.authorization.k8s.io")
                            put("kind", "ClusterRole")
                            put("name", "view")
                        }
                        putJsonArray("subjects") {
                            add(
                                buildJsonObject {
                                    put("kind", "ServiceAccount")
                                    put("name", NAME)
                                    put("namespace", "default")
                                },
                            )
                        }
                    },
                ),
            )
        }
        ignoreConflict {
            admin.create(
                SECRETS.inNamespace("default"),
                KubeObject(
                    buildJsonObject {
                        put("apiVersion", "v1")
                        put("kind", "Secret")
                        put("type", "kubernetes.io/service-account-token")
                        putJsonObject("metadata") {
                            put("name", NAME)
                            put("namespace", "default")
                            putJsonObject("annotations") { put("kubernetes.io/service-account.name", NAME) }
                        }
                    },
                ),
            )
        }
        // The token controller fills the Secret shortly after it is created.
        return withTimeout(30.seconds) {
            var token: String? = null
            while (token == null) {
                val data = admin.get(SECRETS.obj(NAME, "default")).raw["data"] as? JsonObject
                token = (data?.get("token") as? JsonPrimitive)?.content?.let { Base64.getDecoder().decode(it).decodeToString() }
                if (token == null) delay(POLL_MILLIS)
            }
            token
        }
    }

    private suspend fun cleanUp(admin: KubeClient) {
        for (target in listOf(SECRETS.obj(NAME, "default"), SERVICE_ACCOUNTS.obj(NAME, "default"), CLUSTER_ROLE_BINDINGS.obj(NAME))) {
            try {
                admin.delete(target)
            } catch (_: KubeException.Api) {
                // Already gone.
            }
        }
    }

    private suspend fun ignoreConflict(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: KubeException.Api) {
            if (error.code != CONFLICT) throw error
        }
    }

    private fun objectOf(apiVersion: String, kind: String, name: String, namespace: String) = KubeObject(
        buildJsonObject {
            put("apiVersion", apiVersion)
            put("kind", kind)
            putJsonObject("metadata") {
                put("name", name)
                put("namespace", namespace)
            }
        },
    )

    private fun configMap(name: String) = KubeObject(
        objectOf("v1", "ConfigMap", name, "default").raw.let { raw ->
            JsonObject(raw + ("data" to buildJsonObject { put("written-by", "pock8s live test") }))
        },
    )

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
        const val NAME = "pock8s-it"
        const val CONFLICT = 409
        const val POLL_MILLIS = 500L
        val MISSING = io.github.johnnycube.pock8s.domain.model.KubeFailure.Unexpected("no client key")
        val VERBS = setOf("get", "list", "watch")
        val PODS = ResourceType(GroupVersionKind(GroupKind("", "Pod"), "v1"), "pods", namespaced = true, verbs = VERBS)
        val CONFIG_MAPS = ResourceType(GroupVersionKind(GroupKind("", "ConfigMap"), "v1"), "configmaps", namespaced = true, verbs = VERBS)
        val CONFIG_MAP_REF = ResourceRef(GroupVersionResource("", "v1", "configmaps"), namespaced = true)
        val SECRETS = ResourceRef(GroupVersionResource("", "v1", "secrets"), namespaced = true)
        val SERVICE_ACCOUNTS = ResourceRef(GroupVersionResource("", "v1", "serviceaccounts"), namespaced = true)
        val CLUSTER_ROLE_BINDINGS =
            ResourceRef(GroupVersionResource("rbac.authorization.k8s.io", "v1", "clusterrolebindings"), namespaced = false)
    }
}
