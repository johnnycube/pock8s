package io.github.johnnycube.pock8s.app.metrics

import io.github.johnnycube.pock8s.app.descriptor.LiveFluxCluster
import io.github.johnnycube.pock8s.app.descriptor.LiveFluxCluster.Companion.eventually
import io.github.johnnycube.pock8s.data.observability.MetricsDecoders
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.usecase.metrics.MetricsHistory
import io.github.johnnycube.pock8s.domain.usecase.metrics.ObserveUsage
import io.github.johnnycube.pock8s.ui.metrics.UsageFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Usage from metrics-server against a throwaway k3d cluster with k3s's own metrics-server (`POCK8S_IT_KUBECONFIG` and
 * `POCK8S_IT_METRICS_CONTEXT`, checked by [io.github.johnnycube.pock8s.domain.testing.LiveClusterGuard]): the usage the
 * app reads through the gateway, the decoder and [ObserveUsage] is what `kubectl top` prints for the same nodes and pods,
 * within a tolerance for the reads not falling on the same scrape. Then metrics-server is scaled to zero: the app says
 * metrics are unavailable and never shows a zero. Last, the APIService is replaced by one whose service does not exist,
 * which the aggregator has never reached, as on a cluster where metrics-server was broken from the start: the app must
 * name the APIService's reason, not say that metrics-server is not installed. The APIService and the scale are put back at
 * the end, also when the test fails.
 */
class LiveMetricsTest {
    private val cluster = LiveFluxCluster(context = System.getenv("POCK8S_IT_METRICS_CONTEXT").orEmpty())

    /** Where the histories watch the sessions; cancelled at the end. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Test
    fun usageIsWhatKubectlTopPrintsAndAStoppedMetricsServerIsUnavailable() = runBlocking {
        cluster.assumeCluster()
        cluster.kubectl("wait", "--for=condition=Available", "apiservice/v1beta1.metrics.k8s.io", "--timeout=180s")
        eventually("kubectl top nodes", attempts = 240) { runCatching { cluster.kubectl("top", "nodes", "--no-headers") }.getOrNull() }
        try {
            cluster.withSession { _, session, id ->
                val usage = observer(session, id)
                compare("nodes", attempts = 6) {
                    val read = ready(usage(id, UsageTarget.Nodes))
                    val top = top("top", "nodes", "--no-headers").mapKeys { UsageKey(GroupKind.NODE, null, it.key) }
                    read.usage to top
                }
                compare("pods of kube-system", attempts = 6) {
                    val read = ready(usage(id, UsageTarget.Pods("kube-system")))
                    val top = top("top", "pods", "-n", "kube-system", "--no-headers").mapKeys {
                        UsageKey(GroupKind.POD, "kube-system", it.key)
                    }
                    read.usage to top
                }
                // A workload: CoreDNS's pods by its selector, summed under the Deployment.
                val dns = ObjectRef(GroupKind.DEPLOYMENT, "kube-system", "coredns")
                val workload = ready(usage(id, UsageTarget.Workload(dns, "k8s-app=kube-dns")))
                val pods = cluster.kubectl("get", "pods", "-n", "kube-system", "-l", "k8s-app=kube-dns", "--no-headers").lines().size
                assertEquals(pods, workload.pods)
                assertTrue(workload.usage.getValue(UsageKey(dns.kind, dns.namespace, dns.name)).memoryBytes > 0)
                // A name metrics-server has no value for is no usage, not zero.
                assertEquals(emptyMap(), ready(usage(id, UsageTarget.Pod("kube-system", "no-such-pod"))).usage)
            }

            cluster.kubectl("scale", "deployment/metrics-server", "-n", "kube-system", "--replicas=0")
            eventually("metrics-server gone", attempts = 240) {
                cluster.kubectl("get", "pods", "-n", "kube-system", "-l", "k8s-app=metrics-server", "--no-headers", "--ignore-not-found")
                    .takeIf(String::isBlank)
            }
            cluster.withSession { _, session, id ->
                val state = withTimeout(2.minutes) {
                    observer(session, id)(id, UsageTarget.Nodes, 2.seconds).first { it !is UsageState.Loading }
                }
                val unavailable = assertIs<UsageState.Unavailable>(state, "a stopped metrics-server is unavailable, never zero")
                println("LiveMetricsTest: with metrics-server stopped: ${unavailable.reason}, ${unavailable.detail}")
            }

            cluster.kubectl("delete", "apiservice", MetricsLimits.API_SERVICE, "--wait=true")
            cluster.kubectl("apply", "-f", "-", input = apiService(NEVER_REACHED_SERVICE))
            val neverReached = eventually("an APIService never reached is not available", attempts = 120) {
                cluster.withSession { _, session, id ->
                    withTimeout(2.minutes) { observer(session, id)(id, UsageTarget.Nodes, 2.seconds).first { it !is UsageState.Loading } }
                }.let { it as? UsageState.Unavailable }?.takeIf { it.detail != null }
            }
            println("LiveMetricsTest: with an APIService never reached: ${neverReached.reason}, ${neverReached.detail}")
            assertTrue(neverReached.reason != MetricsUnavailable.NOT_SERVED, "an installed APIService is not 'not installed'")
        } finally {
            cluster.kubectl("apply", "-f", "-", input = apiService(METRICS_SERVICE))
            cluster.kubectl("scale", "deployment/metrics-server", "-n", "kube-system", "--replicas=1")
            scope.cancel()
        }
    }

    private fun observer(session: ClusterSession, id: ClusterId): ObserveUsage {
        val sessions = OneSession(id, session)
        return ObserveUsage(sessions, MetricsDecoders.json(), MetricsHistory(sessions, scope), Clock.System)
    }

    /** k3s's APIService of metrics-server, pointed at [service] in kube-system. */
    private fun apiService(service: String): String = """
        apiVersion: apiregistration.k8s.io/v1
        kind: APIService
        metadata:
          name: ${MetricsLimits.API_SERVICE}
        spec:
          service:
            name: $service
            namespace: kube-system
            port: 443
          group: ${MetricsLimits.GROUP}
          version: ${MetricsLimits.VERSION}
          insecureSkipTLSVerify: true
          groupPriorityMinimum: 100
          versionPriority: 100
    """.trimIndent()

    private suspend fun ready(states: Flow<UsageState>): UsageState.Ready =
        withTimeout(1.minutes) { states.first { it !is UsageState.Loading } }.let { state ->
            state as? UsageState.Ready ?: fail("no usage: $state")
        }

    /** `kubectl top`'s rows by name: CPU in millicores, memory in MiB, as kubectl prints them. */
    private fun top(
        vararg arguments: String,
    ): Map<String, Pair<Long, Long>> = cluster.kubectl(*arguments).lines().filter(String::isNotBlank)
        .associate { line ->
            val words = line.trim().split(Regex("\\s+"))
            // Nodes: NAME CPU CPU% MEMORY MEMORY%; pods: NAME CPU MEMORY.
            val memory = if (words.size >= 5) words[3] else words[2]
            words[0] to (words[1].removeSuffix("m").toLong() to memory.removeSuffix("Mi").toLong())
        }

    /**
     * The app's read and kubectl's agree name for name, as the app shows them, within [CPU_TOLERANCE_MILLI] or a tenth and
     * [MEMORY_TOLERANCE_MIB] or a twentieth. Two reads may fall on two scrapes, so a mismatch is read again a few times.
     */
    private suspend fun compare(
        what: String,
        attempts: Int,
        read: suspend () -> Pair<Map<UsageKey, Usage>, Map<UsageKey, Pair<Long, Long>>>,
    ) {
        var last = ""
        repeat(attempts) {
            val (app, kubectl) = read()
            val names = app.keys == kubectl.keys
            val off = kubectl.mapNotNull { (key, top) ->
                val usage = app[key] ?: return@mapNotNull "$key missing"
                val cpu = UsageFormat.cpu(usage.cpuNanocores).removeSuffix("m").toLong()
                val memory = UsageFormat.memory(usage.memoryBytes).removeSuffix("Mi").toLong()
                val cpuOk = abs(cpu - top.first) <= maxOf(CPU_TOLERANCE_MILLI, top.first / 10)
                val memoryOk = abs(memory - top.second) <= maxOf(MEMORY_TOLERANCE_MIB, top.second / 20)
                if (cpuOk && memoryOk) null else "${key.name}: app ${cpu}m ${memory}Mi, kubectl ${top.first}m ${top.second}Mi"
            }
            println("LiveMetricsTest: $what: ${kubectl.size} compared, ${off.size} off")
            if (names && off.isEmpty()) return
            last = "names ${app.keys.map { it.name }} vs ${kubectl.keys.map { it.name }}; $off"
            delay(5.seconds)
        }
        fail("$what differ from kubectl top: $last")
    }

    /** The one live session as the app's [ClusterSessions]; it never renews or locks. */
    private class OneSession(private val id: ClusterId, private val session: ClusterSession) : ClusterSessions {
        override val live: StateFlow<List<ClusterSession>> = MutableStateFlow(listOf(session))
        override val current: StateFlow<ClusterSession?> = MutableStateFlow(session)
        override val revisions: StateFlow<SessionRevisions> = MutableStateFlow(SessionRevisions())

        override suspend fun open(id: ClusterId): Outcome<ClusterSession> =
            if (id == this.id) Outcome.Success(session) else Outcome.Failure(KubeFailure.UnknownCluster(id))

        override suspend fun <T> glance(id: ClusterId, block: suspend (ClusterSession) -> T): Outcome<T> = when (val opened = open(id)) {
            is Outcome.Success -> Outcome.Success(block(opened.value))
            is Outcome.Failure -> opened
        }

        override suspend fun dispose(id: ClusterId) = Unit

        override suspend fun renew(ids: Collection<ClusterId>, resolved: Boolean) = Unit

        override suspend fun disposeAll() = Unit

        override suspend fun resume() = Unit
    }

    private companion object {
        const val CPU_TOLERANCE_MILLI = 25L
        const val MEMORY_TOLERANCE_MIB = 16L
        const val METRICS_SERVICE = "metrics-server"
        const val NEVER_REACHED_SERVICE = "pock8s-it-no-such-service"
    }
}
