package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.LogEntry
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogSourceState
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.LogsState
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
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
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.logs.FollowLogs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The follow of a log against a real cluster: a connection that dies without a word (review finding K1), the pod of a
 * finished Job, and a finished pod whose container never started. `POCK8S_IT_KUBECONFIG` and `POCK8S_IT_CONTEXT` name the
 * throwaway cluster; skipped without the first.
 *
 * The dead connection is made by [Relay], a TCP relay in front of the API server: it drops every byte of the connections
 * it has, and takes new ones, as a NAT that forgot its mappings. Nothing is closed or reset: only the HTTP/2 ping of
 * kube-kmp finds out.
 */
class LiveFollowLogsTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val context = System.getenv("POCK8S_IT_CONTEXT").orEmpty()
    private val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "follow"
    private val admin = KubectlAdmin(path, context)
    private val vault = FakeCredentialVault()
    private val sessions = LiveSessions()
    private val followLogs = FollowLogs(sessions, Clock.System)
    private val screens = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closing = Collections.synchronizedList(mutableListOf<suspend () -> Unit>())

    @AfterTest
    fun tearDown() = runBlocking {
        screens.cancel()
        for (step in closing.toList().asReversed()) {
            try {
                step()
            } catch (_: Exception) {
                // Best effort: the next step still runs.
            }
        }
    }

    /** What a log screen sees of a follow. */
    private inner class Screen(flow: Flow<LogsState>) {
        private val latest = MutableStateFlow<LogsState?>(null)

        init {
            screens.launch { flow.collect { latest.value = it } }
        }

        val lines: List<String> get() = latest.value?.entries.orEmpty().filterIsInstance<LogEntry.Line>().map { it.line.text }
        val markers: List<LogMarker> get() = latest.value?.entries.orEmpty().filterIsInstance<LogEntry.Marker>().map { it.marker }
        val states: List<LogSourceState> get() = latest.value?.sources.orEmpty().map { it.state }

        suspend fun until(what: String, limit: Duration, test: (Screen) -> Boolean) {
            val start = TimeSource.Monotonic.markNow()
            try {
                withTimeout(limit) { latest.filterNotNull().first { test(this@Screen) } }
            } catch (late: TimeoutCancellationException) {
                throw AssertionError("$what: not within $limit; lines $lines, markers $markers, states $states", late)
            }
            println("LiveFollowLogsTest: $what after ${start.elapsedNow()}; markers $markers")
        }
    }

    @Test
    fun aConnectionThatDiedWithoutAWordIsLeftAndNoLineIsLost() = runBlocking<Unit> {
        withTimeout(8.minutes) {
            setUp()
            // The second line comes when the connection is dead, long before the follow could know.
            admin.apply(namespace, pod("quiet", "echo first; until [ -e /tmp/go ]; do sleep 1; done; echo second; sleep 3600"))
            waitFor("pod/quiet", "condition=Ready")
            val (screen, relay) = follow("it-quiet", LogTarget.Container(ref(GroupKind.POD, "quiet"), "main"))
            screen.until("the first line", 30.seconds) { it.lines == listOf("first") }
            // Quiet for longer than two pings on a connection that works: left alone.
            delay(70.seconds)
            assertTrue(screen.markers.isEmpty(), "a quiet container is not asked again: ${screen.markers}")

            relay.dropAll()
            val touched = admin.run("exec", "quiet", "--namespace", namespace, "--", "touch", "/tmp/go")
            assertEquals(0, touched.exit, touched.error)
            screen.until("the second line over a new connection", 3.minutes) { it.lines == listOf("first", "second") }
            assertEquals(listOf<LogMarker>(LogMarker.ConnectionLost), screen.markers)
        }
    }

    @Test
    fun theLogOfAFinishedJobIsComplete() = runBlocking<Unit> {
        withTimeout(4.minutes) {
            setUp()
            admin.apply(
                namespace,
                """{"apiVersion":"batch/v1","kind":"Job","metadata":{"name":"once"},"spec":{"backoffLimit":0,"template":{"spec":{""" +
                    """"restartPolicy":"Never","containers":[${container("echo done")}]}}}}""",
            )
            waitFor("job/once", "condition=Complete")
            val (screen, _) = follow("it-job", LogTarget.Workload(ref(GroupKind.JOB, "once")))
            screen.until("the whole log", 30.seconds) { it.states == listOf<LogSourceState>(LogSourceState.Complete) }
            assertEquals(listOf("done"), screen.lines)
            assertTrue(screen.markers.isEmpty(), "no 'reconnecting': ${screen.markers}")
        }
    }

    /** The pod fails at its deadline while its image is missing: the server says "waiting to start" from then on. */
    @Test
    fun aFinishedPodWhoseContainerNeverStartedIsNotWaitedFor() = runBlocking<Unit> {
        withTimeout(4.minutes) {
            setUp()
            admin.apply(
                namespace,
                """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"never"},"spec":{"activeDeadlineSeconds":5,"containers":[""" +
                    """{"name":"main","image":"pock8s-it-missing:1","imagePullPolicy":"Never"}]}}""",
            )
            waitFor("pod/never", "jsonpath={.status.phase}=Failed")
            val (screen, _) = follow("it-never", LogTarget.Container(ref(GroupKind.POD, "never"), "main"))
            screen.until("no more waiting", 30.seconds) { it.states == listOf<LogSourceState>(LogSourceState.Complete) }
            assertTrue(screen.lines.isEmpty())
        }
    }

    private fun ref(kind: GroupKind, name: String) = ObjectRef(kind, namespace, name)

    /** A session of its own over a relay of its own, and the follow on it. */
    private suspend fun follow(id: String, target: LogTarget): Pair<Screen, Relay> {
        val preview = (gateway.kubeconfigReader.read(KubeconfigSource(SecretValue(File(path).readText()))) as Outcome.Success).value
        val entry = preview.contexts.single { it.contextName == context }
        val relay = Relay(requireNotNull(entry.serverAddress).origin.port).also { closing += { it.close() } }
        val address = (ServerAddress.parse("https://127.0.0.1:${relay.port}") as ServerAddress.Parsed.Valid).address
        val endpoint = Endpoint(address, TlsMode.Verified(TrustRoots.CustomCa(requireNotNull(entry.tls.caPem))))
        val tokenRef = VaultRef.forCluster(ClusterId(id), VaultRef.Purpose.TOKEN)
        vault.entries[tokenRef] = VaultSecret.BearerToken(SecretValue(admin.token(namespace, ACCOUNT)))
        val session = gateway.sessionFactory.create(Fixtures.cluster(id = id, endpoint = endpoint, auth = AuthRef.Token(tokenRef)))
        closing += { session.close() }
        sessions.put(ClusterId(id), session)
        return Screen(followLogs(ClusterId(id), target)) to relay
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

    private suspend fun setUp() {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        KubectlAdmin.requireThrowaway(context)
        check(context.startsWith("k3d-pock8s-")) { "only a k3d cluster: $context" }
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
    }

    private suspend fun waitFor(what: String, condition: String) {
        val ran = admin.run("wait", what, "--namespace", namespace, "--for=$condition", "--timeout=55s")
        check(ran.exit == 0) { "$what is not $condition: ${ran.error}" }
    }

    private fun container(script: String) = """{"name":"main","image":"$IMAGE","command":["sh","-c","$script"]}"""

    private fun pod(name: String, script: String) = """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"$name"},"spec":{""" +
        """"terminationGracePeriodSeconds":0,"containers":[${container(script)}]}}"""

    /** Passes bytes between the client and the API server on [upstream], until [dropAll]. */
    private class Relay(private val upstream: Int) : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val sockets = Collections.synchronizedList(mutableListOf<Socket>())

        /** The switch of the connections made until the next [dropAll]. */
        @Volatile
        private var dropped = AtomicBoolean(false)
        val port: Int get() = server.localPort

        init {
            thread(isDaemon = true) {
                try {
                    while (true) connect(server.accept())
                } catch (_: IOException) {
                    // Closed: the test is over.
                }
            }
        }

        /** The connections there are now swallow everything from here on; new ones work. */
        fun dropAll() {
            val now = dropped
            dropped = AtomicBoolean(false)
            now.set(true)
        }

        private fun connect(client: Socket) {
            val target = Socket(InetAddress.getLoopbackAddress(), upstream)
            sockets += listOf(client, target)
            val dead = dropped
            pump(client, target, dead)
            pump(target, client, dead)
        }

        private fun pump(from: Socket, to: Socket, dead: AtomicBoolean) = thread(isDaemon = true) {
            val buffer = ByteArray(16 * 1024)
            try {
                while (true) {
                    val count = from.getInputStream().read(buffer)
                    if (count < 0) break
                    if (!dead.get()) to.getOutputStream().write(buffer, 0, count)
                }
                // An end is told on only while the connection lives.
                if (!dead.get()) to.shutdownOutput()
            } catch (_: IOException) {
                // One side is gone; the other finds out by itself.
            }
        }

        override fun close() {
            server.close()
            sockets.toList().forEach { it.close() }
        }
    }

    private companion object {
        const val ACCOUNT = "reader"
        const val RBAC = "rbac.authorization.k8s.io"
        const val IMAGE = "busybox:1.37"
    }
}
