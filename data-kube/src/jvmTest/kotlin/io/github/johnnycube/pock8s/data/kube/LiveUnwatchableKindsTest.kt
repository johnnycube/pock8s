package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The kinds that a real cluster lists but does not watch (owner's report, 23 December 2026: PodMetrics in pock8s 0.4.0
 * said "Reconnecting" for ever, because metrics-server answers every watch with 405), against a throwaway k3d cluster,
 * whose k3s ships metrics-server. `POCK8S_IT_KUBECONFIG` names it, `POCK8S_IT_CONTEXT` its context (default
 * `k3d-pock8s-test`, only `k3d-` contexts and never the owner's `k3d-other`); skipped when the kubeconfig is unset, never the default kubeconfig, kubectl
 * for the setup ([KubectlAdmin], which refuses a server that is not on this computer).
 *
 * A service account that may get and list PodMetrics, NodeMetrics and ComponentStatuses, and nothing else, opens each
 * through the gateway's real session, behind a [CapturingProxy] that records every request: rows arrive, discovery says
 * the kind cannot be watched, no watch is ever sent, and the list is listed again at the interval and on a refresh. The
 * detail of a PodMetrics is read the same way. It makes a namespace, a ClusterRole and its binding (NodeMetrics,
 * ComponentStatuses and PodMetrics of every namespace are read cluster-wide; the test cluster is the tests' to change,
 * RULES "Test cluster: free hand"), labelled, deleted at the end and swept by label after a run that was killed.
 */
class LiveUnwatchableKindsTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val context = System.getenv("POCK8S_IT_CONTEXT").orEmpty().ifBlank { "k3d-pock8s-test" }
    private val prefix = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" }
    private val namespace = prefix + "unwatchable"
    private val role = prefix + "unwatchable"
    private val admin = KubectlAdmin(path, context)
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
    fun metricsAndComponentStatusesAreListedAtTheIntervalAndNeverWatched() = runBlocking<Unit> {
        withTimeout(4.minutes) {
            val (origin, caPem) = cluster()
            val gateway = KubeGateway.create(
                GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
                clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
                channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
                masking = KubeFixtures.editMasking(),
                reveals = TestWriteAuthority().secretReveals,
            ).also { closing += { it.close() } }
            val suite = KubectlAdmin.suiteOf(prefix + "unwatchable-")
            admin.sweep(suite)
            setUp(suite)
            val token = admin.token(namespace, ACCOUNT)
            val proxy = CapturingProxy(origin, caPem)
            val endpoint = proxied(proxy)
            val tokenRef = VaultRef.forCluster(ClusterId("it-unwatchable"), VaultRef.Purpose.TOKEN)
            vault.entries[tokenRef] = VaultSecret.BearerToken(SecretValue(token))
            val session = gateway.sessionFactory.create(
                Fixtures.cluster(id = "it-unwatchable", endpoint = endpoint, auth = AuthRef.Token(tokenRef)),
            )
            closing += { session.close() }

            val catalog = assertIs<DiscoveryState.Ready>(session.discovery.catalog().first { it !is DiscoveryState.Loading }).catalog
            val podMetrics = requireNotNull(catalog.find(GroupKind(METRICS, "PodMetrics"))) { "metrics-server is not serving" }
            val nodeMetrics = requireNotNull(catalog.find(GroupKind(METRICS, "NodeMetrics")))
            val statuses = requireNotNull(catalog.find(GroupKind("", "ComponentStatus")))
            for (type in listOf(podMetrics, nodeMetrics, statuses)) {
                assertTrue(type.canList && !type.canWatch, "${type.kind}: ${type.verbs}")
            }

            // PodMetrics of every namespace: the rows, the interval, one list at the interval and one on a refresh.
            val all = NamespaceScope.All
            val lists = { proxy.targets().count { it.startsWith("GET /apis/$METRICS/v1beta1/pods?") } }
            val rows = listed(session, podMetrics, all)
            assertTrue(rows.isNotEmpty(), "metrics of the system's pods")
            println("LiveUnwatchableKindsTest: PodMetrics ${rows.joinToString()} after ${lists()} list(s)")

            val nodes = listed(session, nodeMetrics, NamespaceScope.ClusterWide)
            assertTrue(nodes.isNotEmpty(), "metrics of the node")
            val components = listed(session, statuses, NamespaceScope.ClusterWide)
            assertTrue(components.isNotEmpty(), "the component statuses")

            // The detail of one PodMetrics: listed by name, not watched.
            val first = rows.first()
            val ref = ObjectRef(podMetrics.groupKind, first.substringBefore('/'), first.substringAfter('/'))
            val detail = session.resources.observe(ref).first { it !is ObjectState.Loading }
            assertEquals(ref.name, assertIs<ObjectState.Ready>(detail, "$detail").detail.ref.name)

            val watches = proxy.targets().filter { "watch=" in it }
            assertEquals(emptyList(), watches, "no watch is ever sent")
            println("LiveUnwatchableKindsTest: ${proxy.targets().size} requests, ${lists()} PodMetrics lists")
        }
    }

    /**
     * The rows of [type] in [scope] as `namespace/name`, after the list was listed again twice: once at its interval, once
     * on a refresh. Never unreachable or failed on the way.
     */
    private suspend fun listed(session: ClusterSession, type: ResourceType, scope: NamespaceScope): List<String> {
        val states = Collections.synchronizedList(mutableListOf<ListState>())
        val latest = MutableStateFlow<ListState?>(null)
        val collector = CoroutineScope(Dispatchers.Default)
        try {
            collector.launch {
                session.resources.watchTable(type, scope, Selectors.None).collect {
                    states += it
                    latest.value = it
                }
            }
            val ready = latest.filterNotNull().first { it is ListState.Ready } as ListState.Ready
            assertEquals(Polls.INTERVAL, ready.refreshEvery, type.kind)
            val count = { states.count { it is ListState.Ready } }
            val afterFirst = count()
            // The interval: a second list without anyone asking.
            withTimeout(Polls.INTERVAL + 15.seconds) { while (count() == afterFirst) delay(250) }
            // A refresh lists at once.
            val beforeRefresh = count()
            session.resources.refresh(type, scope, Selectors.None)
            withTimeout(10.seconds) { while (count() == beforeRefresh) delay(100) }
            val seen = states.toList()
            assertFalse(
                seen.any {
                    it is ListState.Unreachable || it is ListState.Failed || it is ListState.Forbidden
                },
                "${type.kind}: $seen",
            )
            val last = seen.last { it is ListState.Ready } as ListState.Ready
            return last.table.rows.map { "${it.ref.namespace.orEmpty()}/${it.ref.name}" }
        } finally {
            collector.cancel()
        }
    }

    private suspend fun setUp(suite: String) {
        val label = KubectlAdmin.itLabel(suite)
        admin.applyAny("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace","labels":{$label}}}""")
        closing += { admin.run("delete", "namespace", namespace, "--ignore-not-found", "--wait=false") }
        admin.applyAny("""{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"$ACCOUNT","namespace":"$namespace"}}""")
        admin.applyAny(
            """{"apiVersion":"$RBAC/v1","kind":"ClusterRole","metadata":{"name":"$role","labels":{$label}},"rules":[""" +
                """{"apiGroups":["$METRICS"],"resources":["pods","nodes"],"verbs":["get","list"]},""" +
                """{"apiGroups":[""],"resources":["componentstatuses"],"verbs":["get","list"]}]}""",
        )
        closing += { admin.run("delete", "clusterrole", role, "--ignore-not-found") }
        admin.applyAny(
            """{"apiVersion":"$RBAC/v1","kind":"ClusterRoleBinding","metadata":{"name":"$role","labels":{$label}},""" +
                """"roleRef":{"apiGroup":"$RBAC","kind":"ClusterRole","name":"$role"},""" +
                """"subjects":[{"kind":"ServiceAccount","name":"$ACCOUNT","namespace":"$namespace"}]}""",
        )
        closing += { admin.run("delete", "clusterrolebinding", role, "--ignore-not-found") }
    }

    private suspend fun cluster(): Pair<String, String> {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        check(context.startsWith("k3d-pock8s-")) { "only a throwaway k3d cluster: $context" }
        KubectlAdmin.requireThrowaway(context)
        val reader = KubeGateway.create(
            GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
            clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
            channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
            masking = KubeFixtures.editMasking(),
            reveals = TestWriteAuthority().secretReveals,
        ).also { closing += { it.close() } }.kubeconfigReader
        val preview = (reader.read(KubeconfigSource(SecretValue(file.readText()))) as Outcome.Success).value
        val entry = preview.contexts.single { it.contextName == context }
        return "https://127.0.0.1:${requireNotNull(entry.serverAddress).origin.port}" to requireNotNull(entry.tls.caPem)
    }

    private fun proxied(proxy: CapturingProxy): Endpoint {
        val root = HeldCertificate.Builder().certificateAuthority(0).commonName("pock8s-unwatchable-proxy-ca").ecdsa256().build()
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
        const val ACCOUNT = "metrics-reader"
        const val METRICS = "metrics.k8s.io"
        const val RBAC = "rbac.authorization.k8s.io"
    }
}
