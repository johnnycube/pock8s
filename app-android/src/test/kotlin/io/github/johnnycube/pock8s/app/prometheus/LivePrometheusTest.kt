package io.github.johnnycube.pock8s.app.prometheus

import io.github.johnnycube.pock8s.app.descriptor.LiveFluxCluster
import io.github.johnnycube.pock8s.app.descriptor.LiveFluxCluster.Companion.eventually
import io.github.johnnycube.pock8s.data.observability.PrometheusDecoders
import io.github.johnnycube.pock8s.domain.model.ChartState
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NoAnswerReason
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusDenial
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.usecase.prometheus.DetectPrometheus
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObservePrometheus
import io.github.johnnycube.pock8s.domain.usecase.prometheus.PrometheusDetections
import io.github.johnnycube.pock8s.domain.usecase.prometheus.PrometheusQueries
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URLEncoder
import java.nio.file.Files
import java.util.Base64
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The Prometheus charts against a throwaway k3d cluster (`POCK8S_IT_KUBECONFIG` and `POCK8S_IT_PROMETHEUS_CONTEXT`,
 * checked by [io.github.johnnycube.pock8s.domain.testing.LiveClusterGuard]). The test installs a single-pod Prometheus
 * that scrapes the kubelets' cAdvisor in its own namespace, with the label the detection looks for, and removes it at
 * the end, also when the test fails.
 *
 * Through the real gateway, session, decoder, [PrometheusDetections] and [ObservePrometheus]: the detection finds that one
 * Service without a choice, and Services that carry its label but do not select pods change nothing; the charts of a pod, a
 * node and a workload are read through the API server's Service proxy; the last point of each is what Prometheus itself
 * answers for the same query at the same time, asked by `kubectl get --raw` through the same proxy; the restarts chart is
 * empty, as there is no kube-state-metrics. Then every reason for having no charts: an endpoint with a wrong port or path, a
 * user who may not list Services or not read the proxy, a second Service with the label, no ready endpoint, and none at all.
 */
class LivePrometheusTest {
    private val cluster = LiveFluxCluster(context = System.getenv("POCK8S_IT_PROMETHEUS_CONTEXT").orEmpty())

    @Test
    fun theChartsAreWhatPrometheusAnswersThroughTheProxy() = runBlocking {
        cluster.assumeCluster()
        try {
            cluster.kubectl("apply", "-f", "-", input = MANIFEST)
            cluster.kubectl("rollout", "status", "deployment/prometheus", "-n", NAMESPACE, "--timeout=300s")
            val prometheusPod = cluster.kubectl(
                "get",
                "pods",
                "-n",
                NAMESPACE,
                "-l",
                "app.kubernetes.io/name=prometheus",
                "-o",
                "jsonpath={.items[0].metadata.name}",
            )
            val node = cluster.kubectl("get", "nodes", "-o", "jsonpath={.items[0].metadata.name}")
            val source = PrometheusEndpoint(NAMESPACE, "prometheus", "web")
            val found = PrometheusDetection.Found(source, FoundBy.PROMETHEUS_NAME)
            cluster.withSession { _, session, id ->
                cluster.kubectl("apply", "-f", "-", input = NOT_SELECTING)
                assertEquals(found, detect(id, session), "the one Service with the label that selects pods")
                val observe = observe(id, session)

                // The pod's own charts, once Prometheus has scraped twice (a rate needs two samples).
                val pod = UsageTarget.Pod(NAMESPACE, prometheusPod)
                val ready = eventually("the pod's charts", attempts = 240) {
                    ready(observe(id, pod)).takeIf { charts ->
                        charts.charts.all {
                            it.state is ChartState.Values &&
                                (it.state as ChartState.Values).points.isNotEmpty()
                        }
                    }
                }
                assertEquals(source to FoundBy.PROMETHEUS_NAME, ready.endpoint to ready.how)
                compare(pod, ready)

                // A node's own cgroup, by the node label the scrape writes.
                compare(
                    UsageTarget.Node(node),
                    eventually("the node's charts", attempts = 120) {
                        ready(observe(id, UsageTarget.Node(node))).takeIf { charts -> charts.charts.all { it.state is ChartState.Values } }
                    },
                )

                // A workload: the Deployment's pods by the names its ReplicaSet gives them; no kube-state-metrics, so no restarts.
                val workload = UsageTarget.Workload(
                    ObjectRef(GroupKind.DEPLOYMENT, NAMESPACE, "prometheus"),
                    "app.kubernetes.io/name=prometheus",
                )
                val charts = ready(observe(id, workload))
                compare(workload, charts)
                assertEquals(ChartState.Empty, charts.charts.single { it.measure == PrometheusMeasure.RESTARTS }.state)

                val custom = { endpoint: PrometheusEndpoint -> PrometheusSetting(PrometheusMode.CUSTOM, endpoint) }
                assertEquals(PrometheusDetection.Found(source, FoundBy.CUSTOM), detect(id, session, custom(source)))
                val answers = mapOf(
                    source.copy(port = "1234") to NoAnswerReason.Proxy(ProxyProblem.PORT_NOT_FOUND),
                    // Only a port's number is looked up in the Service; a name it does not have is a Service without endpoints.
                    source.copy(port = "grpc") to NoAnswerReason.Proxy(ProxyProblem.NO_ENDPOINTS),
                    source.copy(service = "nothing") to NoAnswerReason.Proxy(ProxyProblem.SERVICE_NOT_FOUND),
                    source.copy(pathPrefix = "/select/0/prometheus") to NoAnswerReason.Rejected(404),
                )
                for ((endpoint, why) in answers) {
                    assertEquals(PrometheusDetection.NoAnswer(endpoint, FoundBy.CUSTOM, why), detect(id, session, custom(endpoint)))
                }
            }

            whatAUserMayNotDoIsNamed(source)

            proxyIsAuthorizedByServiceAndPort(source)

            cluster.kubectl("scale", "deployment/prometheus", "-n", NAMESPACE, "--replicas=0")
            eventually("Prometheus gone", attempts = 120) {
                cluster.kubectl("get", "pods", "-n", NAMESPACE, "--no-headers", "--ignore-not-found").takeIf(String::isBlank)
            }
            cluster.withSession { _, session, id ->
                val state = withTimeout(2.minutes) {
                    observe(id, session)(id, UsageTarget.Node(node), 2.seconds).first { it !is PrometheusState.Loading }
                }
                println("LivePrometheusTest: with Prometheus stopped: $state")
                val stopped = PrometheusDetection.NoAnswer(source, FoundBy.PROMETHEUS_NAME, NoAnswerReason.Proxy(ProxyProblem.NO_ENDPOINTS))
                assertEquals(PrometheusState.Warning(stopped, dismissible = true), state, "no charts before it in this session")

                val second = PrometheusDetection.Found(source.copy(service = "prometheus-2"), FoundBy.PROMETHEUS_NAME)
                cluster.kubectl("apply", "-f", "-", input = SECOND)
                assertEquals(setOf(found, second), assertIs<PrometheusDetection.Ambiguous>(detect(id, session)).candidates.toSet())
                cluster.kubectl("delete", "services", "--all", "-n", NAMESPACE)
                assertEquals(PrometheusDetection.NotInstalled, detect(id, session))
            }
        } finally {
            cluster.kubectl("delete", "namespace", NAMESPACE, "--ignore-not-found", "--wait=true", "--timeout=180s")
            cluster.kubectl("delete", "clusterrolebinding,clusterrole", "-l", "pock8s-it=prometheus", "--ignore-not-found")
        }
    }

    /**
     * The name the app checks and names for the proxy, [PrometheusEndpoint.proxyName], is the one the API server authorizes
     * the proxy path by: a service account with `get` on `services/proxy` limited to `prometheus:web` reads through the
     * proxy, one limited to `prometheus` is refused. Asked as those accounts with the admin's impersonation.
     */
    private suspend fun proxyIsAuthorizedByServiceAndPort(source: PrometheusEndpoint) {
        val path = "/api/v1/namespaces/$NAMESPACE/services/${source.proxyName}/proxy/api/v1/query?query=up"
        for ((account, name) in listOf("by-port" to source.proxyName, "by-name" to source.service)) {
            cluster.kubectl("create", "serviceaccount", account, "-n", NAMESPACE)
            cluster.kubectl("create", "role", account, "-n", NAMESPACE, "--verb=get", "--resource=services/proxy", "--resource-name=$name")
            cluster.kubectl("create", "rolebinding", account, "-n", NAMESPACE, "--role=$account", "--serviceaccount=$NAMESPACE:$account")
        }
        val subject = { account: String -> "--as=system:serviceaccount:$NAMESPACE:$account" }
        val allowed = eventually("the proxy for the service account limited to ${source.proxyName}", attempts = 20) {
            runCatching { cluster.kubectl(subject("by-port"), "get", "--raw", path) }.getOrNull()
        }
        assertTrue(allowed.contains("\"status\":\"success\""), allowed)
        val refused = runCatching { cluster.kubectl(subject("by-name"), "get", "--raw", path) }
        assertTrue(refused.isFailure, "a rule for the Service's name alone allowed the proxy path")
        // The message the gateway tells the API server's own refusal by (a workload's 403 is Prometheus's).
        val message = refused.exceptionOrNull()?.message.orEmpty()
        assertTrue("services \"${source.proxyName}\" is forbidden: " in message, message)
        assertEquals(source.proxyName, PrometheusDetections.proxyQuery(source).name)
        println("LivePrometheusTest: services/proxy is authorized by ${source.proxyName}, not by ${source.service}")
    }

    /**
     * The charts render against kube-prometheus-stack, on a k3d cluster with the chart installed at its default values
     * (Grafana and Alertmanager off do not change Prometheus) in the namespace `POCK8S_IT_PROMETHEUS_STACK`. The test
     * installs nothing: the chart is large, so whoever runs it installs it with helm and removes it after. The two
     * Services in front of its Prometheus are found as one, its own; a node's charts come from node-exporter, as the
     * chart drops cAdvisor's root cgroup; a pod, a StatefulSet's pod and a Deployment have all their charts, restarts
     * from the chart's kube-state-metrics included; each last point is what Prometheus answers. On a cluster whose node
     * is registered under a name that is not its hostname (k3d with `--k3s-arg "--node-name=<name>@server:0"`), the
     * node's charts can come only from the join to kube-state-metrics's `kube_pod_info`.
     */
    @Test
    fun theChartsRenderAgainstKubePrometheusStack() = runBlocking {
        val namespace = System.getenv("POCK8S_IT_PROMETHEUS_STACK").orEmpty()
        assumeTrue("POCK8S_IT_PROMETHEUS_STACK names no namespace", namespace.isNotBlank())
        cluster.assumeCluster()
        val node = cluster.kubectl("get", "nodes", "-o", "jsonpath={.items[0].metadata.name}")
        val first = { kind: String, selector: String ->
            cluster.kubectl("get", kind, "-n", namespace, "-l", selector, "-o", "jsonpath={.items[0].metadata.name}")
        }
        val stackService = first("services", "app=kube-prometheus-stack-prometheus")
        val prometheusPod = first("pods", "app.kubernetes.io/name=prometheus")
        val stateMetrics = first("deployments", "app.kubernetes.io/name=kube-state-metrics")
        val source = PrometheusEndpoint(namespace, stackService, "http-web")
        cluster.withSession { _, session, id ->
            val found = PrometheusDetection.Found(source, FoundBy.KUBE_PROMETHEUS_STACK)
            assertEquals(found, detect(id, session), "the stack's own Service, not prometheus-operated too")
            val observe = observe(id, session)
            val targets = listOf(
                UsageTarget.Node(node),
                UsageTarget.Pod(namespace, prometheusPod),
                UsageTarget.Workload(
                    ObjectRef(GroupKind.DEPLOYMENT, namespace, stateMetrics),
                    "app.kubernetes.io/name=kube-state-metrics",
                ),
            )
            for (target in targets) {
                val charts = eventually("the charts of $target", attempts = 120) {
                    ready(observe(id, target)).takeIf { ready -> ready.charts.all { it.state is ChartState.Values } }
                }
                println("LivePrometheusTest: kube-prometheus-stack $target: ${charts.charts.map { it.measure }}")
                compare(target, charts)
            }
        }
    }

    /**
     * The last point of each chart of [target] is what Prometheus answers for the same built-in query at the same time,
     * asked through `kubectl get --raw` and the API server's proxy: CPU within a nanocore (the app rounds cores to
     * nanocores), memory to the byte.
     */
    private fun compare(target: UsageTarget, ready: PrometheusState.Ready) {
        val queries = requireNotNull(PrometheusQueries.of(target))
        for (chart in ready.charts) {
            val values = chart.state as? ChartState.Values ?: continue
            val query = queries.single { it.measure == chart.measure }
            val last = values.points.lastOrNull() ?: fail("${chart.measure} of $target has no point")
            val raw = cluster.kubectl(
                "get",
                "--raw",
                "/api/v1/namespaces/${ready.endpoint.namespace}/services/${ready.endpoint.proxyName}/proxy/api/v1/query?query=" +
                    URLEncoder.encode(query.promql, Charsets.UTF_8) + "&time=" + last.at.epochSeconds,
            )
            val answer = Json.parseToJsonElement(raw).jsonObject
            val value = answer.getValue("data").jsonObject.getValue("result").jsonArray.single()
                .jsonObject.getValue("value").jsonArray[1].jsonPrimitive.content.toDouble()
            val expected = if (chart.measure == PrometheusMeasure.CPU) (value * 1e9).roundToLong() else value.roundToLong()
            println(
                "LivePrometheusTest: $target ${chart.measure} at ${last.at}: app ${last.value}, Prometheus $expected (${values.points.size} points)",
            )
            assertTrue(abs(last.value - expected) <= 1, "${chart.measure} of $target: app ${last.value}, Prometheus $expected")
        }
    }

    private suspend fun ready(states: Flow<PrometheusState>): PrometheusState.Ready =
        withTimeout(1.minutes) { states.first { it !is PrometheusState.Loading } }.let { state ->
            state as? PrometheusState.Ready ?: fail("no charts: $state")
        }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    /** What the detection says of [setting], asked anew. */
    private suspend fun detect(
        id: ClusterId,
        session: ClusterSession,
        setting: PrometheusSetting = PrometheusSetting(),
    ): PrometheusDetection? {
        val sessions = OneSession(id, session)
        val store = FakeClusterSettingsStore().apply { setPrometheus(id, setting) }
        val detections = PrometheusDetections(sessions, store, FakeClusterRepository(), PrometheusDecoders.json(), Clock.System, scope)
        val outcome = withTimeout(1.minutes) { DetectPrometheus(sessions, store, detections)(id) }
        return assertIs<Outcome.Success<PrometheusDetection?>>(outcome).value.also { println("LivePrometheusTest: ${setting.mode}: $it") }
    }

    /** The charts as a cluster shows them whose settings were never touched. */
    private fun observe(id: ClusterId, session: ClusterSession): ObservePrometheus {
        val sessions = OneSession(id, session)
        val store = FakeClusterSettingsStore()
        val detections = PrometheusDetections(sessions, store, FakeClusterRepository(), PrometheusDecoders.json(), Clock.System, scope)
        return ObservePrometheus(sessions, store, detections, PrometheusDecoders.json(), Clock.System)
    }

    /**
     * A user of the cluster without a single right may not look for a Prometheus; one who may list Services finds it and may
     * not read it. The user is a certificate the cluster signs for this test, in a kubeconfig that is deleted after.
     */
    private suspend fun whatAUserMayNotDoIsNamed(source: PrometheusEndpoint) {
        val folder = Files.createTempDirectory("pock8s-it-user").toFile()
        try {
            val user = LiveFluxCluster(path = kubeconfigOf(USER, folder).path, context = cluster.context)
            user.assumeCluster()
            user.withSession { _, session, id ->
                val denied = assertIs<PrometheusDetection.NotAllowed>(detect(id, session))
                assertIs<PrometheusDenial.ListServices>(denied.what)
            }
            cluster.kubectl("create", "clusterrole", "$NAMESPACE-list", "--verb=list", "--resource=services")
            cluster.kubectl("label", "clusterrole", "$NAMESPACE-list", "pock8s-it=prometheus")
            cluster.kubectl("create", "clusterrolebinding", "$NAMESPACE-list", "--clusterrole=$NAMESPACE-list", "--user=$USER")
            cluster.kubectl("label", "clusterrolebinding", "$NAMESPACE-list", "pock8s-it=prometheus")
            user.withSession { _, session, id ->
                val denied = assertIs<PrometheusDetection.NotAllowed>(detect(id, session))
                assertEquals(source, assertIs<PrometheusDenial.Proxy>(denied.what).endpoint)
            }
        } finally {
            folder.deleteRecursively()
            cluster.kubectl("delete", "certificatesigningrequest", USER, "--ignore-not-found")
        }
    }

    /** The test's kubeconfig with [user]'s certificate in place of the admin's. */
    private suspend fun kubeconfigOf(user: String, folder: File): File {
        val key = File(folder, "user.key")
        val request = File(folder, "user.csr")
        val openssl = ProcessBuilder(
            "openssl", "req", "-new", "-newkey", "rsa:2048", "-nodes", "-keyout", key.path, "-out", request.path, "-subj", "/CN=$user",
        ).redirectErrorStream(true).redirectOutput(File(folder, "openssl.log")).start()
        check(openssl.waitFor() == 0) { "openssl made no certificate request" }
        val encode = { file: File -> Base64.getEncoder().encodeToString(file.readBytes()) }
        cluster.kubectl(
            "apply",
            "-f",
            "-",
            input = """
                apiVersion: certificates.k8s.io/v1
                kind: CertificateSigningRequest
                metadata:
                  name: $user
                spec:
                  request: ${encode(request)}
                  signerName: kubernetes.io/kube-apiserver-client
                  expirationSeconds: 3600
                  usages: ["client auth"]
            """.trimIndent(),
        )
        cluster.kubectl("certificate", "approve", user)
        val signed = eventually("the user's certificate") {
            cluster.kubectl("get", "certificatesigningrequest", user, "-o", "jsonpath={.status.certificate}").takeIf(String::isNotBlank)
        }
        return File(folder, "kubeconfig").apply {
            writeText(
                File(cluster.path).readText()
                    .replace(Regex("client-certificate-data: .*"), "client-certificate-data: $signed")
                    .replace(Regex("client-key-data: .*"), "client-key-data: ${encode(key)}"),
            )
        }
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
        const val NAMESPACE = "pock8s-it-prometheus"
        const val USER = "pock8s-it-prometheus-user"

        /** Two Services with the label whose author decides where they point: an outside name, and endpoints written by hand. */
        val NOT_SELECTING = """
            apiVersion: v1
            kind: Service
            metadata:
              name: elsewhere
              namespace: $NAMESPACE
              labels:
                app.kubernetes.io/name: prometheus
            spec:
              type: ExternalName
              externalName: prometheus.example.com
              ports:
                - name: web
                  port: 9090
            ---
            apiVersion: v1
            kind: Service
            metadata:
              name: by-hand
              namespace: $NAMESPACE
              labels:
                app.kubernetes.io/name: prometheus
            spec:
              ports:
                - name: web
                  port: 9090
        """.trimIndent()

        /** A second one that selects pods, as another install would add. */
        val SECOND = """
            apiVersion: v1
            kind: Service
            metadata:
              name: prometheus-2
              namespace: $NAMESPACE
              labels:
                app.kubernetes.io/name: prometheus
            spec:
              selector:
                app.kubernetes.io/name: prometheus
              ports:
                - name: web
                  port: 9090
        """.trimIndent()

        /**
         * A single-pod Prometheus that scrapes cAdvisor on every kubelet (role node, port 10250, the kubelet's own
         * certificate not verified, as on k3d), with the node's name as `node` and `instance`. Memory-bound and with an hour
         * of retention, for a laptop.
         */
        val MANIFEST = """
            apiVersion: v1
            kind: Namespace
            metadata:
              name: $NAMESPACE
            ---
            apiVersion: v1
            kind: ServiceAccount
            metadata:
              name: prometheus
              namespace: $NAMESPACE
            ---
            apiVersion: rbac.authorization.k8s.io/v1
            kind: ClusterRole
            metadata:
              name: pock8s-it-prometheus
              labels:
                pock8s-it: prometheus
            rules:
              - apiGroups: [""]
                resources: ["nodes", "nodes/metrics", "nodes/proxy"]
                verbs: ["get", "list", "watch"]
              - nonResourceURLs: ["/metrics", "/metrics/cadvisor"]
                verbs: ["get"]
            ---
            apiVersion: rbac.authorization.k8s.io/v1
            kind: ClusterRoleBinding
            metadata:
              name: pock8s-it-prometheus
              labels:
                pock8s-it: prometheus
            roleRef:
              apiGroup: rbac.authorization.k8s.io
              kind: ClusterRole
              name: pock8s-it-prometheus
            subjects:
              - kind: ServiceAccount
                name: prometheus
                namespace: $NAMESPACE
            ---
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: prometheus
              namespace: $NAMESPACE
            data:
              prometheus.yml: |
                global:
                  scrape_interval: 15s
                scrape_configs:
                  - job_name: cadvisor
                    scheme: https
                    metrics_path: /metrics/cadvisor
                    authorization:
                      credentials_file: /var/run/secrets/kubernetes.io/serviceaccount/token
                    tls_config:
                      insecure_skip_verify: true
                    kubernetes_sd_configs:
                      - role: node
                    relabel_configs:
                      - source_labels: [__meta_kubernetes_node_name]
                        target_label: node
                      - source_labels: [__meta_kubernetes_node_name]
                        target_label: instance
            ---
            apiVersion: apps/v1
            kind: Deployment
            metadata:
              name: prometheus
              namespace: $NAMESPACE
              labels:
                app.kubernetes.io/name: prometheus
            spec:
              replicas: 1
              selector:
                matchLabels:
                  app.kubernetes.io/name: prometheus
              template:
                metadata:
                  labels:
                    app.kubernetes.io/name: prometheus
                spec:
                  serviceAccountName: prometheus
                  containers:
                    - name: prometheus
                      image: $IMAGE
                      args:
                        - --config.file=/etc/prometheus/prometheus.yml
                        - --storage.tsdb.path=/prometheus
                        - --storage.tsdb.retention.time=1h
                      ports:
                        - name: web
                          containerPort: 9090
                      readinessProbe:
                        httpGet:
                          path: /-/ready
                          port: web
                      resources:
                        requests:
                          cpu: 50m
                          memory: 128Mi
                        limits:
                          memory: 384Mi
                      volumeMounts:
                        - name: config
                          mountPath: /etc/prometheus
                        - name: data
                          mountPath: /prometheus
                  volumes:
                    - name: config
                      configMap:
                        name: prometheus
                    - name: data
                      emptyDir: {}
            ---
            apiVersion: v1
            kind: Service
            metadata:
              name: prometheus
              namespace: $NAMESPACE
              labels:
                app.kubernetes.io/name: prometheus
            spec:
              selector:
                app.kubernetes.io/name: prometheus
              ports:
                - name: web
                  port: 9090
                  targetPort: web
        """.trimIndent()

        /** Prometheus's own image, pinned. */
        const val IMAGE = "quay.io/prometheus/prometheus:v3.5.0"
    }
}
