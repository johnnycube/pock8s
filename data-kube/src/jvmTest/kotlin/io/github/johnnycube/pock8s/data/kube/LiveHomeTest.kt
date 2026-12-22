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
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.SummaryGap
import io.github.johnnycube.pock8s.domain.model.SummaryPolicy
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSummaryStore
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.github.johnnycube.pock8s.domain.usecase.home.RefreshClusterSummaries
import io.github.johnnycube.pock8s.domain.usecase.home.SummaryResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assume.assumeTrue
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.channels.SocketChannel
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.X509KeyManager
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Backlog M7-1, the acceptance test for real: "Unreachable cluster does not block the others". The real session gate,
 * the real gateway and a real API server (the throwaway k3d cluster named by `POCK8S_IT_KUBECONFIG`; skipped when it
 * is unset), next to three servers that are away, each in its own way:
 *
 * - `closed`: a port nothing listens on, so the connection is refused at once. Pinned: Home never contacts a
 *   cluster that is not pinned yet (owner decision, 22 December 2026), so the request itself is what fails.
 * - `silent`: a socket that accepts the connection and never says a word, so the TLS handshake waits.
 * - `blackhole`: a listening socket whose accept queue is full, so the kernel drops every SYN and the connection
 *   attempt itself waits. On loopback this is what a firewall that drops packets looks like from a phone.
 * - `changed`: the k3d cluster itself, pinned to another CA, as after a CA rotation. The handshake fails on the pin
 *   before any request is sent, and Home reports the trust state instead of reading.
 * - `unpinned` and `watched`: never pinned, the k3d cluster itself and a socket that counts every connection made to it.
 *   Home contacts neither (owner decision, 22 December 2026): both are "Not trusted yet" at once, the socket saw no
 *   connection, and no CA is pinned.
 *
 * Home's clusters are four views of the one k3d cluster: three as the cluster admin, which hold the three live
 * sessions the user works in, and one as a service account that may only view one namespace.
 *
 * Proven here: the reachable clusters answer within the reach timeout and before the silent ones are given up; the
 * silent ones are given up at the reach timeout, not at the transport's own ten seconds; the three working sessions
 * are the same objects afterwards, in the same order; the namespace-bound account gets a partial summary that names
 * what it could not read; a failing workload made for the test shows as its list shows it; and nothing is read once
 * the app is locked.
 *
 * Everything it creates lives in one namespace (`POCK8S_IT_NAMESPACE_PREFIX`, default `pock8s-it-`, then `home`),
 * which is deleted at the end.
 */
class LiveHomeTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()

    /** The admin's writes for setup and cleanup: only the write channel compiles against kube-kmp's writes (M4-5). */
    private val adminWrites = KubectlAdmin(path, CONTEXT)
    private val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "home"
    private val vault = FakeCredentialVault()
    private var keyManager: X509KeyManager? = null
    private val gateway = KubeGateway.create(
        GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
        clientKeys = { _ -> keyManager?.let { Outcome.Success(ClientKeyManager("pock8s-it", it)) } ?: Outcome.Failure(MISSING) },
        channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
        masking = KubeFixtures.editMasking(),
        reveals = TestWriteAuthority().secretReveals,
    )
    private val clusters = FakeClusterRepository()
    private val navigation = FakeNavigationStateStore()
    private val store = FakeClusterSummaryStore()
    private val policy = SummaryPolicy.Default
    private val sessions = DefaultClusterSessions(
        gateway.sessionFactory,
        clusters,
        FakeIdentityConsentStore(),
        vault,
        TimeSource.Monotonic,
        CheckLocalNetwork(FakeLocalNetworkAccess()),
    )
    private val refresh = RefreshClusterSummaries(sessions, clusters, navigation, store, Clock.System, TimeSource.Monotonic, policy)
    private val held = mutableListOf<AutoCloseable>()

    @AfterTest
    fun tearDown() {
        runBlocking {
            sessions.disposeAll()
            gateway.close()
        }
        held.forEach { resource ->
            try {
                resource.close()
            } catch (_: IOException) {
                // Closing a socket the test is done with.
            }
        }
    }

    @Test
    fun anUnreachableClusterDoesNotBlockTheOthers() = runBlocking<Unit> {
        val text = kubeconfig()
        val context = (gateway.kubeconfigReader.read(KubeconfigSource(SecretValue(text))) as Outcome.Success).value
            .contexts.single { it.contextName == CONTEXT }
        val adminKeys = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        keyManager = adminKeys
        val endpoint = pinnedEndpoint(context)
        val engines = KubeEngines.platformDefault()
        val admin = Connections(engines).client(
            endpoint,
            NoCredentialSource,
            identity = object : JvmClientIdentity {
                override val id: String = "pock8s-it-admin"

                override fun keyManager(): X509KeyManager = adminKeys
            },
            pin = endpoint.pin?.let { setOf(Connections.fingerprint(it)) },
        )
        try {
            setUp(admin)
            val admins = listOf("work-1", "work-2", "work-3").map { save(it, endpoint, certificate(it)) }
            val viewer = save("viewer", endpoint, token("viewer", token(admin)))
            navigation.saveClusterState(viewer.id, ClusterNavState(namespace = NamespaceScope.Named(namespace)))
            val closed = save("closed", away(closedPort(), endpoint), certificate("closed"))
            val silent = save("silent", away(silentPort(), endpoint), certificate("silent"))
            val blackhole = save("blackhole", away(blackholePort(), endpoint), certificate("blackhole"))
            val changed = save("changed", endpoint.withPin(OTHER_CA), certificate("changed"))
            val unpinned = save("unpinned", endpoint.withPin(null), certificate("unpinned"))
            val contacts = AtomicInteger()
            val watched = save("watched", away(countingPort(contacts), endpoint).withPin(null), certificate("watched"))
            val working = admins.map { (sessions.open(it.id) as Outcome.Success).value }
            val all = admins + viewer + closed + silent + blackhole + changed + unpinned + watched

            val started = TimeSource.Monotonic.markNow()
            val arrived = mutableListOf<Pair<SummaryResult, Duration>>()
            withTimeout(60.seconds) { refresh(all.map { it.id }).collect { arrived += it to started.elapsedNow() } }
            val byId = arrived.associate { (result, after) -> result.cluster to (result.outcome to after) }
            println("LiveHomeTest: " + arrived.joinToString { (result, after) -> "${result.cluster.value} after $after" })

            // The reachable clusters are there within the reach timeout, whatever the others do.
            val reachable = admins + viewer
            for (cluster in reachable) {
                val (outcome, after) = byId.getValue(cluster.id)
                assertIs<Outcome.Success<ClusterSummary>>(outcome, "${cluster.name}: $outcome")
                assertTrue(after < policy.reachTimeout, "${cluster.name} took $after")
            }
            // Refused at once.
            val (refused, refusedAfter) = byId.getValue(closed.id)
            assertEquals(Outcome.Failure(KubeFailure.Unreachable()), refused)
            assertTrue(refusedAfter < policy.reachTimeout, "closed took $refusedAfter")
            // A server whose certificate is not the one trusted is reported as such, at once, and nothing is read from it.
            val (untrusted, untrustedAfter) = byId.getValue(changed.id)
            assertEquals(Outcome.Failure(KubeFailure.CaChanged(OTHER_CA, requireNotNull(endpoint.pin))), untrusted)
            assertTrue(untrustedAfter < policy.reachTimeout, "changed took $untrustedAfter")
            // Never pinned: not trusted yet, at once, with no connection made and no CA pinned.
            for (cluster in listOf(unpinned, watched)) {
                val (outcome, after) = byId.getValue(cluster.id)
                assertEquals(Outcome.Failure(KubeFailure.TlsUntrusted(notPinnedYet = true)), outcome, cluster.name)
                assertTrue(after < policy.reachTimeout, "${cluster.name} took $after")
                assertNull(clusters.find(cluster.id)?.endpoint?.pin, "${cluster.name}: Home pinned no CA")
            }
            assertEquals(0, contacts.get(), "Home made no connection to a server never pinned")
            // Given up at the reach timeout: not earlier, and not at the ten seconds the transport would wait.
            for (cluster in listOf(silent, blackhole)) {
                val (outcome, after) = byId.getValue(cluster.id)
                assertEquals(Outcome.Failure(KubeFailure.Timeout), outcome, cluster.name)
                assertTrue(after >= policy.reachTimeout - SLACK && after < policy.reachTimeout + 2.seconds, "${cluster.name}: $after")
                assertTrue(reachable.all { byId.getValue(it.id).second < after }, "all reachable ones were there before ${cluster.name}")
            }

            // Home took no session slot and closed nothing the user works in.
            assertEquals(admins.map { it.id }.reversed(), sessions.live.value.map { it.clusterId })
            working.forEach { session -> assertSame(session, sessions.live.value.single { it.clusterId == session.clusterId }) }
            assertIs<Outcome.Success<*>>(working.first().summary.serverVersion(), "a working session still answers")

            // The cluster admin sees the whole cluster, with the workload this test broke as its list shows it.
            val whole = (byId.getValue(admins.first().id).first as Outcome.Success).value
            assertTrue(whole.serverVersion.startsWith("v1."), whole.serverVersion)
            assertTrue(whole.latency > Duration.ZERO && whole.latency < policy.reachTimeout, "latency ${whole.latency}")
            assertTrue((whole.nodes?.ready ?: 0) >= 1 && whole.nodes?.ready == whole.nodes?.total, "nodes ${whole.nodes}")
            assertEquals(emptyList(), whole.gaps)
            val mine = whole.attention.filter { it.ref.namespace == namespace }
            val deployment = mine.single { it.ref.kind == GroupKind.DEPLOYMENT }
            assertEquals("stuck", deployment.ref.name)
            assertEquals("0/2 ready", deployment.verdict.reason)
            val pods = mine.filter { it.ref.kind == GroupKind.POD }
            assertEquals(2, pods.size, mine.toString())
            assertTrue(pods.all { it.verdict.state == HealthState.FAILED && it.verdict.reason in PULL_FAILURES }, pods.toString())
            assertTrue(mine.none { it.ref.name.startsWith("fine") }, "a ready workload needs no attention: $mine")
            assertEquals(whole.lastKnown(), store.summaries.value[admins.first().id])

            // The account bound to one namespace gets that namespace, and is told what it did not get.
            val partial = (byId.getValue(viewer.id).first as Outcome.Success).value
            assertNull(partial.nodes)
            assertEquals(mine.map { it.ref }.toSet(), partial.attention.map { it.ref }.toSet())
            assertEquals(
                listOf("Forbidden Node", "NamespaceOnly Pod") +
                    listOf("Deployment", "StatefulSet", "DaemonSet").map { "NamespaceOnly $it.apps" },
                partial.gaps.map { "${it::class.simpleName} ${it.kind}" },
            )
            assertTrue(partial.gaps.filterIsInstance<SummaryGap.NamespaceOnly>().all { it.namespace == namespace })
            assertTrue(store.summaries.value.getValue(viewer.id).partial)
            val away = listOf(closed, silent, blackhole, changed, unpinned, watched)
            assertTrue(away.none { it.id in store.summaries.value }, "nothing kept of a cluster that is away")

            // Locked: nothing is asked, and it does not take a timeout to say so.
            sessions.disposeAll()
            val locked = TimeSource.Monotonic.markNow()
            val refusedAll = mutableListOf<SummaryResult>()
            refresh(all.map { it.id }).collect { refusedAll += it }
            assertEquals(all.size, refusedAll.size)
            assertTrue(refusedAll.all { it.outcome == Outcome.Failure(KubeFailure.VaultLocked) }, "$refusedAll")
            assertTrue(locked.elapsedNow() < 1.seconds, "locked took ${locked.elapsedNow()}")
        } finally {
            try {
                adminWrites.delete(NAMESPACES.obj(namespace))
            } catch (_: KubeException.Api) {
                // Never created, or already gone.
            }
            admin.close()
            engines.close()
        }
    }

    private fun certificate(id: String) =
        AuthRef.ClientCertificate(VaultRef.forCluster(ClusterId(id), VaultRef.Purpose.CLIENT_CERTIFICATE))

    private fun token(id: String, value: String): AuthRef.Token {
        val ref = VaultRef.forCluster(ClusterId(id), VaultRef.Purpose.TOKEN)
        vault.entries[ref] = VaultSecret.BearerToken(SecretValue(value))
        return AuthRef.Token(ref)
    }

    private suspend fun save(id: String, endpoint: Endpoint, auth: AuthRef): ClusterConfig =
        Fixtures.cluster(id = id, name = id, endpoint = endpoint, auth = auth).also { clusters.save(it) }

    /** The k3d cluster's trust settings and pin on a port of this computer where no API server answers. */
    private fun away(port: Int, like: Endpoint): Endpoint {
        val address = (ServerAddress.parse("https://127.0.0.1:$port") as ServerAddress.Parsed.Valid).address
        return Endpoint(address, like.tls).withPin(like.pin)
    }

    private fun closedPort(): Int = ServerSocket(0, 1, LOOPBACK).use { it.localPort }

    /** Accepts every connection and never answers it. */
    private fun silentPort(): Int {
        val server = ServerSocket(0, BACKLOG, LOOPBACK)
        held += server
        thread(isDaemon = true, name = "silent-server") {
            try {
                while (true) held += server.accept()
            } catch (_: IOException) {
                // Closed at the end of the test.
            }
        }
        return server.localPort
    }

    /** Accepts every connection, counts it in [contacts] and closes it. */
    private fun countingPort(contacts: AtomicInteger): Int {
        val server = ServerSocket(0, BACKLOG, LOOPBACK)
        held += server
        thread(isDaemon = true, name = "counting-server") {
            try {
                while (true) {
                    server.accept().close()
                    contacts.incrementAndGet()
                }
            } catch (_: IOException) {
                // Closed at the end of the test.
            }
        }
        return server.localPort
    }

    /** Never accepts. Once its queue is full the kernel drops further SYNs, which is checked before the port is used. */
    private fun blackholePort(): Int {
        val server = ServerSocket(0, 1, LOOPBACK)
        held += server
        val address = InetSocketAddress(LOOPBACK, server.localPort)
        repeat(FILLERS) {
            held += SocketChannel.open().apply {
                configureBlocking(false)
                connect(address)
            }
        }
        Thread.sleep(SETTLE_MILLIS)
        val dropped = try {
            Socket().use { it.connect(address, PROBE_MILLIS) }
            false
        } catch (_: SocketTimeoutException) {
            true
        }
        check(dropped) { "this system still answers a full accept queue; the blackhole needs another way here" }
        return server.localPort
    }

    private suspend fun setUp(admin: KubeClient) {
        val ns = manifest("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace"}}""")
        ignoreConflict { adminWrites.create(NAMESPACES.clusterWide(), ns) }
        create(admin, SERVICE_ACCOUNTS, """{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"viewer"}}""")
        create(
            admin,
            SECRETS,
            """{"apiVersion":"v1","kind":"Secret","type":"kubernetes.io/service-account-token",
                "metadata":{"name":"viewer-token","annotations":{"kubernetes.io/service-account.name":"viewer"}}}""",
        )
        create(
            admin,
            ROLE_BINDINGS,
            """{"apiVersion":"rbac.authorization.k8s.io/v1","kind":"RoleBinding","metadata":{"name":"viewer"},
                "roleRef":{"apiGroup":"rbac.authorization.k8s.io","kind":"ClusterRole","name":"view"},
                "subjects":[{"kind":"ServiceAccount","name":"viewer","namespace":"$namespace"}]}""",
        )
        // An image no registry has: `.invalid` never resolves (RFC 2606), so the pull fails without leaving the node's resolver.
        create(admin, DEPLOYMENTS, deployment("stuck", replicas = 2, image = "registry.invalid/none:1"))
        // Scaled to zero: desired is met without any image at all.
        create(admin, DEPLOYMENTS, deployment("fine", replicas = 0, image = "registry.invalid/none:1"))
        withTimeout(120.seconds) {
            while (true) {
                val pods = admin.list(PODS.inNamespace(namespace)).items
                val failing = pods.count { pod -> Objects.health(GroupKind.POD, pod).reason in PULL_FAILURES }
                val observed = admin.get(DEPLOYMENTS.obj("stuck", namespace)).status?.get("unavailableReplicas")
                if (failing == 2 && observed != null) break
                delay(POLL_MILLIS)
            }
        }
    }

    private fun deployment(name: String, replicas: Int, image: String) =
        """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"$name"},
            "spec":{"replicas":$replicas,"selector":{"matchLabels":{"app":"$name"}},
              "template":{"metadata":{"labels":{"app":"$name"}},
                "spec":{"terminationGracePeriodSeconds":0,"containers":[{"name":"app","image":"$image"}]}}}}"""

    private suspend fun create(admin: KubeClient, type: ResourceRef, json: String) {
        ignoreConflict { adminWrites.create(type.inNamespace(namespace), manifest(json)) }
    }

    private fun manifest(json: String) = KubeObject(Json.parseToJsonElement(json).jsonObject)

    /** The token controller fills the Secret shortly after it is created. */
    private suspend fun token(admin: KubeClient): String = withTimeout(30.seconds) {
        var token: String? = null
        while (token == null) {
            val data = admin.get(SECRETS.obj("viewer-token", namespace)).raw["data"] as? JsonObject
            token = (data?.get("token") as? JsonPrimitive)?.content?.let { Base64.getDecoder().decode(it).decodeToString() }
            if (token == null) delay(POLL_MILLIS)
        }
        token
    }

    private suspend fun ignoreConflict(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: KubeException.Api) {
            if (error.code != CONFLICT) throw error
        }
    }

    private fun kubeconfig(): String {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        val default = File(System.getProperty("user.home"), ".kube/config")
        check(file.canonicalPath != default.canonicalPath) { "never the default kubeconfig" }
        return file.readText()
    }

    /** k3d publishes the API on 0.0.0.0; the computer running the test reaches it on 127.0.0.1, which is in its SANs. */
    private suspend fun pinnedEndpoint(context: ContextPreview): Endpoint {
        val address = requireNotNull(context.serverAddress)
        val local = (ServerAddress.parse("https://127.0.0.1:${address.origin.port}") as ServerAddress.Parsed.Valid).address
        val endpoint = Endpoint(local, TlsMode.Verified(TrustRoots.CustomCa(requireNotNull(context.tls.caPem))))
        return when (val result = gateway.connectionProbe.probe(endpoint)) {
            is Outcome.Success -> endpoint.withPin(result.value.caFingerprint)
            is Outcome.Failure -> fail("probe failed: ${result.failure}")
        }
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

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
        const val CONFLICT = 409
        const val POLL_MILLIS = 500L
        const val BACKLOG = 16
        const val FILLERS = 8
        const val SETTLE_MILLIS = 300L
        const val PROBE_MILLIS = 700

        /** Timers of the JVM and of the test are not the same clock to the millisecond. */
        val SLACK = 100.milliseconds

        /** A pin of a CA this cluster does not have: what Home meets after the cluster's CA was replaced. */
        val OTHER_CA = CaFingerprint("ab".repeat(32))
        val LOOPBACK: InetAddress = InetAddress.getLoopbackAddress()
        val PULL_FAILURES = setOf("ErrImagePull", "ImagePullBackOff")
        val MISSING = KubeFailure.Unexpected("no client key")
        val NAMESPACES = ResourceRef(GroupVersionResource("", "v1", "namespaces"), namespaced = false)
        val SECRETS = ResourceRef(GroupVersionResource("", "v1", "secrets"), namespaced = true)
        val PODS = ResourceRef(GroupVersionResource("", "v1", "pods"), namespaced = true)
        val SERVICE_ACCOUNTS = ResourceRef(GroupVersionResource("", "v1", "serviceaccounts"), namespaced = true)
        val ROLE_BINDINGS = ResourceRef(GroupVersionResource("rbac.authorization.k8s.io", "v1", "rolebindings"), namespaced = true)
        val DEPLOYMENTS = ResourceRef(GroupVersionResource("apps", "v1", "deployments"), namespaced = true)
    }
}
