package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KeptFields
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.model.Usage
import io.github.johnnycube.pock8s.domain.time.ServerAge
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TimeSource

/** The lists of the demo, with the columns the API server prints for each kind. */
internal class DemoTables(private val clock: Clock, private val timeSource: TimeSource.WithComparableMarks) {
    /** A cell, and since when the age in it counts. */
    private class Cell(val value: CellValue, val began: Instant? = null)

    private class Column(name: String, type: String = "string", format: String? = null, wide: Boolean = false, val cell: (Shown) -> Cell) {
        val column = TableColumn(name, type, format, priority = if (wide) 1 else 0)
    }

    private inner class Shown(val item: DemoObject, val content: DemoContent) {
        private val now = clock.now()

        fun age(began: Instant) = Cell(CellValue.Text(ServerAge.format(now - began)), began)

        fun restarts(run: DemoRun): Cell {
            if (run !is DemoRun.Crashing) return text("0")
            return Cell(CellValue.Text("${run.restarts} (${ServerAge.format(now - run.since)} ago)"), run.since)
        }
    }

    fun table(type: ResourceType, items: List<DemoObject>, state: DemoState, keep: Set<ObjectPath>): ResourceTable {
        val columns = columns(type.groupKind)
        return ResourceTable(type, columns.map { it.column }, items.map { row(it, columns, DemoContent(state, it), keep) })
    }

    private fun row(item: DemoObject, columns: List<Column>, content: DemoContent, keep: Set<ObjectPath>): ResourceRow {
        val shown = Shown(item, content)
        val cells = columns.map { it.cell(shown) }
        val mark = timeSource.markNow()
        val now = clock.now()
        val kept = if (keep.isEmpty()) null else KeptFields.of(content.detail().content, keep)
        val tooLarge = kept != null && KeptFields.nodes(kept) > KeptFields.MAX_NODES
        return ResourceRow(
            key = RowKey.of(item.meta.uid, item.ref),
            ref = item.ref,
            uid = item.meta.uid,
            cells = cells.map { it.value },
            health = content.health,
            labels = item.meta.labels,
            createdAt = item.meta.createdAt,
            owners = content.owners(),
            resourceVersion = item.meta.version.toString(),
            kept = kept.takeUnless { tooLarge },
            keptTooLarge = tooLarge,
            since = buildMap { cells.forEachIndexed { index, cell -> cell.began?.let { put(index, mark - (now - it)) } } },
        )
    }

    private fun columns(kind: GroupKind): List<Column> = when (kind) {
        GroupKind.NAMESPACE -> listOf(name, Column("Status") { text("Active") }, age)
        GroupKind.NODE -> listOf(
            name,
            Column("Status") { text("Ready") },
            Column("Roles") { text(rolesOf(it.item)) },
            age,
            Column("Version") { text(DemoWorld.VERSION) },
            Column("Internal-IP", wide = true) { text(it.of<DemoNode>().address) },
        )
        GroupKind.POD -> listOf(
            name,
            Column("Ready") { row -> row.of<DemoPod>().let { pod -> text("${pod.containers.count(pod::runs)}/${pod.containers.size}") } },
            Column("Status") { text(statusOf(it.of())) },
            Column("Restarts") { it.restarts(it.of<DemoPod>().run) },
            age,
            Column("IP", wide = true) { text(addressOf(it.of())) },
            Column("Node", wide = true) { text(it.of<DemoPod>().node) },
        )
        GroupKind.DEPLOYMENT -> listOf(
            name,
            Column("Ready") { text("${it.content.readyPods}/${it.of<DemoDeployment>().replicas}") },
            Column("Up-to-date", "integer") { number(it.content.updatedPods) },
            Column("Available", "integer") { number(it.content.readyPods) },
            age,
        ) + containers { it.of<DemoDeployment>().containers } +
            Column("Selector", wide = true) { text("app=${it.of<DemoDeployment>().app}") }
        GroupKind.REPLICA_SET -> listOf(
            name,
            Column("Desired", "integer") { number(it.of<DemoReplicaSet>().replicas) },
            Column("Current", "integer") { number(it.content.pods.size) },
            Column("Ready", "integer") { number(it.content.readyPods) },
            age,
        ) + containers { it.of<DemoReplicaSet>().containers }
        GroupKind.SERVICE -> listOf(
            name,
            Column("Type") { text("ClusterIP") },
            Column("Cluster-IP") { text(it.of<DemoService>().address) },
            Column("External-IP") { text(NONE) },
            Column("Port(s)") { text("${it.of<DemoService>().port}/TCP") },
            age,
            Column("Selector", wide = true) { text(it.of<DemoService>().app?.let { app -> "app=$app" } ?: NONE) },
        )
        GroupKind.CONFIG_MAP -> listOf(name, Column("Data", "integer") { number(it.of<DemoConfigMap>().data.size) }, age)
        MetricsLimits.NODE_METRICS -> listOf(name) + usage { it.of<DemoNodeMetrics>().usage }
        MetricsLimits.POD_METRICS -> listOf(name) + usage { it.of<DemoPodMetrics>().total }
        DemoCatalog.CERTIFICATE -> listOf(
            name,
            ready,
            Column("Secret") { text(it.of<DemoCertificate>().secret) },
            Column("Issuer", wide = true) { text(it.of<DemoCertificate>().issuer.name) },
            status,
            age,
        )
        DemoCatalog.CERTIFICATE_REQUEST -> listOf(
            name,
            Column("Approved") { text(it.content.conditionStatus("Approved")) },
            Column("Denied") { text(it.content.conditionStatus("Denied")) },
            ready,
            Column("Issuer") { text(it.of<DemoCertificateRequest>().issuer.name) },
            Column("Requester") { text(DemoCertificate.CONTROLLER) },
            status,
            age,
        )
        DemoCatalog.ISSUER, DemoCatalog.CLUSTER_ISSUER -> listOf(name, ready, status, age)
        GroupKind.EVENT -> listOf(
            Column("Last Seen") { it.age(it.of<DemoEvent>().lastSeen) },
            Column("Type") { text(DemoContent.typeOf(it.of())) },
            Column("Reason") { text(it.of<DemoEvent>().reason) },
            Column("Object") { text(it.of<DemoEvent>().involved.label) },
            Column("Message") { text(it.of<DemoEvent>().message) },
            Column("Name", format = "name", wide = true) { text(it.item.meta.name) },
        )
        else -> error("The demo has no columns for $kind")
    }

    private fun containers(of: (Shown) -> List<DemoContainer>) = listOf(
        Column("Containers", wide = true) { row -> text(of(row).joinToString(",") { it.name }) },
        Column("Images", wide = true) { row -> text(of(row).joinToString(",") { it.image }) },
    )

    /** metrics-server's own columns. */
    private fun usage(of: (Shown) -> Usage) = listOf(
        Column("Cpu") { text(DemoUsage.cpu(of(it))) },
        Column("Memory") { text(DemoUsage.memory(of(it))) },
        Column("Window") { text(DemoUsage.EVERY.toString()) },
    )

    /** What cert-manager prints of its Ready condition. */
    private val ready = Column("Ready") { text(it.content.conditionStatus("Ready")) }
    private val status = Column("Status", wide = true) { text(it.content.conditionMessage("Ready")) }

    private val name = Column("Name", format = "name") { text(it.item.meta.name) }
    private val age = Column("Age") { it.age(it.item.meta.createdAt) }

    private inline fun <reified T : DemoObject> Shown.of(): T = item as T

    private fun rolesOf(node: DemoObject): String =
        node.meta.labels.keys.filter { it.startsWith(ROLE) }.joinToString(",") { it.removePrefix(ROLE) }.ifEmpty { NONE }

    private fun addressOf(pod: DemoPod): String = if (pod.run is DemoRun.Starting) NONE else pod.address

    private fun statusOf(pod: DemoPod): String = when (pod.run) {
        is DemoRun.Running -> "Running"
        is DemoRun.Crashing -> DemoContent.CRASH_LOOP
        is DemoRun.Starting -> DemoContent.CREATING
    }

    private companion object {
        const val NONE = "<none>"
        const val ROLE = "node-role.kubernetes.io/"

        fun text(value: String) = Cell(CellValue.Text(value))

        fun number(value: Int) = Cell(CellValue.Integer(value.toLong()))
    }
}
