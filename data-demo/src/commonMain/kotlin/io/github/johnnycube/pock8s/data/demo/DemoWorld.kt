package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The demo cluster's one state, in memory. Every session of the demo reads the same world: the screens' session, and the short ones
 * Home opens for itself. All times are counted back from the moment the world begins, so the demo never looks old.
 *
 * The world: three nodes, and in `shop` a web front, an api of which one pod crashes because its database is away, and a
 * worker. So one pod is in CrashLoopBackOff and one Deployment is short of a replica; everything else is well.
 */
internal class DemoWorld(clock: Clock) {
    private val mutableState = MutableStateFlow(DemoStart(clock.now().wholeSeconds()).state())
    val state: StateFlow<DemoState> = mutableState.asStateFlow()

    companion object {
        /** The namespace the demo opens in. */
        const val SHOP = "shop"
        const val SYSTEM = "kube-system"
        const val VERSION = "v1.36.1"
    }
}

/** The API server writes times to the second. */
internal fun Instant.wholeSeconds(): Instant = this - nanosecondsOfSecond.nanoseconds

/** The state a world begins with at [now]. */
private class DemoStart(private val now: Instant) {
    private val nodes = listOf("demo-node-1", "demo-node-2", "demo-node-3")

    fun state(): DemoState {
        val workloads = shop() + system()
        return DemoState(namespaces() + nodeObjects() + workloads + services() + configMaps() + DemoEvents.of(DemoState(workloads), now))
    }

    private fun namespaces() = listOf("default", DemoWorld.SYSTEM, DemoWorld.SHOP).mapIndexed { index, name ->
        val age = if (name == DemoWorld.SHOP) 30.days else CLUSTER_AGE
        val labels = mapOf("kubernetes.io/metadata.name" to name)
        DemoNamespace(DemoMeta(GroupKind.NAMESPACE, null, name, ago(age), labels, version = index + 1L))
    }

    private fun nodeObjects() = nodes.mapIndexed { index, name ->
        val role = if (index == 0) mapOf("node-role.kubernetes.io/control-plane" to "") else emptyMap()
        val labels = mapOf("kubernetes.io/arch" to "arm64", "kubernetes.io/hostname" to name, "kubernetes.io/os" to "linux") + role
        val meta = DemoMeta(GroupKind.NODE, null, name, ago(CLUSTER_AGE - (index * 2).minutes), labels, version = 40L + index)
        DemoNode(meta, address = "192.0.2.${11 + index}", cpu = "4", memory = "8Gi")
    }

    private fun shop(): List<DemoObject> {
        val web = DemoContainer("web", image("web", "2.8.1"), port = 8080, cpu = "100m", memory = "64Mi")
        val api = DemoContainer("api", image("api", "1.4.2"), port = 9000, cpu = "250m", memory = "128Mi")
        val proxy = DemoContainer("proxy", image("proxy", "3.1.0"), port = 8080, cpu = "50m", memory = "32Mi")
        val worker = DemoContainer("worker", image("worker", "1.4.2"), cpu = "250m", memory = "256Mi")
        val crash = DemoRun.Crashing(restarts = 14, lastStart = ago(1.minutes + 21.seconds), since = ago(1.minutes + 12.seconds))
        return workload(DemoWorld.SHOP, "web", "6c9d8b7f54", listOf(web), 14.days, readinessSince = 14.days - 20.seconds) {
            listOf(pod("4kq7x", 1, 21, 14.days), pod("j8d2p", 2, 22, 14.days), pod("zw5hn", 1, 23, 2.days))
        } + workload(DemoWorld.SHOP, "api", "7f6d5c9b84", listOf(api, proxy), 2.days, readinessSince = 71.minutes) {
            listOf(pod("x2k4q", 2, 31, 2.days), pod("9mz7t", 1, 32, 2.days, crash))
        } + workload(DemoWorld.SHOP, "worker", "55c6d79f8b", listOf(worker), 25.minutes, readinessSince = 25.minutes - 15.seconds) {
            listOf(pod("ql8vp", 2, 41, 25.minutes))
        }
    }

    private fun system(): List<DemoObject> {
        val dns = DemoContainer("dns", image("cluster-dns", "1.12.0"), port = 5353, cpu = "100m", memory = "70Mi")
        return workload(DemoWorld.SYSTEM, "cluster-dns", "5d78c9869d", listOf(dns), CLUSTER_AGE, CLUSTER_AGE - 40.seconds) {
            listOf(pod("k6s8r", 0, 11, CLUSTER_AGE), pod("vtz4m", 1, 12, CLUSTER_AGE))
        }
    }

    /** A Deployment with its one ReplicaSet and the pods. */
    private fun workload(
        namespace: String,
        app: String,
        hash: String,
        containers: List<DemoContainer>,
        age: Duration,
        readinessSince: Duration,
        pods: Pods.() -> List<DemoPod>,
    ): List<DemoObject> {
        val deployment = ObjectRef(GroupKind.DEPLOYMENT, namespace, app)
        val replicaSet = ObjectRef(GroupKind.REPLICA_SET, namespace, "$app-$hash")
        val made = Pods(namespace, app, hash, replicaSet, containers).pods()
        val labels = mapOf("app" to app)
        val deploymentMeta = DemoMeta(GroupKind.DEPLOYMENT, namespace, app, ago(age), labels, version = 120, generation = 1)
        val replicaSetMeta = DemoMeta(
            GroupKind.REPLICA_SET,
            namespace,
            replicaSet.name,
            ago(age),
            labels + (POD_HASH to hash),
            owner = deployment,
            version = 118,
            generation = 1,
        )
        return listOf(
            DemoDeployment(deploymentMeta, app, made.size, containers, readinessSince = ago(readinessSince)),
            DemoReplicaSet(replicaSetMeta, app, hash, made.size, revision = 1, containers),
        ) + made
    }

    private inner class Pods(
        private val namespace: String,
        private val app: String,
        private val hash: String,
        private val replicaSet: ObjectRef,
        private val containers: List<DemoContainer>,
    ) {
        fun pod(suffix: String, node: Int, address: Int, age: Duration, run: DemoRun = DemoRun.Running(ago(age - 4.seconds))): DemoPod {
            val labels = mapOf("app" to app, POD_HASH to hash)
            val name = "${replicaSet.name}-$suffix"
            val meta = DemoMeta(GroupKind.POD, namespace, name, ago(age), labels, owner = replicaSet, version = 100L + address)
            return DemoPod(meta, containers, nodes[node], "198.51.100.$address", run)
        }
    }

    private fun services() = listOf(
        service("default", "kubernetes", null, 1, 443, 6443, CLUSTER_AGE),
        service(DemoWorld.SYSTEM, "cluster-dns", "cluster-dns", 10, 53, 5353, CLUSTER_AGE),
        service(DemoWorld.SHOP, "web", "web", 20, 80, 8080, 14.days),
        service(DemoWorld.SHOP, "api", "api", 21, 80, 8080, 2.days),
    )

    private fun service(namespace: String, name: String, app: String?, address: Int, port: Int, target: Int, age: Duration) = DemoService(
        DemoMeta(GroupKind.SERVICE, namespace, name, ago(age), app?.let { mapOf("app" to it) }.orEmpty(), version = 60L + address),
        app,
        "203.0.113.$address",
        port,
        target,
    )

    private fun configMaps() = listOf(
        configMap(DemoWorld.SHOP, "web-config", 14.days, mapOf("CURRENCY" to "EUR", "PAGE_SIZE" to "24", "THEME" to "light")),
        configMap(DemoWorld.SHOP, "api-config", 2.days, mapOf("config.yaml" to API_CONFIG)),
        configMap(DemoWorld.SHOP, "worker-config", 25.minutes, mapOf("CONCURRENCY" to "4", "QUEUE" to "orders")),
        configMap(DemoWorld.SYSTEM, "cluster-dns", CLUSTER_AGE, mapOf("zone" to "cluster.local")),
    )

    private fun configMap(namespace: String, name: String, age: Duration, data: Map<String, String>) =
        DemoConfigMap(DemoMeta(GroupKind.CONFIG_MAP, namespace, name, ago(age), version = 90), data)

    private fun ago(age: Duration): Instant = now - age

    private companion object {
        const val POD_HASH = "pod-template-hash"
        const val API_CONFIG = "database:\n  host: db.shop.svc\n  port: 5432\n  connectTimeout: 3s\nlog:\n  format: json\n  level: info\n"
        val CLUSTER_AGE = 92.days + 5.hours

        fun image(name: String, tag: String) = "registry.demo.pock8s.invalid/$name:$tag"
    }
}
