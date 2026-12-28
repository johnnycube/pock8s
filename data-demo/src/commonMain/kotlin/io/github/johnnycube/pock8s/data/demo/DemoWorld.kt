package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The demo cluster's one state, in memory. Every session of the demo reads the same world: the screens' session, and the short ones
 * Home opens for itself. All times are counted back from the moment the world begins, so the demo never looks old.
 *
 * The world: three nodes, and in `shop` a web front with its certificate, an api of which one pod crashes because the cache in its own
 * volume is damaged, and a worker, all installed with Helm. So one pod is in CrashLoopBackOff and one Deployment is short of a replica;
 * everything else is well.
 *
 * What takes time (a pod that starts, a container that crashes again) needs no one to carry it out: the state holds when things
 * began, and whoever looks sees what has become of them by then.
 */
internal class DemoWorld(private val clock: Clock) {
    private val stored = MutableStateFlow(DemoStart(clock.now().wholeSeconds()).state())

    /** Of the world as it began. */
    val helm = DemoHelm(stored.value)

    fun now(): DemoState = stored.value.at(clock.now())

    /** What a clock in the demo shows. */
    fun time(): Instant = clock.now()

    /** The world now, and again whenever somebody or time has changed it. */
    fun states(): Flow<DemoState> = flow {
        while (true) {
            val state = stored.value
            val now = clock.now()
            emit(state.at(now))
            // A clock that was set back makes the next change far away, one that stands still makes it due at once, again and again.
            val wait = state.nextChange(now)?.let { (it - clock.now()).coerceIn(SHORTEST_WAIT, DemoRun.CRASHES_EVERY) }
            if (wait == null) stored.first { it !== state } else withTimeoutOrNull(wait) { stored.first { it !== state } }
        }
    }

    /** Puts what [change] makes of the world in its place; null leaves it as it is. [change] may be asked again when another was faster. */
    fun change(change: (DemoChanges) -> DemoState?) {
        while (true) {
            val before = stored.value
            val now = clock.now().wholeSeconds()
            val after = change(DemoChanges(before.settled(now), now)) ?: return
            if (stored.compareAndSet(before, after)) return
        }
    }

    companion object {
        /** The namespace the demo opens in. */
        const val SHOP = "shop"
        const val SYSTEM = "kube-system"
        const val VERSION = "v1.36.1"

        /** Where the pods of `cluster-dns` listen, the only ones that are no web server. */
        const val DNS_PORT = 5353

        /** How long one pod of the api has been crashing: since then too few are ready. */
        val CRASHING_FOR = 71.minutes

        /** How every address of a Service begins, and the one of the API server. */
        const val SERVICES = "203.0.113."
        const val API_SERVER = "${SERVICES}1"

        private val SHORTEST_WAIT = 100.milliseconds
    }
}

/** The API server writes times to the second. */
internal fun Instant.wholeSeconds(): Instant = this - nanosecondsOfSecond.nanoseconds

/** The state a world begins with at [now]. */
private class DemoStart(private val now: Instant) {
    private val nodes = listOf("demo-node-1", "demo-node-2", "demo-node-3")

    fun state(): DemoState {
        val workloads = shop() + system()
        val rest = services() + configMaps() + certificates()
        return DemoState(namespaces() + nodeObjects() + workloads + rest + DemoEvents.of(DemoState(workloads), now))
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
        val webBefore = web.copy(image = image("web", "2.8.0"))
        val mounts = listOf(DemoMount("/etc/api", configMap = "api-config"), DemoMount("/var/cache/api"))
        val api = DemoContainer("api", image("api", "1.4.2"), port = 9000, cpu = "250m", memory = "128Mi", mounts)
        val proxy = DemoContainer("proxy", image("proxy", "3.1.0"), port = 8080, cpu = "50m", memory = "32Mi")
        val worker = DemoContainer("worker", image("worker", "1.4.2"), cpu = "250m", memory = "256Mi")
        val crash = DemoRun.Crashing(began = ago(DemoWorld.CRASHING_FOR), restarts = 14, lastStart = ago(1.minutes + 21.seconds))
        val webRollouts = listOf(
            Rollout("59c8d7f6b4", 14.days, "Install web 2.8.0", webBefore),
            Rollout("6c9d8b7f54", 2.days, "Update web to 2.8.1", web),
        )
        val apiRollouts = listOf(Rollout("7f6d5c9b84", 2.days, "Install api 1.4.2", api, proxy))
        val workerRollouts = listOf(Rollout("55c6d79f8b", 25.minutes, "Install worker 1.4.2", worker))
        return workload(DemoWorld.SHOP, "web", webRollouts, readinessSince = 14.days - 20.seconds) {
            listOf(pod("4kq7x", 1, 21, 2.days), pod("j8d2p", 2, 22, 2.days), pod("zw5hn", 1, 23, 1.days))
        } + workload(DemoWorld.SHOP, "api", apiRollouts, DemoWorld.CRASHING_FOR) {
            listOf(pod("x2k4q", 2, 31, 2.days), pod("9mz7t", 1, 32, 2.days, crash))
        } + workload(DemoWorld.SHOP, "worker", workerRollouts, readinessSince = 25.minutes - 15.seconds) {
            listOf(pod("ql8vp", 2, 41, 25.minutes))
        }
    }

    private fun system(): List<DemoObject> {
        val dns = DemoContainer("dns", image("cluster-dns", "1.12.0"), port = DemoWorld.DNS_PORT, cpu = "100m", memory = "70Mi")
        val rollouts = listOf(Rollout("5d78c9869d", CLUSTER_AGE, cause = null, dns))
        return workload(DemoWorld.SYSTEM, "cluster-dns", rollouts, CLUSTER_AGE - 40.seconds) {
            listOf(pod("k6s8r", 0, 11, CLUSTER_AGE), pod("vtz4m", 1, 12, CLUSTER_AGE))
        }
    }

    /** A pod template a Deployment got [age] ago; [cause] is what the chart notes as the reason. */
    private class Rollout(val hash: String, val age: Duration, val cause: String?, vararg val containers: DemoContainer)

    /** A Deployment with a ReplicaSet for each of its [rollouts], the oldest first, and the [pods] of the last one. */
    private fun workload(
        namespace: String,
        app: String,
        rollouts: List<Rollout>,
        readinessSince: Duration,
        pods: Pods.() -> List<DemoPod>,
    ): List<DemoObject> {
        val made = ago(rollouts.first().age)
        fun deployment(rollout: Rollout, generation: Long): DemoDeployment {
            val cause = rollout.cause?.let { mapOf(DemoContent.CHANGE_CAUSE to it) }.orEmpty()
            val meta =
                DemoMeta(GroupKind.DEPLOYMENT, namespace, app, made, mapOf("app" to app), cause, version = 120, generation = generation)
            return DemoDeployment(meta, app, replicas = 0, rollout.containers.toList(), readinessSince = ago(readinessSince))
        }
        val sets = rollouts.mapIndexed { index, rollout ->
            val number = index + 1L
            DemoReplicaSet.of(deployment(rollout, number), rollout.hash, number, ago(rollout.age), version = 118L - rollouts.size + number)
        }
        val running = Pods(sets.last()).pods()
        val deployment = deployment(rollouts.last(), generation = rollouts.size.toLong()).copy(replicas = running.size)
        return listOf(deployment) + sets.dropLast(1) + sets.last().copy(replicas = running.size) + running
    }

    private inner class Pods(private val of: DemoReplicaSet) {
        fun pod(suffix: String, node: Int, address: Int, age: Duration, run: DemoRun = DemoRun.Running(ago(age - DemoRun.STARTS_IN))) =
            DemoPod.of(of, suffix, ago(age), nodes[node], address, run, version = 100L + address)
    }

    private fun services() = listOf(
        service("default", "kubernetes", null, 1, 443, 6443, CLUSTER_AGE),
        service(DemoWorld.SYSTEM, "cluster-dns", "cluster-dns", 10, 53, DemoWorld.DNS_PORT, CLUSTER_AGE),
        service(DemoWorld.SHOP, "web", "web", 20, 80, 8080, 14.days),
        service(DemoWorld.SHOP, "api", "api", 21, 80, 8080, 2.days),
    )

    private fun service(namespace: String, name: String, app: String?, address: Int, port: Int, target: Int, age: Duration) = DemoService(
        DemoMeta(GroupKind.SERVICE, namespace, name, ago(age), app?.let { mapOf("app" to it) }.orEmpty(), version = 60L + address),
        app,
        "${DemoWorld.SERVICES}$address",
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

    /** The shop's own CA, which signs itself, and the certificate of the web front, which that CA signs. */
    private fun certificates(): List<DemoObject> {
        val meta = DemoMeta(DemoCatalog.CLUSTER_ISSUER, null, "self-signed", ago(30.days), version = 70, generation = 1)
        val selfSigned = DemoIssuer(meta, caSecret = null)
        val shopCa = DemoIssuer(shopMeta(DemoCatalog.ISSUER, "shop-ca"), caSecret = "shop-ca")
        val ca = DemoCertificate(
            shopMeta(DemoCatalog.CERTIFICATE, "shop-ca"),
            commonName = "Shop CA",
            dnsNames = emptyList(),
            issuer = selfSigned.ref,
            secret = "shop-ca",
            isCa = true,
            issuedAt = ago(14.days),
            lasts = 365.days,
        )
        val front = "shop.demo.pock8s.invalid"
        val web = DemoCertificate(
            shopMeta(DemoCatalog.CERTIFICATE, "web"),
            commonName = front,
            dnsNames = listOf(front, "www.$front"),
            issuer = shopCa.ref,
            secret = "web-tls",
            isCa = false,
            issuedAt = ago(14.days),
        )
        return listOf(selfSigned, shopCa, ca, web)
    }

    private fun shopMeta(kind: GroupKind, name: String) = DemoMeta(kind, DemoWorld.SHOP, name, ago(14.days), version = 71, generation = 1)

    private fun ago(age: Duration): Instant = now - age

    private companion object {
        const val API_CONFIG = "cache:\n  path: /var/cache/api\n" +
            "database:\n  host: db.demo.pock8s.invalid\n  port: 5432\n" +
            "log:\n  format: json\n  level: info\n"
        val CLUSTER_AGE = 92.days + 5.hours

        fun image(name: String, tag: String) = "registry.demo.pock8s.invalid/$name:$tag"
    }
}
