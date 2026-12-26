package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.IncludeObject
import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.TableOptions
import io.github.johnnycube.kubekmp.client.WatchOptions
import io.github.johnnycube.kubekmp.client.informer.InformerEvent
import io.github.johnnycube.kubekmp.client.informer.InformerPage
import io.github.johnnycube.kubekmp.client.informer.InformerSource
import io.github.johnnycube.kubekmp.client.informer.ItemIdentity
import io.github.johnnycube.kubekmp.client.informer.ObjectSource
import io.github.johnnycube.kubekmp.core.CollectionRef
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ObjectKey
import io.github.johnnycube.kubekmp.core.TableRow
import io.github.johnnycube.kubekmp.core.WatchEvent
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject

// What an informer holds of Secrets. An informer keeps every item its source hands it for as long as a screen is open, so
// the values are taken off here, before it sees one. No API option leaves them out of an answer: metadata carries the
// annotations, where `kubectl apply` keeps the whole Secret, and a watch of one Secret carries its data.

/**
 * The Table source of a Secret list: metadata only (decision 0001), and of that only what a row reads ([LISTED]). Every
 * annotation goes, not only kubectl's: other tools keep a copy of the object in one of their own. A server that renders
 * no Table answers with whole Secrets, whose data goes the same way.
 */
internal class SecretTableSource(private val client: KubeClient, private val target: CollectionRef) : InformerSource<TableRow> {
    private val table = TableOptions(IncludeObject.METADATA)

    override suspend fun list(options: ListOptions): InformerPage<TableRow> {
        val page = client.listTable(target, options, table)
        return InformerPage(page.rows.map(::listed), page.resourceVersion, page.continueToken, page.columns)
    }

    override fun watch(options: WatchOptions): Flow<InformerEvent<TableRow>> =
        client.watchTable(target, options, table).map { InformerEvent(it.event.with(::listed), it.columns) }

    private fun listed(row: TableRow): TableRow = TableRow(
        row.cells,
        row.obj?.let { obj -> KubeObject(JsonObject(mapOf("metadata" to JsonObject(obj.metadata.orEmpty().filterKeys { it in LISTED })))) },
    )

    private companion object {
        val LISTED = setOf("name", "namespace", "uid", "resourceVersion", "creationTimestamp", "labels", "ownerReferences")
    }
}

/**
 * The source of one Secret's detail: masked as it arrives, so its informer holds the keys and sizes and no value that
 * `SecretMasking` knows; a copy in another tool's annotation stays. The informer ends a wait between two tries early at
 * the client's close only for kube-kmp's own sources; here the session's scope, cancelled before the client closes, ends it.
 */
internal class SecretDetailSource(client: KubeClient, target: CollectionRef) : InformerSource<ObjectDetail> {
    private val objects = ObjectSource(client, target)

    override suspend fun list(options: ListOptions): InformerPage<ObjectDetail> {
        val page = objects.list(options)
        return InformerPage(page.items.map(::masked), page.resourceVersion, page.continueToken)
    }

    override fun watch(options: WatchOptions): Flow<InformerEvent<ObjectDetail>> =
        objects.watch(options).map { InformerEvent(it.event.with(::masked)) }

    private fun masked(obj: KubeObject): ObjectDetail = Objects.detail(GroupKind.SECRET, obj)
}

/** Identity of details, as kube-kmp's of the objects they were made from. */
internal object ObjectDetailIdentity : ItemIdentity<ObjectDetail> {
    override fun key(item: ObjectDetail): ObjectKey? = item.ref.name.takeIf { it.isNotEmpty() }?.let { ObjectKey(item.ref.namespace, it) }

    override fun uid(item: ObjectDetail): String? = item.uid.takeIf { it.isNotEmpty() }

    override fun resourceVersion(item: ObjectDetail): String? = item.resourceVersion
}

private inline fun <T, R> WatchEvent<T>.with(transform: (T) -> R): WatchEvent<R> = when (this) {
    is WatchEvent.Added -> WatchEvent.Added(transform(obj))
    is WatchEvent.Modified -> WatchEvent.Modified(transform(obj))
    is WatchEvent.Deleted -> WatchEvent.Deleted(transform(obj))
    is WatchEvent.Bookmark -> this
}
