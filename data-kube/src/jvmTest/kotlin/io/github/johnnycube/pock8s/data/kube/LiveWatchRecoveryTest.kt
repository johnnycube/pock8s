package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.io.File
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Review findings H4 and M19 against a real API server that goes away and comes back: lists recover by themselves, a
 * Retry (a new collection) asks at once, and so does a discovery that failed.
 *
 * It pauses and stops the cluster's server container, so it needs a k3d cluster of its own and never runs on the shared
 * one: `POCK8S_IT_PAUSE_SERVER` names the container, which must be the server of `POCK8S_IT_CONTEXT`
 * (`k3d-<name>-server-0`), and `POCK8S_IT_KUBECONFIG` its kubeconfig. Skipped when either is unset. Paused, the server
 * accepts connections and answers nothing, as on a network that drops packets; stopped, it refuses them.
 */
class LiveWatchRecoveryTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val context = System.getenv("POCK8S_IT_CONTEXT").orEmpty()
    private val container = System.getenv("POCK8S_IT_PAUSE_SERVER").orEmpty()
    private val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "recovery"
    private val admin = KubectlAdmin(path, context)
    private val vault = FakeCredentialVault()
    private val screens = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closing = Collections.synchronizedList(mutableListOf<suspend () -> Unit>())
    private var paused = false
    private val named = NamespaceScope.Named(namespace)

    @AfterTest
    fun tearDown() = runBlocking {
        screens.cancel()
        // A paused server answers no cleanup either.
        if (paused) docker("unpause", container)
        for (step in closing.toList().asReversed()) {
            try {
                step()
            } catch (_: Exception) {
                // Best effort: the next step still runs.
            }
        }
    }

    /** What one screen sees of a flow, from its first state. */
    private inner class Screen<T : Any>(flow: Flow<T>) {
        val states: MutableList<T> = Collections.synchronizedList(mutableListOf())
        private val latest = MutableStateFlow<T?>(null)

        init {
            screens.launch {
                flow.collect {
                    states += it
                    latest.value = it
                }
            }
        }

        suspend fun until(what: String, limit: Duration, test: (T) -> Boolean): T {
            val start = TimeSource.Monotonic.markNow()
            val state = try {
                withTimeout(limit) { latest.filterNotNull().first(test) }
            } catch (late: TimeoutCancellationException) {
                throw AssertionError("$what: not within $limit; ${states.takeLast(3).map { it.toString().take(300) }}", late)
            }
            println("LiveWatchRecoveryTest: $what after ${start.elapsedNow()}")
            return state
        }
    }

    @Test
    fun listsAndDiscoveryComeBackWithTheServer() = runBlocking<Unit> {
        assumeTrue("POCK8S_IT_KUBECONFIG and POCK8S_IT_PAUSE_SERVER are not set", path.isNotBlank() && container.isNotBlank())
        KubectlAdmin.requireThrowaway(context)
        check(context.startsWith("k3d-pock8s-") && context != "k3d-pock8s-test") { "only a k3d cluster of the test's own: $context" }
        check(container == "$context-server-0") { "$container is not the server of $context" }
        check(File(path).canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) {
            "never the default kubeconfig"
        }
        withTimeout(12.minutes) {
            val endpoint = setUp()
            val session = session(endpoint, "it-recovery")
            val catalog = assertIs<DiscoveryState.Ready>(session.discovery.catalog().first { it !is DiscoveryState.Loading }).catalog
            val configMaps = requireNotNull(catalog.find(GroupKind("", "ConfigMap")))
            val pods = requireNotNull(catalog.find(GroupKind("", "Pod")))

            // A list on screen while the server is stopped: the rows stay, and the list is current again by itself.
            val list = Screen(session.resources.watchTable(configMaps, named, Selectors.None))
            list.until("the first rows", 30.seconds) { it is ListState.Ready }
            docker("stop", "--time", "5", container)
            val lost = list.until("the stopped server is noticed", 2.minutes) { it is ListState.Unreachable } as ListState.Unreachable
            assertTrue(requireNotNull(lost.stale).rows.isNotEmpty(), "the rows stay")
            docker("start", container)
            list.until("the list is back after the start", 3.minutes) { it is ListState.Ready }
            assertTrue(list.states.none { it is ListState.Failed }, "never ended")
            admin.apply(namespace, """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"after"}}""")
            list.until("a new object arrives", 30.seconds) { state ->
                state is ListState.Ready &&
                    state.table.rows.any { it.ref.name == "after" }
            }

            // Opened while nothing answers: no rows, no catalog. The server is back; Retry asks now, not at the next attempt.
            val fresh = session(endpoint, "it-recovery-fresh")
            docker("pause", container)
            paused = true
            val podList = Screen(session.resources.watchTable(pods, named, Selectors.None))
            val events = Screen(session.events.watch(named, null))
            val kinds = Screen(fresh.discovery.catalog())
            podList.until("a list opened on the paused server", 4.minutes) { it is ListState.Unreachable }
            events.until("events opened on the paused server", 4.minutes) { it is EventsState.Unreachable }
            kinds.until("discovery on the paused server", 4.minutes) { it is DiscoveryState.Failed }
            docker("unpause", container)
            paused = false
            val again = Screen(fresh.discovery.catalog())
            again.until("discovery after Retry", 20.seconds) { it is DiscoveryState.Ready }
            assertTrue(again.states.none { it is DiscoveryState.Failed }, "the old failure is not replayed")
            kinds.until("the first screen's catalog", 5.seconds) { it is DiscoveryState.Ready }
            Screen(session.resources.watchTable(pods, named, Selectors.None)).until("the list after Retry", 10.seconds) {
                it is ListState.Ready
            }
            podList.until("the first screen's list", 5.seconds) { it is ListState.Ready }
            Screen(session.events.watch(named, null)).until("the events after Retry", 10.seconds) { it is EventsState.Ready }
        }
    }

    private suspend fun session(endpoint: Endpoint, id: String): ManagedClusterSession {
        val tokenRef = VaultRef.forCluster(ClusterId(id), VaultRef.Purpose.TOKEN)
        vault.entries[tokenRef] = VaultSecret.BearerToken(SecretValue(admin.token(namespace, ACCOUNT)))
        return gateway.sessionFactory.create(Fixtures.cluster(id = id, endpoint = endpoint, auth = AuthRef.Token(tokenRef)))
            .also { closing += { it.close() } }
    }

    private val gateway by lazy {
        KubeGateway.create(
            GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
            clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
            channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
            masking = KubeFixtures.editMasking(),
            reveals = TestWriteAuthority().secretReveals,
        ).also { closing += { it.close() } }
    }

    /** A namespace with a reader's service account; the cluster's own CA is the only one the session trusts. */
    private suspend fun setUp(): Endpoint {
        val suite = KubectlAdmin.suiteOf("$namespace-")
        admin.sweep(suite)
        // A namespace that is still going away takes nothing new.
        admin.run("delete", "namespace", namespace, "--ignore-not-found", "--wait=true", "--timeout=50s")
        val label = KubectlAdmin.itLabel(suite)
        admin.applyAny("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace","labels":{$label}}}""")
        closing += { admin.run("delete", "namespace", namespace, "--ignore-not-found", "--wait=false") }
        admin.applyAny("""{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"$ACCOUNT","namespace":"$namespace"}}""")
        admin.applyAny(
            """{"apiVersion":"$RBAC/v1","kind":"RoleBinding","metadata":{"name":"$ACCOUNT","namespace":"$namespace"},""" +
                """"roleRef":{"apiGroup":"$RBAC","kind":"ClusterRole","name":"view"},""" +
                """"subjects":[{"kind":"ServiceAccount","name":"$ACCOUNT","namespace":"$namespace"}]}""",
        )
        admin.apply(namespace, """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"before"}}""")
        val preview = (gateway.kubeconfigReader.read(KubeconfigSource(SecretValue(File(path).readText()))) as Outcome.Success).value
        val entry = preview.contexts.single { it.contextName == context }
        val port = requireNotNull(entry.serverAddress).origin.port
        val address = (ServerAddress.parse("https://127.0.0.1:$port") as ServerAddress.Parsed.Valid).address
        return Endpoint(address, TlsMode.Verified(TrustRoots.CustomCa(requireNotNull(entry.tls.caPem))))
    }

    private fun docker(vararg arguments: String) {
        val process = ProcessBuilder(listOf("docker") + arguments).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), "docker ${arguments.joinToString(" ")}: $output")
    }

    private companion object {
        const val ACCOUNT = "reader"
        const val RBAC = "rbac.authorization.k8s.io"
    }
}
