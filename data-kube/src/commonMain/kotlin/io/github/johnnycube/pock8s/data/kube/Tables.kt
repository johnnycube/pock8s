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
import io.github.johnnycube.pock8s.domain.model.KeptFields
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.model.TableColumn
import io.github.johnnycube.pock8s.domain.status.HealthRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import io.github.johnnycube.kubekmp.core.TableColumn as KubeTableColumn

/** Server-side Tables as the domain's [ResourceTable]: columns and typed cells from the server, rows enriched from the object. */
internal object Tables {
    fun table(type: ResourceType, snapshot: InformerSnapshot<ReadRow>): ResourceTable = Builder(type, emptySet()).table(snapshot)

    /**
     * The list's states. Each collection holds its own memo of rows by their Table row: an informer snapshot hands the same
     * row object for an object that did not change, so only changed rows are built again (0.5 design, section 3: the
     * gateway rebuilt every row on every snapshot). [keep] is what a descriptor reads; a Secret keeps nothing.
     */
    fun states(phases: Flow<Phase<ReadRow>>, type: ResourceType, keep: Set<ObjectPath> = emptySet()): Flow<ListState> = flow {
        val builder = Builder(type, keep)
        phases.collect { phase ->
            emit(
                when (phase) {
                    is Phase.Syncing -> ListState.Syncing(phase.previous?.let(builder::table))
                    is Phase.Ready -> ListState.Ready(builder.table(phase.snapshot), phase.polledEvery)
                    is Phase.Unreachable -> ListState.Unreachable(phase.stale?.let(builder::table), phase.since, phase.cause)
                    is Phase.Forbidden -> ListState.Forbidden(phase.failure)
                    is Phase.Failed -> ListState.Failed(phase.failure)
                },
            )
        }
    }

    /** [Phases.isStale] for a list's states. */
    fun isStale(state: ListState): Boolean = state is ListState.Failed || (state is ListState.Unreachable && state.stale == null)

    /**
     * Rows built for one list, by the Table row they came from; dropped with the collection. A Table row's object compares
     * by identity (`KubeObject` is no data class), so a row is reused only for the very object the informer kept.
     */
    private class Builder(private val type: ResourceType, keep: Set<ObjectPath>) {
        // Decision 0001 and the 0.5 design, section 6: a Secret's rows keep nothing of the object, whatever is asked.
        private val keep: Set<ObjectPath> = if (type.groupKind == GroupKind.SECRET) emptySet() else keep
        private var columns: List<KubeTableColumn>? = null
        private var tableColumns: List<TableColumn> = emptyList()
        private var built: Map<ReadRow, ResourceRow?> = emptyMap()

        fun table(snapshot: InformerSnapshot<ReadRow>): ResourceTable {
            if (snapshot.columns != columns) {
                columns = snapshot.columns
                tableColumns = snapshot.columns.map(::column)
                built = emptyMap()
            }
            val next = HashMap<ReadRow, ResourceRow?>(snapshot.items.size * 2)
            val rows = snapshot.items.mapNotNull { item ->
                val row = if (built.containsKey(item)) built[item] else row(type, snapshot.columns, item, keep)
                next[item] = row
                row
            }
            built = next
            return ResourceTable(type, tableColumns, rows)
        }
    }

    private fun column(column: KubeTableColumn): TableColumn =
        TableColumn(column.name, column.type, column.format, column.description, column.priority)

    /**
     * A row needs its object for a stable key; rows without one (a server that ignored `includeObject`) are dropped,
     * because a row that cannot be matched to watch events would never update.
     */
    private fun row(type: ResourceType, columns: List<KubeTableColumn>, read: ReadRow, keep: Set<ObjectPath>): ResourceRow? {
        val row = read.row
        val obj = row.obj ?: return null
        val name = obj.name ?: return null
        val kind: GroupKind = type.groupKind
        val ref = Objects.ref(kind, obj).copy(name = name)
        // Counted on the JSON, with the same cap: a part past it is never converted (A2 re-review, item 2).
        val keptJson = if (keep.isEmpty()) null else Kept.of(obj.raw, keep)
        val tooLarge = keptJson != null && Kept.nodes(keptJson) > KeptFields.MAX_NODES
        val kept = if (keptJson == null || tooLarge) null else Objects.fields(keptJson)
        return ResourceRow(
            key = RowKey.of(obj.uid, ref),
            ref = ref,
            uid = obj.uid,
            cells = columns.mapIndexed { index, column -> cell(column.type, row.cells.getOrNull(index)) },
            // Metadata-only rows (Secrets) have no status to judge.
            health = if (obj.status == null && obj.spec == null) HealthRules.withoutStatus(kind) else Objects.health(kind, obj),
            labels = obj.labels,
            createdAt = Objects.createdAt(obj),
            owners = Objects.owners(obj),
            resourceVersion = obj.resourceVersion,
            kept = kept,
            keptTooLarge = tooLarge,
            since = CellAges.ages(kind, columns, read).mapValues { (_, age) -> read.at.mark - age },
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

/** The JSON side of [KeptFields]: the object reduced before it is converted, so a large spec is never converted. */
internal object Kept {
    fun of(raw: JsonObject, keep: Set<ObjectPath>): JsonObject = reduce(raw, KeptFields.plan(keep))

    /**
     * The nodes of [element] as [KeptFields.nodes] counts them on the fields it becomes (an object, an array and a value
     * are one node each), up to [limit] + 1 at most.
     */
    fun nodes(element: JsonElement, limit: Int = KeptFields.MAX_NODES): Int {
        var count = 0
        val stack = ArrayDeque<JsonElement>()
        stack.addLast(element)
        while (stack.isNotEmpty() && count <= limit) {
            val next = stack.removeLast()
            count++
            when (next) {
                is JsonObject -> next.values.forEach { stack.addLast(it) }
                is JsonArray -> next.forEach { stack.addLast(it) }
                else -> Unit
            }
        }
        return count
    }

    private fun reduce(obj: JsonObject, plan: KeptFields.Plan): JsonObject {
        val result = LinkedHashMap<String, JsonElement>()
        for ((key, value) in obj) {
            val child = plan.children[key] ?: continue
            when {
                child.whole -> result[key] = value
                value is JsonObject -> result[key] = reduce(value, child)
                else -> Unit
            }
        }
        return JsonObject(result)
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
