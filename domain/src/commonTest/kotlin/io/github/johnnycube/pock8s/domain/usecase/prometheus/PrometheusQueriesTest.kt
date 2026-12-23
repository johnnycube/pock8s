package io.github.johnnycube.pock8s.domain.usecase.prometheus

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The built-in queries (M7-4): the only PromQL the app sends, with names checked before they go in. */
class PrometheusQueriesTest {
    private fun workload(kind: GroupKind, name: String) = UsageTarget.Workload(ObjectRef(kind, "shop", name), "app=x")

    @Test
    fun aNodeReadsItsOwnCgroupByNodeOrInstance() {
        val queries = PrometheusQueries.of(UsageTarget.Node("worker-1.lab"))!!
        assertEquals(listOf(PrometheusMeasure.CPU, PrometheusMeasure.MEMORY), queries.map { it.measure })
        assertTrue(queries.all { it.type == PrometheusResultType.MATRIX })
        assertTrue(
            queries[1].promql.startsWith(
                """sum(container_memory_working_set_bytes{id="/",node="worker-1.lab"})""" +
                    """ or sum(container_memory_working_set_bytes{id="/",instance="worker-1.lab"}) or """,
            ),
            queries[1].promql,
        )
    }

    /**
     * kube-prometheus-stack drops cAdvisor's root cgroup by default (its kubelet scrape drops every series with an `id` and
     * no `pod`), so a node falls back to node-exporter: by a `node` label, else by the node-exporter pod that
     * kube-state-metrics places on the node, else joined to `node_uname_info` by its nodename.
     */
    @Test
    fun aNodeWithoutCadvisorsRootCgroupFallsBackToNodeExporter() {
        val (cpu, memory) = PrometheusQueries.of(UsageTarget.Node("worker-1"))!!.map { it.promql.split(" or ") }
        assertEquals(5, cpu.size)
        assertEquals("""sum(rate(node_cpu_seconds_total{mode!="idle",mode!="iowait",mode!="steal",node="worker-1"}[5m]))""", cpu[2])
        assertEquals(
            """sum(rate(node_cpu_seconds_total{mode!="idle",mode!="iowait",mode!="steal"}[5m])""" +
                """ * on(namespace, pod) group_left() max by(namespace, pod) (kube_pod_info{node="worker-1"}))""",
            cpu[3],
        )
        assertEquals(
            """sum(rate(node_cpu_seconds_total{mode!="idle",mode!="iowait",mode!="steal"}[5m])""" +
                """ * on(job, instance) group_left() node_uname_info{nodename="worker-1"})""",
            cpu[4],
        )
        assertEquals(5, memory.size)
        assertEquals("""sum(node_memory_MemTotal_bytes{node="worker-1"} - node_memory_MemAvailable_bytes{node="worker-1"})""", memory[2])
        assertEquals(
            """sum((node_memory_MemTotal_bytes - node_memory_MemAvailable_bytes)""" +
                """ * on(namespace, pod) group_left() max by(namespace, pod) (kube_pod_info{node="worker-1"}))""",
            memory[3],
        )
        assertEquals(
            """sum((node_memory_MemTotal_bytes - node_memory_MemAvailable_bytes)""" +
                """ * on(job, instance) group_left() node_uname_info{nodename="worker-1"})""",
            memory[4],
        )
    }

    /**
     * The node's name is the Kubernetes one, which need not be the host's: a kubelet started with `--hostname-override` or
     * k3s's `--node-name`, or a node registered under its FQDN on a host with a short name. On kube-prometheus-stack only
     * node-exporter has the node's values, and only kube-state-metrics's `kube_pod_info` knows which node a node-exporter
     * pod runs on by the node's own name, so that join comes before the hostname's.
     */
    @Test
    fun aNodeWhoseNameIsNotItsHostnameIsFoundThroughKubeStateMetrics() {
        val node = "worker1.lab.example"
        for (query in PrometheusQueries.of(UsageTarget.Node(node))!!) {
            val operands = query.promql.split(" or ")
            val byPod = operands.indexOfFirst { """kube_pod_info{node="$node"}""" in it }
            val byHostname = operands.indexOfFirst { "node_uname_info" in it }
            assertTrue(byPod in 0 until byHostname, query.promql)
        }
    }

    @Test
    fun workloadsMatchTheNamesTheirControllerGivesTheirPods() {
        assertEquals("web-[a-z0-9]{1,10}-[a-z0-9]{5}", PrometheusQueries.podPattern(GroupKind.DEPLOYMENT, "web"))
        assertEquals("db-[0-9]+", PrometheusQueries.podPattern(GroupKind.STATEFUL_SET, "db"))
        assertEquals("a[.]b-[a-z0-9]{5}", PrometheusQueries.podPattern(GroupKind.DAEMON_SET, "a.b"))
        assertEquals("job-[a-z0-9]{5}|job-[0-9]+-[a-z0-9]{5}", PrometheusQueries.podPattern(GroupKind.JOB, "job"))
        assertNull(PrometheusQueries.podPattern(GroupKind.CRON_JOB, "nightly"))
        val queries = PrometheusQueries.of(workload(GroupKind.STATEFUL_SET, "db"))!!
        assertEquals(listOf(PrometheusMeasure.CPU, PrometheusMeasure.MEMORY, PrometheusMeasure.RESTARTS), queries.map { it.measure })
        assertEquals(
            """sum(increase(kube_pod_container_status_restarts_total{namespace="shop",pod=~"db-[0-9]+"}[1h]))""",
            queries[2].promql,
        )
        assertEquals(PrometheusResultType.VECTOR, queries[2].type)
    }

    /**
     * The pod names Kubernetes gives, built as it builds them: the controller's prefix, cut by the API server to 58
     * characters (`names.SimpleNameGenerator`), then 5 random characters. Prometheus anchors a label's pattern at both ends,
     * as [Regex.matches] does.
     */
    @Test
    fun longNamesAndIndexedJobsMatchThePodNamesKubernetesGives() {
        fun generated(prefix: String) = prefix.take(58) + "x7k2p"
        fun matches(kind: GroupKind, name: String, pod: String) = Regex(PrometheusQueries.podPattern(kind, name)!!).matches(pod)
        val hash = "5d9c7b8f6d"
        for (length in listOf(3, 46, 47, 50, 56, 57, 58, 63, 80)) {
            val name = "w".repeat(length - 1) + "1"
            assertTrue(matches(GroupKind.DEPLOYMENT, name, generated("$name-$hash-")), "Deployment of $length characters")
            assertTrue(matches(GroupKind.DEPLOYMENT, name, generated("$name-6b4f9-")), "short hash, $length characters")
            assertTrue(matches(GroupKind.REPLICA_SET, name, generated("$name-")), "ReplicaSet of $length characters")
            assertTrue(matches(GroupKind.DAEMON_SET, name, generated("$name-")), "DaemonSet of $length characters")
            assertTrue(matches(GroupKind.JOB, name, generated("$name-")), "Job of $length characters")
            assertTrue(matches(GroupKind.JOB, name, generated("$name-41-")), "Indexed Job of $length characters")
            assertTrue(matches(GroupKind.JOB, name, generated("$name-99999-")), "Indexed Job of $length characters, last index")
        }
        val name = "payment-reconciliation-worker-eu-central-blue"
        assertTrue(matches(GroupKind.DEPLOYMENT, name, generated("$name-$hash-")))
        // Still only the owner's names: another prefix, a missing suffix or a longer one is no match.
        assertTrue(!matches(GroupKind.DEPLOYMENT, "web", "web-x7k2p"))
        assertTrue(!matches(GroupKind.DEPLOYMENT, "web", "webapp-$hash-x7k2p"))
        assertTrue(!matches(GroupKind.JOB, "job", "job-41"))
        assertTrue(!matches(GroupKind.DAEMON_SET, "agent", "agent-x7k2p9"))
        assertTrue(!matches(GroupKind.DAEMON_SET, "w".repeat(70), "w".repeat(57) + "x7k2p"))
    }

    @Test
    fun namesThatCouldChangeTheQueryGetNone() {
        assertNull(PrometheusQueries.of(UsageTarget.Pod("shop", "a\"b")))
        assertNull(PrometheusQueries.of(UsageTarget.Pod("shop", "a}b")))
        assertNull(PrometheusQueries.of(UsageTarget.Pod("shop", "A")))
        assertNull(PrometheusQueries.of(UsageTarget.Pod("Shop", "a")))
        assertNull(PrometheusQueries.of(UsageTarget.Node("n|m")))
        assertNull(PrometheusQueries.of(workload(GroupKind.DEPLOYMENT, "web.*")))
        assertNull(PrometheusQueries.of(UsageTarget.Pod("shop", "a".repeat(254))))
        assertNull(PrometheusQueries.of(UsageTarget.Nodes))
        assertNull(PrometheusQueries.of(UsageTarget.Pods("shop")))
    }
}
