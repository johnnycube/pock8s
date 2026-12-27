package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TlsPreview
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import kotlin.time.Instant

/** Shared test data. Kinds, clusters, rows, objects, events and kubeconfig previews that read like real ones. */
object Fixtures {
    val Now: Instant = Instant.parse("2026-12-05T10:00:00Z")

    /** What discovery lists for these kinds on a real server: every one can be read, changed and deleted. */
    private val readVerbs = setOf("create", "delete", "deletecollection", "get", "list", "patch", "update", "watch")

    val pods: ResourceType = ResourceType(
        gvk("", "v1", "Pod"),
        "pods",
        namespaced = true,
        verbs = readVerbs,
        singular = "pod",
        shortNames = listOf("po"),
        categories = listOf("all"),
        subresources = setOf("log", "exec", "status"),
    )
    val services: ResourceType = ResourceType(
        gvk("", "v1", "Service"),
        "services",
        namespaced = true,
        verbs = readVerbs,
        singular = "service",
        shortNames = listOf("svc"),
    )
    val namespaces: ResourceType = ResourceType(
        gvk("", "v1", "Namespace"),
        "namespaces",
        namespaced = false,
        verbs = readVerbs,
        singular = "namespace",
        shortNames = listOf("ns"),
    )
    val nodes: ResourceType = ResourceType(
        gvk("", "v1", "Node"),
        "nodes",
        namespaced = false,
        verbs = readVerbs,
        singular = "node",
        shortNames = listOf("no"),
    )
    val secrets: ResourceType = ResourceType(gvk("", "v1", "Secret"), "secrets", namespaced = true, verbs = readVerbs, singular = "secret")
    val events: ResourceType = ResourceType(
        gvk("", "v1", "Event"),
        "events",
        namespaced = true,
        verbs = readVerbs,
        singular = "event",
        shortNames = listOf("ev"),
    )
    val deployments: ResourceType = ResourceType(
        gvk("apps", "v1", "Deployment"),
        "deployments",
        namespaced = true,
        verbs = readVerbs,
        singular = "deployment",
        shortNames = listOf("deploy"),
        categories = listOf("all"),
        subresources = setOf("scale", "status"),
    )
    val jobs: ResourceType = ResourceType(gvk("batch", "v1", "Job"), "jobs", namespaced = true, verbs = readVerbs, singular = "job")
    val cronJobs: ResourceType = ResourceType(
        gvk("batch", "v1", "CronJob"),
        "cronjobs",
        namespaced = true,
        verbs = readVerbs,
        singular = "cronjob",
        shortNames = listOf("cj"),
    )

    /** An unknown CRD with a scale subresource and a short name nobody hard-coded. */
    val widgets: ResourceType = ResourceType(
        gvk("example.com", "v1", "Widget"),
        "widgets",
        namespaced = true,
        verbs = readVerbs,
        singular = "widget",
        shortNames = listOf("wd"),
        subresources = setOf("scale", "status"),
    )

    /** The same CRD in an older, non-preferred version. */
    val widgetsV1beta1: ResourceType = widgets.copy(gvk = gvk("example.com", "v1beta1", "Widget"), preferred = false)

    /** A CRD that unwisely uses `po` as its plural, to prove core kinds win. */
    val potatoes: ResourceType = ResourceType(gvk("farm.example.com", "v1", "Po"), "po", namespaced = true, verbs = readVerbs)

    val catalog: KindCatalog = KindCatalog(
        listOf(pods, services, namespaces, nodes, secrets, events, deployments, jobs, cronJobs, widgets, widgetsV1beta1),
    )

    /** A person as an OIDC cluster names one: an e-mail address and a group of their own. */
    val ada: AccessSubject = AccessSubject("ada@example.com", listOf("platform", "system:authenticated"))

    fun gvk(group: String, version: String, kind: String): GroupVersionKind = GroupVersionKind(GroupKind(group, kind), version)

    fun endpoint(server: String = "https://lab.example.com:6443", tls: TlsMode = TlsMode.Verified(TrustRoots.System)): Endpoint =
        Endpoint((ServerAddress.parse(server) as ServerAddress.Parsed.Valid).address, tls)

    fun cluster(
        id: String = "lab",
        name: String = "homelab",
        code: String = "LAB",
        environment: Environment = Environment.LAB,
        writePolicy: WritePolicy = WritePolicy.WRITE_WINDOW,
        // A server of its own per cluster id (`lab` is `https://lab.example.com:6443`): registrations of one server share
        // the strictest friction, so two fixture clusters are two servers unless a test says otherwise.
        endpoint: Endpoint = endpoint("https://${id.lowercase().replace(Regex("[^a-z0-9-]"), "-")}.example.com:6443"),
        auth: AuthRef = AuthRef.Token(VaultRef.forCluster(ClusterId(id), VaultRef.Purpose.TOKEN)),
        defaultNamespace: String? = null,
    ): ClusterConfig = ClusterConfig(
        profile = ClusterProfile(ClusterId(id), name, code, environment, writePolicy),
        endpoint = endpoint,
        auth = auth,
        defaultNamespace = defaultNamespace,
        addedAt = Now,
    )

    val podColumns: List<TableColumn> = listOf(
        TableColumn("Name", "string"),
        TableColumn("Ready", "string"),
        TableColumn("Status", "string"),
        TableColumn("Restarts", "integer"),
        TableColumn("Age", "string"),
        TableColumn("Node", "string", priority = 1),
    )

    fun podRow(
        name: String,
        namespace: String = "shop",
        state: HealthState = HealthState.HEALTHY,
        reason: String? = "Running",
        restarts: Long = 0,
        labels: Map<String, String> = mapOf("app" to name.substringBefore('-')),
        owners: List<OwnerRef> = emptyList(),
        createdAt: Instant = Now,
    ): ResourceRow {
        val ref = ObjectRef(GroupKind.POD, namespace, name)
        return ResourceRow(
            key = RowKey.of("uid-$namespace-$name", ref),
            ref = ref,
            uid = "uid-$namespace-$name",
            cells = listOf(
                CellValue.Text(name),
                CellValue.Text("1/1"),
                CellValue.Text(reason ?: ""),
                CellValue.Integer(restarts),
                CellValue.Text("5m"),
                CellValue.Text("node-1"),
            ),
            health = HealthVerdict(state, reason),
            labels = labels,
            createdAt = createdAt,
            owners = owners,
        )
    }

    fun podTable(vararg rows: ResourceRow): ResourceTable = ResourceTable(pods, podColumns, rows.toList())

    /** The server's table of events, each a name with its Type; no health, as nothing judges an event. */
    fun eventTable(vararg events: Pair<String, String>, type: ResourceType = this.events): ResourceTable = ResourceTable(
        type,
        listOf(TableColumn("Last Seen", "string"), TableColumn("Type", "string"), TableColumn("Reason", "string")),
        events.map { (name, severity) ->
            val ref = ObjectRef(type.groupKind, "shop", name)
            ResourceRow(
                key = RowKey.of("uid-$name", ref),
                ref = ref,
                uid = "uid-$name",
                cells = listOf(CellValue.Text("2m"), CellValue.Text(severity), CellValue.Text("BackOff")),
                health = HealthVerdict(HealthState.UNKNOWN, null),
                labels = emptyMap(),
                createdAt = Now,
                owners = emptyList(),
            )
        },
    )

    /** A CRD's printer columns as the server sends them: no descriptor in sight. */
    val widgetColumns: List<TableColumn> = listOf(
        TableColumn("Name", "string"),
        TableColumn("Ready", "string"),
        TableColumn("Age", "string"),
    )

    /**
     * A widget's row as a list that keeps `spec` and `status` has it: [size] and [phase] in its kept part, [resourceVersion]
     * telling the memo whether it changed.
     */
    fun widgetRow(
        name: String,
        namespace: String = "shop",
        size: Int = 1,
        phase: String = "Running",
        resourceVersion: String = "1",
        state: HealthState = HealthState.UNKNOWN,
        ready: String = "True",
    ): ResourceRow {
        val ref = ObjectRef(widgets.groupKind, namespace, name)
        return ResourceRow(
            key = RowKey.of("uid-widget-$namespace-$name", ref),
            ref = ref,
            uid = "uid-widget-$namespace-$name",
            cells = listOf(CellValue.Text(name), CellValue.Text(ready), CellValue.Text("5m")),
            health = HealthVerdict(state),
            createdAt = Now,
            resourceVersion = resourceVersion,
            kept = fields(
                "apiVersion" to FieldNode.Text("example.com/v1"),
                "kind" to FieldNode.Text("Widget"),
                "spec" to fields("size" to FieldNode.Numeric("$size")),
                "status" to fields("phase" to FieldNode.Text(phase)),
            ),
        )
    }

    fun widgetTable(vararg rows: ResourceRow): ResourceTable = ResourceTable(widgets, widgetColumns, rows.toList())

    fun namespaceTable(vararg names: String): ResourceTable = ResourceTable(
        namespaces,
        listOf(TableColumn("Name", "string"), TableColumn("Status", "string")),
        names.map { name ->
            val ref = ObjectRef(GroupKind.NAMESPACE, null, name)
            ResourceRow(
                key = RowKey.of("uid-ns-$name", ref),
                ref = ref,
                uid = "uid-ns-$name",
                cells = listOf(CellValue.Text(name), CellValue.Text("Active")),
                health = HealthVerdict(HealthState.HEALTHY),
            )
        },
    )

    fun fields(vararg entries: Pair<String, FieldNode>): FieldNode.Fields = FieldNode.Fields(entries.map { Field(it.first, it.second) })

    fun text(value: String): FieldNode.Text = FieldNode.Text(value)

    /** A Deployment `api` in `shop` selecting `app=api,tier in (web)`. */
    fun deploymentDetail(name: String = "api", namespace: String = "shop"): ObjectDetail = ObjectDetail(
        ref = ObjectRef(GroupKind.DEPLOYMENT, namespace, name),
        uid = "uid-deploy-$name",
        resourceVersion = "42",
        content = fields(
            "metadata" to fields("name" to text(name), "namespace" to text(namespace)),
            "spec" to fields(
                "replicas" to FieldNode.Numeric("3"),
                "selector" to fields(
                    "matchLabels" to fields("app" to text(name)),
                    "matchExpressions" to FieldNode.Items(
                        listOf(
                            fields("key" to text("tier"), "operator" to text("In"), "values" to FieldNode.Items(listOf(text("web")))),
                        ),
                    ),
                ),
            ),
        ),
    )

    fun serviceDetail(name: String = "api", namespace: String = "shop"): ObjectDetail = ObjectDetail(
        ref = ObjectRef(GroupKind.SERVICE, namespace, name),
        uid = "uid-svc-$name",
        resourceVersion = "7",
        content = fields("spec" to fields("selector" to fields("app" to text(name)))),
    )

    fun widgetDetail(name: String = "blue", namespace: String = "shop"): ObjectDetail = ObjectDetail(
        ref = ObjectRef(widgets.groupKind, namespace, name),
        uid = "uid-widget-$name",
        resourceVersion = "3",
        // No conditions, so no health, as the adapter reads it.
        health = HealthVerdict.None,
        content = fields("spec" to fields("size" to FieldNode.Numeric("2"))),
    )

    /** A Secret with data, stringData and a last-applied annotation that repeats the data. */
    fun secretDetail(name: String = "db", namespace: String = "shop"): ObjectDetail = ObjectDetail(
        ref = ObjectRef(GroupKind.SECRET, namespace, name),
        uid = "uid-secret-$name",
        resourceVersion = "9",
        health = HealthVerdict.None,
        annotations = mapOf("kubectl.kubernetes.io/last-applied-configuration" to "{\"data\":{\"password\":\"aHVudGVyMg==\"}}"),
        content = fields(
            "metadata" to fields(
                "name" to text(name),
                "annotations" to fields(
                    "kubectl.kubernetes.io/last-applied-configuration" to text("{\"data\":{\"password\":\"aHVudGVyMg==\"}}"),
                ),
                "managedFields" to FieldNode.Items(emptyList()),
            ),
            "type" to text("Opaque"),
            "data" to fields("password" to text("aHVudGVyMg==")),
            "stringData" to fields("user" to text("admin")),
        ),
    )

    fun event(
        reason: String,
        involved: ObjectRef = ObjectRef(GroupKind.POD, "shop", "api-1"),
        type: EventType = EventType.NORMAL,
        count: Int = 1,
        lastSeen: Instant = Now,
        message: String = "$reason happened",
        key: String = "ev-$reason-${involved.name}-$lastSeen",
    ): KubeEvent = KubeEvent(key, involved, type, reason, message, count, firstSeen = lastSeen, lastSeen = lastSeen, source = "kubelet")

    fun tokenContext(
        name: String = "homelab",
        server: String = "https://lab.example.com:6443",
        namespace: String? = null,
        tls: TlsPreview = TlsPreview(TlsPreviewMode.CUSTOM_CA, caPem = "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----"),
        issues: List<ImportIssue> = emptyList(),
    ): ContextPreview = ContextPreview(
        contextName = name,
        clusterName = name,
        userName = "$name-admin",
        server = server,
        serverAddress = (ServerAddress.parse(server) as? ServerAddress.Parsed.Valid)?.address,
        namespace = namespace,
        tls = tls,
        auth = AuthPreview.Token,
        credential = ImportedCredential.Token(SecretValue("token-of-$name")),
        issues = issues,
    )

    fun oidcContext(
        name: String,
        server: String,
        issuer: String = "https://login.example.com/realms/ops",
        clientId: String = "kubernetes",
        embeddedTokens: Boolean = false,
    ): ContextPreview = ContextPreview(
        contextName = name,
        clusterName = name,
        userName = "oidc",
        server = server,
        serverAddress = (ServerAddress.parse(server) as? ServerAddress.Parsed.Valid)?.address,
        tls = TlsPreview(TlsPreviewMode.SYSTEM_ROOTS),
        auth = AuthPreview.Oidc(
            issuer,
            issuer.substringAfter("://").substringBefore('/'),
            clientId,
            listOf("openid", "email"),
            embeddedTokens,
        ),
        credential = if (embeddedTokens) {
            ImportedCredential.Oidc(clientSecret = null, refreshToken = SecretValue("refresh-$name"), idToken = SecretValue("id-$name"))
        } else {
            null
        },
        issues = if (embeddedTokens) listOf(ImportIssue.EmbeddedOidcTokens) else emptyList(),
    )

    /** One confirmed delete of a pod on a production cluster, as the action log stores it. */
    fun actionLogEntry(
        at: Instant = Now,
        outcome: ActionOutcome = ActionOutcome.SUCCEEDED,
        attempt: String = "attempt-1",
    ): ActionLogEntry = ActionLogEntry(
        at = at,
        attempt = attempt,
        cluster = ClusterId("prod"),
        clusterCode = "PRD",
        clusterName = "prod-eu-1",
        environment = Environment.PRODUCTION,
        identity = "ada@example.com",
        verb = ActionVerb.DELETE,
        target = GroupKind.POD,
        namespace = "shop",
        names = listOf("api-1"),
        subresource = null,
        tier = RiskTier.T2_DESTRUCTIVE_SMALL,
        dryRun = false,
        outcome = outcome,
    )
}
