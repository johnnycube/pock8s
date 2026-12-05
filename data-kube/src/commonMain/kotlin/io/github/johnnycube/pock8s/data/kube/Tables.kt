package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.IncludeObject
import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.TableOptions
import io.github.johnnycube.kubekmp.client.WatchOptions
import io.github.johnnycube.kubekmp.client.informer.InformerEvent
import io.github.johnnycube.kubekmp.client.informer.InformerPage
import io.github.johnnycube.kubekmp.client.informer.InformerSnapshot
import io.github.johnnycube.kubekmp.client.informer.InformerSource
import io.github.johnnycube.kubekmp.core.CollectionRef
import io.github.johnnycube.kubekmp.core.TableRow
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import io.github.johnnycube.kubekmp.core.TableColumn as KubeTableColumn

/** Server-side Tables as the domain's [ResourceTable]: columns and typed cells from the server, rows enriched from the object. */
internal object Tables {
    fun table(type: ResourceType, snapshot: InformerSnapshot<TableRow>): ResourceTable {
        val columns = snapshot.columns.map(::column)
        return ResourceTable(type, columns, snapshot.items.mapNotNull { row(type, snapshot.columns, it) })
    }

    fun states(phases: Flow<Phase<TableRow>>, type: ResourceType): Flow<ListState> = phases.map { phase ->
        when (phase) {
            is Phase.Syncing -> ListState.Syncing(phase.previous?.let { table(type, it) })
            is Phase.Ready -> ListState.Ready(table(type, phase.snapshot))
            is Phase.Unreachable -> ListState.Unreachable(phase.stale?.let { table(type, it) }, phase.since, phase.cause)
            is Phase.Forbidden -> ListState.Forbidden(phase.failure)
            is Phase.Failed -> ListState.Failed(phase.failure)
        }
    }

    private fun column(column: KubeTableColumn): TableColumn =
        TableColumn(column.name, column.type, column.format, column.description, column.priority)

    /**
     * A row needs its object for a stable key; rows without one (a server that ignored `includeObject`) are dropped,
     * because a row that cannot be matched to watch events would never update.
     */
    private fun row(type: ResourceType, columns: List<KubeTableColumn>, row: TableRow): ResourceRow? {
        val obj = row.obj ?: return null
        val name = obj.name ?: return null
        val kind: GroupKind = type.groupKind
        val ref = Objects.ref(kind, obj).copy(name = name)
        return ResourceRow(
            key = RowKey.of(obj.uid, ref),
            ref = ref,
            uid = obj.uid,
            cells = columns.mapIndexed { index, column -> cell(column.type, row.cells.getOrNull(index)) },
            // Metadata-only rows (Secrets) have no status to judge.
            health = if (obj.status == null && obj.spec == null) HealthVerdict.Unknown else Objects.health(kind, obj),
            labels = obj.labels,
            createdAt = Objects.createdAt(obj),
            owners = Objects.owners(obj),
        )
    }

    private fun cell(type: String, value: JsonElement?): CellValue {
        val primitive = value as? JsonPrimitive
            ?: return if (value == null || value == JsonNull) CellValue.Missing else CellValue.Text(value.toString())
        if (primitive == JsonNull) return CellValue.Missing
        return when (type) {
            "integer" -> primitive.longOrNull?.let(CellValue::Integer) ?: CellValue.Text(primitive.content)
            "number" -> primitive.doubleOrNull?.let(CellValue::Decimal) ?: CellValue.Text(primitive.content)
            "boolean" -> primitive.booleanOrNull?.let(CellValue::Flag) ?: CellValue.Text(primitive.content)
            else -> CellValue.Text(primitive.content)
        }
    }
}

/**
 * A Table source whose rows carry object metadata only. Secrets are listed this way (decision 0001): the full object
 * would hold every Secret value of the namespace in memory for as long as the list is open.
 */
internal class MetadataTableSource(private val client: KubeClient, private val target: CollectionRef) : InformerSource<TableRow> {
    private val table = TableOptions(IncludeObject.METADATA)

    override suspend fun list(options: ListOptions): InformerPage<TableRow> {
        val page = client.listTable(target, options, table)
        return InformerPage(page.rows, page.resourceVersion, page.continueToken, page.columns)
    }

    override fun watch(options: WatchOptions): Flow<InformerEvent<TableRow>> =
        client.watchTable(target, options, table).map { InformerEvent(it.event, it.columns) }
}
