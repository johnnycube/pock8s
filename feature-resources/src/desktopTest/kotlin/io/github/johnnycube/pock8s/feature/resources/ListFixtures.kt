package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.OfferedActions
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.descriptor.BrokenDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.descriptor.ComfortColumn
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ColumnSource
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.MetricsUnavailable
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.QuickFilter
import io.github.johnnycube.pock8s.domain.model.QuickFilters
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.model.RowView
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.model.UsageKey
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.HealthInput
import io.github.johnnycube.pock8s.domain.status.HealthRules
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.time.Duration.Companion.minutes

/** Display states built the way the ViewModel builds them, for screen tests that need no use cases. */
object ListFixtures {
    val lab = ClusterId("lab")
    val now = Fixtures.Now

    val pods: ResourceTable = Fixtures.podTable(
        Fixtures.podRow("api-7d9f8-x2k4q", restarts = 0),
        Fixtures.podRow("api-7d9f8-q8w2e", state = HealthState.FAILED, reason = "CrashLoopBackOff", restarts = 14),
        Fixtures.podRow("web-5c6b7-m3n4p", state = HealthState.WARNING, reason = "Restarting", restarts = 3),
        Fixtures.podRow("worker-0", state = HealthState.PROGRESSING, reason = "ContainerCreating"),
        Fixtures.podRow("backup-29871-abcde", state = HealthState.SUSPENDED, reason = null),
        Fixtures.podRow("legacy-‮evil‬-pod", state = HealthState.UNKNOWN, reason = "Unknown"),
        Fixtures.podRow("cache-0"),
        Fixtures.podRow("cache-1"),
    )

    /** Two deployments' pods of one name in two namespaces, which only the namespace tells apart. */
    val podsOfAllNamespaces: ResourceTable = Fixtures.podTable(
        Fixtures.podRow("postgres-0", namespace = "billing"),
        Fixtures.podRow("postgres-0", namespace = "shop", state = HealthState.FAILED, reason = "CrashLoopBackOff", restarts = 14),
        Fixtures.podRow("web-5c6b7-m3n4p", namespace = "observability-and-tracing", state = HealthState.WARNING, reason = "Restarting"),
        Fixtures.podRow("web-5c6b7-x2k4q", namespace = "shop"),
    )

    /** Two pods of one Deployment whose names differ only in the last characters. */
    val longNames: ResourceTable = Fixtures.podTable(
        Fixtures.podRow("ingress-nginx-controller-admission-7d9f8c6b5-m3n4p", state = HealthState.FAILED, reason = "CrashLoopBackOff"),
        Fixtures.podRow("ingress-nginx-controller-admission-7d9f8c6b5-x2k4q"),
    )

    /** ConfigMaps: a kind without health. */
    val configMaps: ResourceTable = ResourceTable(
        ListHarness.configMaps,
        listOf(TableColumn("Name", "string"), TableColumn("Data", "integer"), TableColumn("Age", "string")),
        listOf("feature-flags" to 12L, "kube-root-ca.crt" to 1L, "nginx" to 3L).map { (name, keys) ->
            val ref = ObjectRef(ListHarness.configMaps.groupKind, "shop", name)
            ResourceRow(
                key = RowKey.of("uid-$name", ref),
                ref = ref,
                uid = "uid-$name",
                cells = listOf(CellValue.Text(name), CellValue.Integer(keys), CellValue.Text("14d")),
                health = HealthRules.evaluate(HealthInput(ListHarness.configMaps.groupKind)),
            )
        },
    )

    fun ready(
        table: ResourceTable = pods,
        prefs: ListPrefs = ListPrefs(),
        drills: Boolean = true,
        allNamespaces: Boolean = false,
    ): ResourceListState {
        val visible = RowView.apply(table, prefs, allNamespaces)
        val filters = QuickFilters(table.type.groupKind, table)
        return ResourceListState(
            clusterId = lab,
            kindLabel = table.type.plural,
            scope = if (allNamespaces) NamespaceScope.All else NamespaceScope.Named("shop"),
            phase = ListPhase.Ready,
            columns = RowModels.columns(table, allNamespaces),
            rows = RowModels.build(table, visible, allNamespaces),
            health = table.rows.isEmpty() || table.rows.any { it.health.judged },
            totalRows = table.rows.size,
            sort = prefs.sort,
            filter = FilterModel(
                draft = prefs.text?.pattern.orEmpty(),
                text = prefs.text?.pattern,
                quick = prefs.quickFilters,
                offered = filters.offered,
                failing = filters.count(QuickFilter.FAILING),
                warnings = filters.count(QuickFilter.WARNINGS),
            ),
            drills = drills,
            now = now,
        )
    }

    /** [podsWithUsage] with the pods that use most CPU on top. */
    fun podsByCpu(): ResourceListState = podsWithUsage().let { state ->
        val order = SortOrder(SortKey.Cpu, descending = true)
        val sorted = RowView.sort(pods, pods.rows, order, (state.usage as UsageState.Ready).usage)
        state.copy(sort = order, rows = RowModels.build(pods, sorted, false))
    }

    /** Sixty pods, more than any window shows; the last by name uses the most CPU. */
    fun manyByName(): ResourceListState = many(SortOrder())

    fun manyByCpu(descending: Boolean = true): ResourceListState = many(SortOrder(SortKey.Cpu, descending))

    private fun many(order: SortOrder): ResourceListState {
        val table = ListHarness.manyPods(60)
        val usage = table.rows.mapIndexed { index, row ->
            UsageKey(row.ref.kind, row.ref.namespace, row.ref.name) to Usage((index + 1) * 1_000_000L, (index + 1) * 1024L * 1024)
        }.toMap()
        return ready(table).copy(
            sort = order,
            usage = UsageState.Ready(usage, now),
            rows = RowModels.build(table, RowView.sort(table, table.rows, order, usage), false),
        )
    }

    /** The columns `kubectl get pods -o wide` has on a current server: Restarts is a text there, with an age. */
    val widePods: ResourceTable = pods.copy(
        columns = listOf(
            TableColumn("Name", "string"),
            TableColumn("Ready", "string"),
            TableColumn("Status", "string"),
            TableColumn("Restarts", "string"),
            TableColumn("Age", "string"),
            TableColumn("IP", "string", priority = 1),
            TableColumn("Node", "string", priority = 1),
            TableColumn("Nominated Node", "string", priority = 1),
            TableColumn("Readiness Gates", "string", priority = 1),
        ),
        rows = pods.rows.mapIndexed { index, row ->
            row.copy(
                cells = row.cells.take(3) +
                    listOf(if (index == 1) "17 (5m31s ago)" else "0", "5m", "10.42.0.1$index", "k3d-lab-server-0", "<none>", "<none>")
                        .map(CellValue::Text),
            )
        },
    )

    /** [widePods] with their usage: the twelve columns of a pod list on a cluster with metrics-server. */
    fun widePodsWithUsage(): ResourceListState = podsWithUsage().let { ready(widePods).copy(usage = it.usage) }

    /** The pods with metrics-server's usage: one pod has no value yet, and the last read failed a minute ago. */
    fun podsWithUsage(stale: Boolean = false): ResourceListState = ready(drills = false).let { state ->
        val usage = state.rows.filter { it.ref.name != "worker-0" }.mapIndexed { index, row ->
            UsageKey(row.ref.kind, row.ref.namespace, row.ref.name) to Usage((index + 1) * 37_000_000L, (index + 2) * 61L * 1024 * 1024)
        }.toMap()
        val failure = KubeFailure.Timeout.takeIf { stale }
        state.copy(usage = UsageState.Ready(usage, if (stale) now - 1.minutes else now, stale = failure))
    }

    /** The pods while metrics.k8s.io is registered but its APIService is not available. */
    fun podsUsageUnavailable(): ResourceListState =
        ready(drills = false).copy(usage = UsageState.Unavailable(MetricsUnavailable.NOT_AVAILABLE, "MissingEndpoints"))

    fun deployments(): ResourceListState = ready(
        ListHarness.deploymentTable(
            ListHarness.deploymentRow("api"),
            ListHarness.deploymentRow("checkout", ready = 1, desired = 3, state = HealthState.WARNING),
            ListHarness.deploymentRow("payments", ready = 0, desired = 2, state = HealthState.FAILED),
            ListHarness.deploymentRow("web"),
        ),
    )

    /** The widget descriptor of the descriptor goldens: a status column that replaces the server's Ready, a number, an age. */
    val widgetEntry: ComfortEntry = ComfortEntry(
        Fixtures.widgets.groupKind,
        "widget-pack",
        DescriptorOrigin.BUILT_IN,
        "flux pack",
        columns = listOf(
            ComfortColumn("Ready", CellFormat.STATUS, replaces = "Ready", primary = true),
            ComfortColumn("Size", CellFormat.NUMBER),
            ComfortColumn("Synced", CellFormat.AGE),
        ),
    )

    /**
     * Widgets as `ObserveDescribedList` hands them over with [widgetEntry] applied: the server's columns, its Ready moved
     * to the wide set, then the descriptor's typed cells and its health. Built by hand, as the domain's description is
     * its own; `ObserveDescribedListTest` holds that one to the same shape.
     */
    fun describedWidgets(): ResourceTable {
        val columns = Fixtures.widgetColumns.map { if (it.name == "Ready") it.copy(priority = 1, replacedBy = "Ready") else it } + listOf(
            TableColumn("Ready", "string", source = ColumnSource.DESCRIPTOR, primary = true, cellFormat = CellFormat.STATUS),
            TableColumn("Size", "number", source = ColumnSource.DESCRIPTOR, cellFormat = CellFormat.NUMBER),
            TableColumn("Synced", "string", source = ColumnSource.DESCRIPTOR, cellFormat = CellFormat.AGE),
        )
        fun row(name: String, ready: String, size: CellValue, synced: CellValue, state: HealthState, reason: String? = null) =
            Fixtures.widgetRow(name, ready = ready).let { row ->
                row.copy(cells = row.cells + listOf(CellValue.Text(ready), size, synced), health = HealthVerdict(state, reason))
            }
        return ResourceTable(
            Fixtures.widgets,
            columns,
            listOf(
                row("blue", "True", CellValue.Integer(3), CellValue.Time(now - 4.minutes), HealthState.HEALTHY),
                row("green", "False", CellValue.Integer(12), CellValue.Time(now - 2.minutes), HealthState.FAILED, "ReconcileFailed"),
                row("red-‮evil‬", "Unknown", CellValue.Decimal(1.5), CellValue.Missing, HealthState.PROGRESSING),
                row("yellow", "", CellValue.Missing, CellValue.Missing, HealthState.SUSPENDED),
            ),
        )
    }

    fun described(
        comfort: KindComfort = KindComfort.Applied(
            widgetEntry,
        ),
        unread: Int = 0,
        prefs: ListPrefs = ListPrefs(),
    ): ResourceListState =
        ready(
            if (comfort is KindComfort.Applied) describedWidgets() else Fixtures.widgetTable(*genericWidgets()),
            prefs = prefs,
            drills = false,
        )
            .copy(comfort = comfort, unread = unread)

    /** The same widgets as the server lists them, for a descriptor that is not used. */
    fun genericWidgets() = arrayOf(
        Fixtures.widgetRow("blue", state = HealthState.HEALTHY),
        Fixtures.widgetRow("green", ready = "False", state = HealthState.FAILED),
        Fixtures.widgetRow("red", ready = "Unknown"),
    )

    val brokenWidget: KindComfort.Broken = KindComfort.Broken(
        BrokenDescriptor(
            DescriptorOrigin.USER,
            "widgets.yaml",
            0,
            "my-widgets",
            Fixtures.widgets.groupKind,
            DescriptorProblem(DescriptorProblem.Code.UNKNOWN_VALUE, "spec.columns[1].as", 12, listOf("text, status, flag, age, number")),
        ),
    )

    val mismatchedWidget: KindComfort.Mismatch = KindComfort.Mismatch(widgetEntry.copy(versions = setOf("v1beta2")), "v1")

    fun unreachable(reconnecting: Boolean = true): ResourceListState =
        ready().copy(phase = ListPhase.Unreachable(now - 3.minutes, KubeFailure.Unreachable("no route"), reconnecting))

    fun forbidden(): ResourceListState = ResourceListState(
        clusterId = lab,
        kindLabel = "secrets",
        scope = NamespaceScope.Named("shop"),
        phase = ListPhase.Forbidden(
            KubeFailure.Forbidden(AccessQuery("list", "", "secrets"), "shop", Fixtures.ada),
        ),
        now = now,
    )

    /** The namespaces of the demo cluster. */
    fun demoNamespaces(): ResourceListState = ready(Fixtures.namespaceTable("default", "kube-system", "monitoring", "shop"), drills = false)
        .copy(clusterId = ClusterId.DEMO, scope = NamespaceScope.ClusterWide)

    /** The sheet of a namespace on the demo cluster, where "Apply YAML here" is disabled. */
    fun demoNamespaceSheet(): ResourceListState = demoNamespaces().let { state ->
        state.copy(sheet = ActionSheetModel(row = state.rows.last(), cluster = "DEMO", drill = false, writes = emptyList(), demo = true))
    }

    fun withSheet(state: ResourceListState = deployments(), logs: LogsActionModel = LogsActionModel()): ResourceListState = state.copy(
        sheet = ActionSheetModel(
            row = state.rows.first(),
            cluster = "LAB",
            drill = true,
            logs = logs,
            writes = deploymentWrites { query ->
                MissingPermission(query, "shop", Fixtures.ada).takeIf { query.verb == "delete" }
            },
        ),
    )

    /**
     * The sheet of a deployment as one of the three test roles gets it: the same table of permissions and the same
     * rules the ViewModel asks, which `theSheetOfTheThreeRolesDisablesWhatEachMayNotDo` holds it to.
     */
    fun withSheetOf(role: AccessRole, state: ResourceListState = deployments()): ResourceListState {
        val row = state.rows.first()

        // As the permission cache answers: the denial says whom it was made to, for the command an admin pastes.
        fun missing(query: AccessQuery) =
            (role.rules.check(query, row.ref.namespace) as? AccessAnswer.Denied)?.missing?.copy(subject = role.subject)
        return state.copy(
            sheet = ActionSheetModel(
                row = state.rows.first(),
                cluster = "LAB",
                drill = true,
                logs = LogsActionModel(missing(ActionPermissions.logs(row.ref))),
                writes = deploymentWrites(row.ref.name, ::missing),
            ),
        )
    }

    /**
     * The writes of a running deployment as the sheet lists them once it read the object: pause, not resume; the
     * YAML edit before delete, which is last.
     */
    fun deploymentWrites(name: String = "api", missing: (AccessQuery) -> MissingPermission?): List<WriteActionModel> {
        val offered = OfferedActions.of(Fixtures.deployments, name, Fixtures.deploymentDetail(name))
            .map { WriteActionModel(it.action, missing(it.permission)) }
        val edit = WriteActionModel(null, missing(ActionPermissions.of(ActionVerb.UPDATE, Fixtures.deployments, name)))
        return offered.filter { it.action != StandardAction.DELETE } + edit + offered.filter { it.action == StandardAction.DELETE }
    }

    /** What the app puts in the pane; here a minimal stand-in, because features never depend on each other. */
    val stubDetail: DetailPane = { ref, _ ->
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(ref.label, style = MaterialTheme.typography.titleLarge.copy(fontFamily = Pock8sTheme.type.mono.fontFamily))
            Text("Detail pane (filled by the detail feature in the app)", color = Pock8sTheme.colors.textMuted)
        }
    }

    @Composable
    fun Screen(
        state: ResourceListState,
        withPane: Boolean = true,
        previous: ResourceListState? = null,
        onIntent: (ListIntent) -> Unit = {},
        keyboard: WindowInsets = WindowInsets.ime,
    ) {
        ResourceListScreen(
            state = state,
            onIntent = onIntent,
            selection = if (withPane) state.rows.firstOrNull()?.ref else null,
            detailPane = if (withPane) stubDetail else null,
            previous = previous,
            keyboard = keyboard,
        )
    }
}
